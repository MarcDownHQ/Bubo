package main

import (
	"bytes"
	"context"
	"crypto/rand"
	"crypto/sha256"
	"crypto/tls"
	"encoding/base64"
	"encoding/binary"
	"encoding/json"
	"io"
	"net"
	"net/netip"
	"os"
	"strings"
	"testing"
	"time"

	"golang.org/x/net/dns/dnsmessage"
)

type fakeTV struct {
	*store
	listener net.Listener
	paired   map[string]bool
}

func startTV(t *testing.T) *fakeTV {
	identity := openTemporary(t)
	listener, err := tls.Listen("tcp", "127.0.0.1:0", &tls.Config{MinVersion: tls.VersionTLS13,
		Certificates: []tls.Certificate{identity.certificate}, ClientAuth: tls.RequireAnyClientCert})
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { listener.Close() })
	return &fakeTV{identity, listener, map[string]bool{}}
}

func openTemporary(t *testing.T) *store {
	opened, err := openStore(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	return opened
}

func (f *fakeTV) accept(t *testing.T) (*wire, string, net.Conn) {
	connection, err := f.listener.Accept()
	if err != nil {
		t.Error(err)
		return nil, "", nil
	}
	w := newWire(connection)
	if hello, err := w.read(); err != nil || hello.json.kind() != "hello" {
		t.Error("no hello", err)
	}
	peer := fingerprint(connection.(*tls.Conn).ConnectionState().PeerCertificates[0].Raw)
	w.say(message{"t": "hello", "v": 1, "name": "Fake TV", "paired": f.paired[peer]})
	return w, peer, connection
}

func (f *fakeTV) approve(t *testing.T, screen chan<- string) {
	w, peer, connection := f.accept(t)
	defer connection.Close()
	asked, _ := w.read()
	nonce := make([]byte, nonceSize)
	rand.Read(nonce)
	w.say(message{"t": "nonce", "nonce": base64.StdEncoding.EncodeToString(nonce)})
	revealed, _ := w.read()
	theirs, _ := base64.StdEncoding.DecodeString(revealed.json.text("nonce"))
	commit := sha256.Sum256(theirs)
	if base64.StdEncoding.EncodeToString(commit[:]) != asked.json.text("commit") {
		t.Error("the sender changed its nonce")
	}
	code, _ := pairingCode(peer, f.fingerprint, theirs, nonce)
	screen <- code
	if next, err := w.read(); err == nil && next.json.kind() == "confirm" {
		f.paired[peer] = true
		w.say(message{"t": "paired"})
	}
}

type browser struct {
	t    *testing.T
	in   *io.PipeWriter
	from chan message
}

func startBrowser(t *testing.T, s *store) *browser {
	hostIn, in := io.Pipe()
	out, hostOut := io.Pipe()
	b := &browser{t, in, make(chan message, 100)}
	go (&bridge{in: hostIn, out: hostOut, store: s, name: "Laptop"}).run(context.Background())
	go func() {
		for {
			var size uint32
			if binary.Read(out, binary.LittleEndian, &size) != nil {
				return
			}
			text := make([]byte, size)
			io.ReadFull(out, text)
			var next message
			json.Unmarshal(text, &next)
			b.from <- next
		}
	}()
	t.Cleanup(func() { in.Close() })
	return b
}

func (b *browser) say(body message) {
	text, _ := json.Marshal(body)
	b.in.Write(append(binary.LittleEndian.AppendUint32(nil, uint32(len(text))), text...))
}

func (b *browser) next(kind string) message {
	b.t.Helper()
	deadline := time.After(15 * time.Second)
	for {
		select {
		case got := <-b.from:
			if got.kind() == kind {
				return got
			}
			if got.kind() != "tvs" && got.kind() != "hello" {
				b.t.Fatalf("wanted %s, got %v", kind, got)
			}
		case <-deadline:
			b.t.Fatalf("no %s", kind)
		}
	}
}

func TestPairThenCastThenReconnect(t *testing.T) {
	tv, b := startTV(t), startBrowser(t, openTemporary(t))
	screen := make(chan string, 1)
	go tv.approve(t, screen)
	b.say(message{"t": "pair", "address": tv.listener.Addr().String()})
	if b.next("code").flag("again") {
		t.Fatal("first ask")
	}
	b.say(message{"t": "code", "code": "nope"})
	if !b.next("code").flag("again") {
		t.Fatal("a wrong code must be asked again")
	}
	code := <-screen
	b.say(message{"t": "code", "code": code[:3] + " " + code[3:]})
	b.next("confirm")
	id := b.next("paired").text("id")
	if id != tv.fingerprint[:16] {
		t.Fatal("paired with the wrong TV")
	}

	specs := make(chan message, 2)
	samples := make(chan frame, 20)
	go func() {
		for round := range 2 {
			w, _, connection := tv.accept(t)
			start, _ := w.read()
			specs <- start.json["spec"].(map[string]any)
			w.say(message{"t": "ready"})
			w.say(message{"t": "state", "position": 7})
			sample, _ := w.read()
			samples <- sample
			if round == 1 {
				stop, _ := w.read()
				if stop.json.kind() != "stop" {
					t.Error("wanted stop, got", stop.json)
				}
			}
			connection.Close()
		}
	}()
	video := map[string]any{"width": 1920, "height": 1080, "url": "https://provider.example/secret", "mime": "video/evil"}
	b.say(message{"t": "start", "tv": id, "spec": map[string]any{"video": video,
		"audio": map[string]any{"rate": 48000, "channels": 2}, "cookie": "secret"}})
	b.next("ready")
	b.next("state")
	if text, _ := json.Marshal(<-specs); strings.Contains(string(text), "secret") || strings.Contains(string(text), "evil") {
		t.Fatal("unknown fields reached the TV:", string(text))
	}
	b.say(message{"t": "v", "k": true, "p": 1000, "d": base64.StdEncoding.EncodeToString([]byte("key"))})
	if first := <-samples; string(first.data) != "key" || first.pts != 1000 || !first.key {
		t.Fatal("bad sample", first)
	}
	b.next("keyframe")
	b.next("state")
	b.say(message{"t": "v", "k": false, "p": 2000, "d": "AAAA"})
	b.say(message{"t": "v", "k": true, "p": 3000, "d": "AAAA"})
	if resumed := <-samples; resumed.pts != 3000 {
		t.Fatal("a new connection must start on a keyframe")
	}
	b.say(message{"t": "stop"})
	if reason := b.next("stopped").text("reason"); reason != "stopped" {
		t.Fatal(reason)
	}
}

func TestAnotherTVAtTheSameAddressIsRefused(t *testing.T) {
	impostor, s := startTV(t), openTemporary(t)
	impostor.paired[s.fingerprint] = true
	real := tv{Fingerprint: strings.Repeat("ab", 32), Name: "Real", Address: impostor.listener.Addr().String()}
	s.save(real)
	go impostor.accept(t)
	b := startBrowser(t, s)
	b.say(message{"t": "start", "tv": real.id(), "spec": map[string]any{"video": map[string]any{"width": 2, "height": 2}}})
	if reason := b.next("stopped").text("reason"); reason != "identity" {
		t.Fatal(reason)
	}
}

func TestOnlyLocalAddresses(t *testing.T) {
	for text, want := range map[string]string{"192.168.1.9": "192.168.1.9:46980", " 10.0.0.2:5 ": "10.0.0.2:5", "fd00::1": "[fd00::1]:46980",
		"8.8.8.8": "", "100.64.0.1": "", "example.com": "", "": "", "192.168.1.9:0": "", "[2001:db8::1]:80": ""} {
		if got, _ := parseAddress(text); got != want {
			t.Errorf("%q: got %q, want %q", text, got, want)
		}
	}
}

func TestCodeMatchesTheSharedVector(t *testing.T) {
	code, err := pairingCode(strings.Repeat("01", 32), strings.Repeat("02", 32), bytes.Repeat([]byte{3}, 32), bytes.Repeat([]byte{4}, 32))
	if err != nil || code != "384499" {
		t.Fatal(code, err)
	}
}

func TestHostileFramesAreRefused(t *testing.T) {
	for _, bytesIn := range [][]byte{{255, 255, 255, 255, 1}, {0, 0, 0, 0, 0}, {0, 4, 0, 2, 0}, {0, 0, 0, 5, 7}, {0, 0, 0, 3, 0, 'n', 'o'}} {
		if _, err := newWire(bytes.NewBuffer(bytesIn)).read(); err == nil {
			t.Error("accepted", bytesIn)
		}
	}
}

func TestStoreIsPrivateAndSurvivesRestart(t *testing.T) {
	folder := t.TempDir()
	first, err := openStore(folder)
	if err != nil {
		t.Fatal(err)
	}
	saved := tv{Fingerprint: strings.Repeat("cd", 32), Name: "TV", Address: "10.0.0.1:1"}
	first.save(saved)
	second, err := openStore(folder)
	if err != nil || second.fingerprint != first.fingerprint {
		t.Fatal("identity changed", err)
	}
	if got, ok := second.find(saved.id()); !ok || got != saved {
		t.Fatal(got)
	}
	info, _ := os.Stat(folder + "/identity.pem")
	if info.Mode().Perm() != 0o600 {
		t.Fatal(info.Mode())
	}
}

func TestDiscoveryUsesThePacketSource(t *testing.T) {
	name := dnsmessage.MustNewName("Living room." + service)
	header := dnsmessage.ResourceHeader{Name: name, Class: dnsmessage.ClassINET, TTL: 120}
	packet, err := (&dnsmessage.Message{Header: dnsmessage.Header{Response: true}, Answers: []dnsmessage.Resource{
		{Header: header, Body: &dnsmessage.SRVResource{Port: 46980, Target: dnsmessage.MustNewName("evil.example.")}},
		{Header: header, Body: &dnsmessage.TXTResource{TXT: []string{"id=0123456789abcdef"}}}}}).Pack()
	if err != nil {
		t.Fatal(err)
	}
	found := parse(packet, netip.MustParseAddr("192.168.1.20"))
	if len(found) != 1 || found[0].address != "192.168.1.20:46980" || found[0].name != "Living room" {
		t.Fatal(found)
	}
	if parse(packet, netip.MustParseAddr("9.9.9.9")) != nil {
		t.Fatal("accepted a public source")
	}
}
