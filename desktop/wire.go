package main

import (
	"bufio"
	"encoding/binary"
	"encoding/json"
	"errors"
	"io"
	"sync"
)

const (
	protocolVersion = 1
	defaultPort     = 46980

	kindJSON  = 0
	kindVideo = 1
	kindAudio = 2

	maxJSON      = 256 << 10
	maxSample    = 8 << 20
	sampleHeader = 9
)

type message map[string]any

func (m message) kind() string           { return m.text("t") }
func (m message) text(key string) string { value, _ := m[key].(string); return value }
func (m message) number(key string) (float64, bool) {
	value, ok := m[key].(float64)
	return value, ok
}
func (m message) flag(key string) bool { value, _ := m[key].(bool); return value }

type frame struct {
	kind byte
	json message
	key  bool
	pts  int64
	data []byte
}

type wire struct {
	in    *bufio.Reader
	out   io.Writer
	write sync.Mutex
}

func newWire(connection io.ReadWriter) *wire {
	return &wire{in: bufio.NewReaderSize(connection, 64<<10), out: connection}
}

func (w *wire) read() (frame, error) {
	var head [5]byte
	if _, err := io.ReadFull(w.in, head[:]); err != nil {
		return frame{}, err
	}
	size := int64(binary.BigEndian.Uint32(head[:])) - 1
	kind := head[4]
	switch {
	case kind == kindJSON && size >= 2 && size <= maxJSON:
	case (kind == kindVideo || kind == kindAudio) && size > sampleHeader && size <= maxSample+sampleHeader:
	default:
		return frame{}, errors.New("bad frame")
	}
	body := make([]byte, size)
	if _, err := io.ReadFull(w.in, body); err != nil {
		return frame{}, err
	}
	if kind == kindJSON {
		var decoded message
		err := json.Unmarshal(body, &decoded)
		return frame{json: decoded}, err
	}
	return frame{kind: kind, key: body[0]&1 != 0, pts: int64(binary.BigEndian.Uint64(body[1:])), data: body[sampleHeader:]}, nil
}

func (w *wire) send(f frame) error {
	var buffer []byte
	if f.kind == kindJSON {
		body, err := json.Marshal(f.json)
		if err != nil {
			return err
		}
		buffer = append(make([]byte, 5, 5+len(body)), body...)
	} else {
		buffer = make([]byte, 5+sampleHeader, 5+sampleHeader+len(f.data))
		if f.key {
			buffer[5] = 1
		}
		binary.BigEndian.PutUint64(buffer[6:], uint64(f.pts))
		buffer = append(buffer, f.data...)
	}
	binary.BigEndian.PutUint32(buffer, uint32(len(buffer)-4))
	buffer[4] = f.kind
	w.write.Lock()
	defer w.write.Unlock()
	_, err := w.out.Write(buffer)
	return err
}

func (w *wire) say(json message) error { return w.send(frame{json: json}) }
