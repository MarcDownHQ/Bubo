package main

import (
	"context"
	"crypto/rand"
	"crypto/sha256"
	"crypto/subtle"
	"crypto/tls"
	"encoding/base64"
	"errors"
	"net"
	"net/netip"
	"strings"
	"sync"
	"time"
)

const (
	silence     = 8 * time.Second
	retryFor    = 10 * time.Second
	retryEvery  = 700 * time.Millisecond
	pingEvery   = 2500 * time.Millisecond
	pairingTime = 2 * time.Minute
	nonceSize   = 32

	liveBacklog = int64(1_200_000)
	maxBacklog  = 24 << 20
	sendBuffer  = 256 << 10 // Small, so a slow network shows up in the backlog instead of hiding in the kernel.
)

type failure string

func (f failure) Error() string { return string(f) }

func reasonOf(err error, fallback string) string {
	var known failure
	if errors.As(err, &known) {
		return string(known)
	}
	return fallback
}

func localAddress(address netip.Addr) bool {
	address = address.Unmap()
	return address.IsPrivate() || address.IsLinkLocalUnicast() || address.IsLoopback()
}

func parseAddress(text string) (string, error) {
	text = strings.TrimSpace(text)
	if address, err := netip.ParseAddr(strings.Trim(text, "[]")); err == nil {
		text = netip.AddrPortFrom(address, defaultPort).String()
	}
	parsed, err := netip.ParseAddrPort(text)
	if err != nil || !localAddress(parsed.Addr()) || parsed.Port() == 0 {
		return "", failure("address")
	}
	return parsed.String(), nil
}

type session struct {
	*wire
	connection  *tls.Conn
	fingerprint string
	name        string
	paired      bool
}

func (s *store) connect(ctx context.Context, address, ownName string) (*session, error) {
	address, err := parseAddress(address)
	if err != nil {
		return nil, err
	}
	ctx, cancel := context.WithTimeout(ctx, silence)
	defer cancel()
	plain, err := (&net.Dialer{}).DialContext(ctx, "tcp", address)
	if err != nil {
		return nil, failure("unreachable")
	}
	if socket, ok := plain.(*net.TCPConn); ok {
		socket.SetWriteBuffer(sendBuffer)
	}
	// The TV is self-signed. Callers compare session.fingerprint with the one saved at pairing.
	connection := tls.Client(plain, &tls.Config{InsecureSkipVerify: true, MinVersion: tls.VersionTLS13,
		Certificates: []tls.Certificate{s.certificate}})
	fail := func(err error) (*session, error) { connection.Close(); return nil, err }
	if err := connection.HandshakeContext(ctx); err != nil {
		return fail(failure("unreachable"))
	}
	peers := connection.ConnectionState().PeerCertificates
	if len(peers) == 0 {
		return fail(failure("identity"))
	}
	opened := &session{wire: newWire(connection), connection: connection, fingerprint: fingerprint(peers[0].Raw)}
	connection.SetDeadline(time.Now().Add(silence))
	if err := opened.say(message{"t": "hello", "v": protocolVersion, "name": ownName}); err != nil {
		return fail(err)
	}
	hello, err := opened.expect("hello")
	if err != nil {
		return fail(err)
	}
	if version, _ := hello.number("v"); version != protocolVersion {
		return fail(failure("version"))
	}
	opened.name, opened.paired = hello.text("name"), hello.flag("paired")
	connection.SetDeadline(time.Time{})
	return opened, nil
}

func (s *session) expect(kind string) (message, error) {
	next, err := s.read()
	switch {
	case err != nil:
		return nil, err
	case next.json.kind() == "stopped":
		return nil, failure(next.json.text("reason"))
	case next.json.kind() != kind:
		return nil, failure("error")
	}
	return next.json, nil
}

func (s *store) pair(ctx context.Context, address, ownName string, code func(context.Context) (string, error), confirm func()) (tv, error) {
	opened, err := s.connect(ctx, address, ownName)
	if err != nil {
		return tv{}, err
	}
	defer opened.connection.Close()
	defer context.AfterFunc(ctx, func() { opened.connection.Close() })()
	opened.connection.SetDeadline(time.Now().Add(pairingTime))
	own := make([]byte, nonceSize)
	rand.Read(own)
	commit := sha256.Sum256(own)
	if err = opened.say(message{"t": "pair", "commit": base64.StdEncoding.EncodeToString(commit[:])}); err != nil {
		return tv{}, err
	}
	answer, err := opened.expect("nonce")
	if err != nil {
		return tv{}, err
	}
	theirs, err := base64.StdEncoding.DecodeString(answer.text("nonce"))
	if err != nil || len(theirs) != nonceSize {
		return tv{}, failure("error")
	}
	if err = opened.say(message{"t": "reveal", "nonce": base64.StdEncoding.EncodeToString(own)}); err != nil {
		return tv{}, err
	}
	expected, err := pairingCode(s.fingerprint, opened.fingerprint, own, theirs)
	if err != nil {
		return tv{}, err
	}
	for tries := 3; ; {
		typed, err := code(ctx)
		if err != nil {
			return tv{}, err
		}
		if subtle.ConstantTimeCompare([]byte(strings.ReplaceAll(typed, " ", "")), []byte(expected)) == 1 {
			break
		}
		if tries--; tries == 0 {
			return tv{}, failure("code")
		}
	}
	if err = opened.say(message{"t": "confirm"}); err != nil {
		return tv{}, err
	}
	confirm()
	if _, err = opened.expect("paired"); err != nil {
		return tv{}, err
	}
	address, _ = parseAddress(address)
	paired := tv{Fingerprint: opened.fingerprint, Name: opened.name, Address: address}
	return paired, s.save(paired)
}

type cast struct {
	store   *store
	target  tv
	address func() string
	ownName string
	spec    message
	emit    func(message)

	lock      sync.Mutex
	wake      *sync.Cond
	urgent    []frame
	media     []frame
	backlog   int
	skipping  bool
	connected *session
	stopping  bool
	cancel    context.CancelFunc
}

func (s *store) cast(target tv, address func() string, ownName string, spec message, emit func(message)) *cast {
	ctx, cancel := context.WithCancel(context.Background())
	c := &cast{store: s, target: target, address: address, ownName: ownName, spec: spec, emit: emit, cancel: cancel}
	c.wake = sync.NewCond(&c.lock)
	go c.run(ctx)
	return c
}

func (c *cast) run(ctx context.Context) {
	started, reason, deadline := false, "unreachable", time.Time{}
	for ctx.Err() == nil {
		opened, err := c.open(ctx)
		if err == nil {
			c.attach(opened)
			if started {
				c.emit(message{"t": "keyframe"})
			} else {
				c.emit(message{"t": "ready"})
			}
			started = true
			go c.write(opened)
			err = c.listen(opened)
			c.detach(opened)
			deadline = time.Now().Add(retryFor)
			reason = "lost"
		}
		known := reasonOf(err, "")
		if known != "" && !(started && known == "unreachable") {
			reason = known
			break
		}
		if !started || time.Now().After(deadline) || c.stopped() {
			break
		}
		select {
		case <-ctx.Done():
		case <-time.After(retryEvery):
		}
	}
	c.cancel()
	if c.stopped() {
		reason = "stopped"
	}
	c.emit(message{"t": "stopped", "reason": reason})
}

func (c *cast) stopped() bool {
	c.lock.Lock()
	defer c.lock.Unlock()
	return c.stopping
}

func (c *cast) open(ctx context.Context) (*session, error) {
	address := c.address()
	opened, err := c.store.connect(ctx, address, c.ownName)
	if err != nil {
		return nil, err
	}
	switch {
	case opened.fingerprint != c.target.Fingerprint:
		err = failure("identity")
	case !opened.paired:
		err = failure("unpaired")
	default:
		if address != c.target.Address {
			c.target.Address = address
			c.store.save(c.target)
		}
		opened.connection.SetDeadline(time.Now().Add(silence))
		if err = opened.say(message{"t": "start", "spec": c.spec}); err == nil {
			_, err = opened.expect("ready")
		}
		opened.connection.SetDeadline(time.Time{})
	}
	if err != nil {
		opened.connection.Close()
		return nil, err
	}
	return opened, nil
}

func (c *cast) listen(opened *session) error {
	for {
		opened.connection.SetReadDeadline(time.Now().Add(silence))
		next, err := opened.read()
		if err != nil {
			return err
		}
		switch next.json.kind() {
		case "stopped":
			return failure(next.json.text("reason"))
		case "state", "control":
			c.emit(next.json)
		}
	}
}

func (c *cast) attach(opened *session) {
	c.lock.Lock()
	defer c.lock.Unlock()
	c.connected, c.urgent, c.skipping = opened, nil, true
	c.clear()
}

func (c *cast) detach(opened *session) {
	opened.connection.Close()
	c.lock.Lock()
	defer c.lock.Unlock()
	c.connected = nil
	c.wake.Broadcast()
}

func (c *cast) clear() { c.media, c.backlog = nil, 0 }

func (c *cast) write(opened *session) {
	ticker := time.AfterFunc(pingEvery, func() { c.say(message{"t": "ping"}) })
	defer ticker.Stop()
	for {
		c.lock.Lock()
		for c.connected == opened && len(c.urgent) == 0 && len(c.media) == 0 {
			c.wake.Wait()
		}
		if c.connected != opened {
			c.lock.Unlock()
			return
		}
		var next frame
		if len(c.urgent) > 0 {
			next, c.urgent = c.urgent[0], c.urgent[1:]
		} else {
			next, c.media = c.media[0], c.media[1:]
			c.backlog -= len(next.data)
		}
		c.lock.Unlock()
		opened.connection.SetWriteDeadline(time.Now().Add(silence))
		if opened.send(next) != nil || next.json.kind() == "stop" {
			opened.connection.Close()
			return
		}
		ticker.Reset(pingEvery)
	}
}

func (c *cast) sample(next frame) {
	c.lock.Lock()
	slow := false
	switch {
	case c.connected == nil || c.skipping && !(next.kind == kindVideo && next.key):
		c.lock.Unlock()
		return
	case c.backlog+len(next.data) > maxBacklog || len(c.media) > 0 && next.pts-c.media[0].pts > liveBacklog:
		c.clear()
		c.skipping, slow = true, true
	default:
		c.skipping = false
		c.media = append(c.media, next)
		c.backlog += len(next.data)
	}
	c.wake.Broadcast()
	c.lock.Unlock()
	if slow {
		c.emit(message{"t": "slow"})
	}
}

func (c *cast) say(json message) {
	c.lock.Lock()
	defer c.lock.Unlock()
	if c.connected != nil {
		c.urgent = append(c.urgent, frame{json: json})
		c.wake.Broadcast()
	}
}

func (c *cast) stop() {
	c.lock.Lock()
	c.stopping = true
	c.clear()
	connected := c.connected
	c.lock.Unlock()
	c.cancel()
	if connected != nil {
		c.say(message{"t": "stop"})
		time.AfterFunc(time.Second, func() { connected.connection.Close() })
	}
}
