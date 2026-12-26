package main

import (
	"context"
	"net"
	"net/netip"
	"strings"
	"sync"
	"syscall"
	"time"

	"golang.org/x/net/dns/dnsmessage"
	"golang.org/x/net/ipv4"
	"golang.org/x/sys/unix"
)

const (
	service    = "_elementcast._tcp.local."
	queryEvery = 4 * time.Second
	expiry     = 15 * time.Second
)

var group = &net.UDPAddr{IP: net.IPv4(224, 0, 0, 251), Port: 5353}

type sighting struct {
	id, name, address string
	seen              time.Time
}

type finder struct {
	lock    sync.Mutex
	found   map[string]sighting
	changed func()
}

func (f *finder) list() []sighting {
	f.lock.Lock()
	defer f.lock.Unlock()
	list := []sighting{}
	for id, each := range f.found {
		if time.Since(each.seen) > expiry {
			delete(f.found, id)
			continue
		}
		list = append(list, each)
	}
	return list
}

func (f *finder) address(id string) string {
	for _, each := range f.list() {
		if each.id == id {
			return each.address
		}
	}
	return ""
}

func (f *finder) add(each sighting) {
	f.lock.Lock()
	old, known := f.found[each.id]
	f.found[each.id] = each
	f.lock.Unlock()
	if !known || old.address != each.address || old.name != each.name {
		f.changed()
	}
}

func (f *finder) run(ctx context.Context) error {
	config := net.ListenConfig{Control: func(_, _ string, raw syscall.RawConn) error {
		var failed error
		err := raw.Control(func(handle uintptr) {
			failed = unix.SetsockoptInt(int(handle), unix.SOL_SOCKET, unix.SO_REUSEADDR, 1)
			if failed == nil {
				failed = unix.SetsockoptInt(int(handle), unix.SOL_SOCKET, unix.SO_REUSEPORT, 1)
			}
		})
		if err != nil {
			return err
		}
		return failed
	}}
	socket, err := config.ListenPacket(ctx, "udp4", ":5353")
	if err != nil {
		return err
	}
	defer context.AfterFunc(ctx, func() { socket.Close() })()
	packets := ipv4.NewPacketConn(socket)
	go f.ask(ctx, packets)
	buffer := make([]byte, 9000)
	for {
		size, from, err := socket.ReadFrom(buffer)
		if err != nil {
			return err
		}
		source, ok := from.(*net.UDPAddr)
		if !ok {
			continue
		}
		for _, each := range parse(buffer[:size], source.AddrPort().Addr().Unmap()) {
			f.add(each)
		}
	}
}

func (f *finder) ask(ctx context.Context, packets *ipv4.PacketConn) {
	name := dnsmessage.MustNewName(service)
	query := dnsmessage.Message{Questions: []dnsmessage.Question{
		{Name: name, Type: dnsmessage.TypePTR, Class: dnsmessage.ClassINET}}}
	text, _ := query.Pack()
	for wait := 300 * time.Millisecond; ctx.Err() == nil; wait = min(2*wait, queryEvery) {
		interfaces, _ := net.Interfaces()
		for i := range interfaces {
			each := &interfaces[i]
			if each.Flags&net.FlagUp == 0 || each.Flags&net.FlagMulticast == 0 {
				continue
			}
			packets.JoinGroup(each, group)
			if packets.SetMulticastInterface(each) == nil {
				packets.WriteTo(text, nil, group)
			}
		}
		select {
		case <-ctx.Done():
		case <-time.After(wait):
		}
	}
}

func parse(packet []byte, source netip.Addr) []sighting {
	var reply dnsmessage.Message
	if reply.Unpack(packet) != nil || !reply.Response || !localAddress(source) {
		return nil
	}
	ports, ids := map[string]uint16{}, map[string]string{}
	for _, record := range append(append(reply.Answers, reply.Additionals...), reply.Authorities...) {
		name := record.Header.Name.String()
		if !strings.HasSuffix(name, "."+service) || record.Header.TTL == 0 {
			continue
		}
		switch body := record.Body.(type) {
		case *dnsmessage.SRVResource:
			ports[name] = body.Port
		case *dnsmessage.TXTResource:
			for _, entry := range body.TXT {
				if id, ok := strings.CutPrefix(entry, "id="); ok && len(id) == 16 {
					ids[name] = id
				}
			}
		}
	}
	found := []sighting{}
	for name, port := range ports {
		if ids[name] != "" && port != 0 {
			label := strings.ReplaceAll(strings.TrimSuffix(name, "."+service), "\\", "")
			found = append(found, sighting{id: ids[name], name: label, address: netip.AddrPortFrom(source, port).String(), seen: time.Now()})
		}
	}
	return found
}
