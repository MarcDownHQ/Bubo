package main

import (
	"context"
	"encoding/base64"
	"encoding/binary"
	"encoding/json"
	"errors"
	"io"
	"sync"
)

const maxFromBrowser = 16 << 20

// bridge answers one browser over native messaging: 4-byte little-endian lengths, then JSON.
type bridge struct {
	in     io.Reader
	out    io.Writer
	write  sync.Mutex
	store  *store
	finder *finder
	name   string

	lock    sync.Mutex
	casting *cast
	codes   chan string
	cancel  context.CancelFunc
}

func (b *bridge) emit(json message) {
	if b.send(json) != nil {
		b.lock.Lock()
		defer b.lock.Unlock()
		if b.casting != nil {
			b.casting.cancel()
		}
	}
}

func (b *bridge) send(body message) error {
	text, err := json.Marshal(body)
	if err != nil {
		return err
	}
	b.write.Lock()
	defer b.write.Unlock()
	_, err = b.out.Write(append(binary.LittleEndian.AppendUint32(nil, uint32(len(text))), text...))
	return err
}

func (b *bridge) receive() (message, error) {
	var size uint32
	if err := binary.Read(b.in, binary.LittleEndian, &size); err != nil {
		return nil, err
	}
	if size == 0 || size > maxFromBrowser {
		return nil, errors.New("bad message size")
	}
	text := make([]byte, size)
	if _, err := io.ReadFull(b.in, text); err != nil {
		return nil, err
	}
	var body message
	return body, json.Unmarshal(text, &body)
}

func (b *bridge) list() {
	online := map[string]sighting{}
	for _, each := range b.finder.list() {
		online[each.id] = each
	}
	tvs := []message{}
	for _, each := range b.store.all() {
		_, seen := online[each.id()]
		delete(online, each.id())
		tvs = append(tvs, message{"id": each.id(), "name": each.Name, "paired": true, "online": seen})
	}
	for id, each := range online {
		tvs = append(tvs, message{"id": id, "name": each.name, "paired": false, "online": true})
	}
	b.emit(message{"t": "tvs", "tvs": tvs})
}

func (b *bridge) run(ctx context.Context) error {
	ctx, cancel := context.WithCancel(ctx)
	defer cancel()
	b.finder = &finder{found: map[string]sighting{}, changed: b.list}
	go b.finder.run(ctx)
	defer func() {
		if b.current() != nil {
			b.current().stop()
		}
	}()
	b.emit(message{"t": "hello", "v": protocolVersion, "name": b.name})
	for {
		next, err := b.receive()
		if errors.Is(err, io.EOF) {
			return nil
		} else if err != nil {
			return err
		}
		b.handle(ctx, next)
	}
}

func (b *bridge) current() *cast {
	b.lock.Lock()
	defer b.lock.Unlock()
	return b.casting
}

func (b *bridge) handle(ctx context.Context, next message) {
	active := b.current()
	switch kind := next.kind(); kind {
	case "list":
		b.list()
	case "pair":
		b.pair(ctx, next)
	case "code":
		b.lock.Lock()
		if b.codes != nil {
			select {
			case b.codes <- next.text("code"):
			default:
			}
		}
		b.lock.Unlock()
	case "cancel":
		b.lock.Lock()
		if b.cancel != nil {
			b.cancel()
		}
		b.lock.Unlock()
	case "forget":
		b.store.forget(next.text("id"))
		b.list()
	case "start":
		b.start(next)
	case "v", "a":
		if active == nil {
			return
		}
		data, err := base64.StdEncoding.DecodeString(next.text("d"))
		pts, ok := next.number("p")
		if err != nil || !ok || len(data) == 0 || len(data) > maxSample {
			return
		}
		sample := frame{kind: kindVideo, key: next.flag("k"), pts: int64(pts), data: data}
		if kind == "a" {
			sample.kind, sample.key = kindAudio, true
		}
		active.sample(sample)
	case "pause", "resume":
		if active != nil {
			active.say(message{"t": kind})
		}
	case "volume":
		if level, ok := next.number("level"); ok && active != nil {
			active.say(message{"t": kind, "level": level})
		}
	case "stop":
		if active != nil {
			active.stop()
		}
	}
}

func (b *bridge) pair(ctx context.Context, next message) {
	address := b.finder.address(next.text("id"))
	if typed := next.text("address"); typed != "" {
		address = typed
	}
	b.lock.Lock()
	if b.codes != nil {
		b.lock.Unlock()
		b.emit(message{"t": "failed", "reason": "busy"})
		return
	}
	codes := make(chan string, 1)
	ctx, cancel := context.WithCancel(ctx)
	b.codes, b.cancel = codes, cancel
	b.lock.Unlock()
	go func() {
		defer cancel()
		asked := false
		paired, err := b.store.pair(ctx, address, b.name, func(ctx context.Context) (string, error) {
			b.emit(message{"t": "code", "again": asked})
			asked = true
			select {
			case typed := <-codes:
				return typed, nil
			case <-ctx.Done():
				return "", failure("cancelled")
			}
		}, func() { b.emit(message{"t": "confirm"}) })
		b.lock.Lock()
		b.codes, b.cancel = nil, nil
		b.lock.Unlock()
		if err != nil {
			reason := reasonOf(err, "timeout")
			if ctx.Err() != nil {
				reason = "cancelled"
			}
			b.emit(message{"t": "failed", "reason": reason})
			return
		}
		b.emit(message{"t": "paired", "id": paired.id(), "name": paired.Name})
		b.list()
	}()
}

func (b *bridge) start(next message) {
	target, known := b.store.find(next.text("tv"))
	spec, err := cleanSpec(next["spec"])
	switch {
	case !known:
		b.emit(message{"t": "stopped", "reason": "unpaired"})
		return
	case err != nil:
		b.emit(message{"t": "stopped", "reason": "unsupported"})
		return
	}
	b.lock.Lock()
	defer b.lock.Unlock()
	if b.casting != nil {
		go b.emit(message{"t": "stopped", "reason": "busy"})
		return
	}
	address := func() string {
		if seen := b.finder.address(target.id()); seen != "" {
			if seen != target.Address {
				target.Address = seen
				b.store.save(target)
			}
		}
		return target.Address
	}
	b.casting = b.store.cast(target, address, b.name, spec, func(json message) {
		if json.kind() == "stopped" {
			b.lock.Lock()
			b.casting = nil
			b.lock.Unlock()
		}
		b.emit(json)
	})
}

// cleanSpec copies only known fields, so nothing else a page put in the request can reach the TV.
func cleanSpec(value any) (message, error) {
	raw, _ := value.(map[string]any)
	pick := func(name string, fields ...string) message {
		track, ok := raw[name].(map[string]any)
		if !ok {
			return nil
		}
		clean := message{}
		for _, field := range fields {
			if value, ok := track[field].(float64); ok && value > 0 && value <= 192000 {
				clean[field] = value
			}
		}
		return clean
	}
	video, audio := pick("video", "width", "height"), pick("audio", "rate", "channels")
	if video == nil || video["width"] == nil || video["height"] == nil {
		return nil, errors.New("no video")
	}
	video["mime"] = "video/avc"
	spec := message{"live": true, "video": video}
	if audio != nil {
		audio["mime"] = "audio/opus"
		spec["audio"] = audio
	}
	return spec, nil
}
