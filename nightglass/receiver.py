import base64
import collections
import contextlib
import hashlib
import hmac
import ipaddress
import json
import os
import secrets
import select
import socket
import socketserver
import struct
import subprocess
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

import ifaddr
from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization
from matroska import sample
from OpenSSL import SSL
from zeroconf import ServiceInfo, Zeroconf

LAN = [
    ipaddress.ip_network(n)
    for n in ("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "169.254.0.0/16", "127.0.0.0/8")
]
CAPS = {"video": ["video/avc"], "audio": ["audio/opus", "audio/mp4a-latm"]}


def local(ip):
    return any(ipaddress.ip_address(ip) in network for network in LAN)


def digest(*parts):
    return hashlib.sha256(b"".join(parts)).digest()


def identity(folder):
    folder.mkdir(mode=0o700, parents=True, exist_ok=True)
    pem = folder / "receiver.pem"
    if not pem.exists():
        pair = subprocess.check_output(
            [
                "openssl",
                "req",
                "-x509",
                "-newkey",
                "ec",
                "-pkeyopt",
                "ec_paramgen_curve:P-256",
                "-nodes",
                "-days",
                "3650",
                "-subj",
                "/CN=Bubo Nightglass",
                "-keyout",
                "/dev/stdout",
            ],
            stderr=subprocess.DEVNULL,
        )
        with pem.open("xb") as file:
            file.write(pair)
    cert = x509.load_pem_x509_certificate(pem.read_bytes())
    ctx = SSL.Context(SSL.TLS_SERVER_METHOD)
    ctx.set_min_proto_version(SSL.TLS1_3_VERSION)
    ctx.set_options(SSL.OP_NO_TICKET)
    ctx.use_certificate(cert)
    ctx.use_privatekey(serialization.load_pem_private_key(pem.read_bytes(), None))
    ctx.set_verify(
        SSL.VERIFY_PEER | SSL.VERIFY_FAIL_IF_NO_PEER_CERT, lambda conn, leaf, error, depth, ok: depth == 0
    )
    return ctx, cert.fingerprint(hashes.SHA256())


class Wire:
    def __init__(self, sock, ctx):
        self.socket = sock
        sock.setblocking(False)
        self.tls = SSL.Connection(ctx, sock)
        self.tls.set_accept_state()
        self.io(self.tls.do_handshake, time.monotonic() + 8)
        self.peer = self.tls.get_peer_certificate(as_cryptography=True).fingerprint(hashes.SHA256())

    def io(self, operation, deadline):
        while True:
            try:
                return operation()
            except SSL.WantReadError:
                read, write = [self.socket], []
            except SSL.WantWriteError:
                read, write = [], [self.socket]
            left = deadline - time.monotonic()
            if left <= 0 or not any(select.select(read, write, [], left)):
                raise TimeoutError

    def send(self, t, **fields):
        data = json.dumps(dict(t=t, **fields)).encode()
        raw = struct.pack(">IB", len(data) + 1, 0) + data
        deadline = time.monotonic() + 4
        while raw:
            raw = raw[self.io(lambda data=raw: self.tls.send(data), deadline) :]

    def read(self, size, deadline):
        data = bytearray()
        while len(data) < size:
            part = self.io(lambda: self.tls.recv(size - len(data)), deadline)
            if not part:
                raise EOFError
            data.extend(part)
        return bytes(data)

    def frame(self, timeout=10, *, media=False):
        deadline = time.monotonic() + timeout
        size, kind = struct.unpack(">IB", self.read(5, deadline))
        if kind not in (0, 1, 2) or (kind and not media) or not 1 < size <= (8388618 if kind else 262145):
            raise ValueError
        body = self.read(size - 1, deadline)
        if kind:
            return kind, body
        if body.count(b"[") + body.count(b"{") > 64:
            raise ValueError
        msg = json.loads(body)
        if not isinstance(msg, dict) or not isinstance(msg.get("t"), str):
            raise ValueError
        return kind, msg

    def expect(self, name, timeout=10):
        kind, msg = self.frame(timeout)
        if kind or msg["t"] != name:
            raise ValueError
        return msg


def supported(spec):
    video = spec["video"]
    audio = spec.get("audio")
    if spec.get("live") is not True or video["mime"] != "video/avc":
        return False
    if not all(type(video[k]) is int and 0 < video[k] <= 16384 for k in ("width", "height")):
        return False
    if audio is None:
        return True
    if audio["channels"] not in (1, 2) or audio["rate"] != 48000:
        return False
    if audio["mime"] == "audio/mp4a-latm":
        return 2 <= len(base64.b64decode(audio["csd"][0], validate=True)) <= 64
    return audio["mime"] == "audio/opus"


class Cast:
    def __init__(self, peer, spec):
        self.peer = peer
        self.spec = spec
        self.token = secrets.token_bytes(32)
        self.media = None
        self.condition = threading.Condition()
        self.closed = False
        self.init = None
        self.first = 0
        self.blocks = collections.deque()
        self.size = self.count = self.position = self.rendered = 0

    def attach(self, wire, token):
        with self.condition:
            if (
                self.closed
                or self.media
                or wire.peer != self.peer
                or not hmac.compare_digest(token, self.token)
            ):
                raise ValueError
            self.media = wire.socket
        try:
            wire.send("hello", v=2, paired=True)
            while not self.closed:
                kind, body = wire.frame(media=True)
                if not kind:
                    if body["t"] == "ping":
                        continue
                    if body["t"] == "end":
                        return
                    raise ValueError
                if len(body) < 10 or (kind == 2 and not self.spec.get("audio")):
                    raise ValueError
                key, pts = struct.unpack(">Bq", body[:9])
                if key > 1 or pts < 0:
                    raise ValueError
                self.add(kind, bool(key), pts, body[9:])
        finally:
            self.close()

    def add(self, kind, key, pts, data):
        if not self.init and not (kind == 1 and key):
            return
        init, block = sample(self.spec, kind, key, pts, data)
        with self.condition:
            if init:
                self.init = init
                self.first = self.count
            if kind == 1:
                self.position = pts
                self.rendered += 1
            self.blocks.append(block)
            self.count += 1
            self.size += len(block)
            while len(self.blocks) > 1024 or self.size > 24 * 1024 * 1024:
                self.size -= len(self.blocks.popleft())
            self.condition.notify_all()

    def close(self):
        with self.condition:
            self.closed = True
            self.condition.notify_all()
            if self.media:
                with contextlib.suppress(OSError):
                    self.media.shutdown(socket.SHUT_RDWR)

    def watch(self):
        with self.condition:
            start, init = self.first, self.init
        yield init
        cursor = start
        while True:
            with self.condition:
                if not self.condition.wait_for(
                    lambda index=cursor: self.closed or index < self.count, timeout=90
                ):
                    return
                if cursor == self.count or cursor < self.count - len(self.blocks):
                    return
                block = self.blocks[cursor - self.count]
                cursor += 1
            yield block


class Player(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_GET(self):
        receiver = self.server.receiver
        auth = self.headers.get("Authorization", "").encode()
        if not hmac.compare_digest(auth, b"Bearer " + receiver.key.encode()):
            self.send_error(401)
            return
        cast = receiver.cast
        ready = cast and cast.init and not cast.closed and cast.first >= cast.count - len(cast.blocks)
        if self.path == "/status":
            self.send_response(200 if ready else 204)
            self.send_header("Cache-Control", "no-store")
            self.end_headers()
        elif self.path == "/live.mkv" and ready:
            self.send_response(200)
            self.send_header("Content-Type", "video/x-matroska")
            self.send_header("Cache-Control", "no-store")
            self.end_headers()
            for chunk in cast.watch():
                self.wfile.write(chunk)
        else:
            self.send_error(404)


class Receiver:
    def __init__(self, folder):
        self.ctx, self.fingerprint = identity(folder)
        key = folder / "key"
        if not key.exists():
            key.write_text(secrets.token_hex(32))
        self.key = key.read_text().strip()
        if len(self.key) != 64:
            raise ValueError
        self.peers = folder / "peers"
        self.peers.mkdir(exist_ok=True)
        self.cast = None
        self.lock = threading.Lock()
        self.pairing = threading.Lock()

    def pair(self, wire, peer, name):
        commit = base64.b64decode(wire.expect("pair")["commit"], validate=True)
        if not self.pairing.acquire(False):
            wire.send("stopped", reason="busy")
            return
        try:
            if self.cast:
                wire.send("stopped", reason="busy")
                return
            own = secrets.token_bytes(32)
            wire.send("nonce", nonce=base64.b64encode(own).decode())
            theirs = base64.b64decode(wire.expect("reveal")["nonce"], validate=True)
            if len(theirs) != 32 or not hmac.compare_digest(digest(theirs), commit):
                raise ValueError
            proof = digest(b"element-cast pairing 1", wire.peer, self.fingerprint, theirs, own)
            code = int.from_bytes(proof[:4]) % 1000000
            print(f"Pair {ascii(name[:40])} with code {code:06d}", flush=True)
            wire.expect("confirm", 100)
            print(f"Allow {ascii(name[:40])}? Type allow {code:06d} to approve.", flush=True)
            if (
                select.select([sys.stdin], [], [], 90)[0]
                and sys.stdin.readline().strip() == f"allow {code:06d}"
                and not self.cast
            ):
                peer.touch()
                wire.send("paired")
                print("Paired.", flush=True)
            else:
                wire.send("stopped", reason="refused")
        finally:
            self.pairing.release()

    def connect(self, sock):
        wire = Wire(sock, self.ctx)
        hello = wire.expect("hello")
        if hello.get("v") != 2:
            return
        peer = self.peers / wire.peer.hex()
        paired = peer.is_file()
        if "media" in hello:
            cast = self.cast
            if paired and cast:
                cast.attach(wire, base64.b64decode(hello["media"], validate=True))
            return
        wire.send(
            "hello", v=2, paired=paired, name="Nightglass", **({"capabilities": CAPS} if paired else {})
        )
        if not paired:
            self.pair(wire, peer, str(hello.get("name", "?")))
            return
        spec = wire.expect("start")["spec"]
        if not supported(spec):
            wire.send("stopped", reason="unsupported")
            return
        with self.lock:
            if self.cast:
                wire.send("stopped", reason="busy")
                return
            self.cast = cast = Cast(wire.peer, spec)
        try:
            wire.send("ready", session=base64.b64encode(cast.token).decode())
            self.control(wire, cast)
        finally:
            cast.close()
            with self.lock:
                self.cast = None

    def control(self, wire, cast):
        began = last = report = time.monotonic()
        paused = False
        while not cast.closed:
            now = time.monotonic()
            if now - last > 10 or (not cast.media and now - began > 8):
                return
            if now >= report:
                wire.send(
                    "state",
                    state="paused" if paused else "playing" if cast.init else "buffering",
                    position=cast.position,
                    buffer=0,
                    rendered=cast.rendered,
                    dropped=0,
                    volume=1,
                )
                report = now + 0.3
            if wire.tls.pending() or select.select([wire.socket], [], [], 0.2)[0]:
                kind, msg = wire.frame()
                if kind or msg["t"] == "stop":
                    return
                if msg["t"] in ("pause", "resume"):
                    paused = msg["t"] == "pause"
                last = time.monotonic()


class Limited:
    daemon_threads = True

    def process_request(self, request, address):
        if not local(address[0]) or not self.slots.acquire(False):
            request.close()
            return
        request.settimeout(8)
        super().process_request(request, address)

    def process_request_thread(self, request, address):
        try:
            super().process_request_thread(request, address)
        finally:
            self.slots.release()

    def handle_error(self, request, address):
        print("Connection ended.", file=sys.stderr)


class LocalHTTP(Limited, ThreadingHTTPServer):
    slots = threading.BoundedSemaphore(16)


class Listener(Limited, socketserver.ThreadingTCPServer):
    slots = threading.BoundedSemaphore(16)
    allow_reuse_address = True


class Sender(socketserver.BaseRequestHandler):
    def handle(self):
        try:
            self.server.receiver.connect(self.request)
        except (SSL.Error, OSError, EOFError, KeyError, ValueError, TypeError, IndexError, StopIteration):
            return


def receive():
    os.umask(0o077)
    config = Path(os.environ.get("XDG_CONFIG_HOME") or Path.home() / ".config")
    with LocalHTTP(("127.0.0.1", 46982), Player) as http, Listener(("", 46980), Sender) as listener:
        receiver = Receiver(config / "bubo-nightglass")
        http.receiver = listener.receiver = receiver
        threading.Thread(target=http.serve_forever, daemon=True).start()
        addresses = [
            ip.ip
            for adapter in ifaddr.get_adapters()
            for ip in adapter.ips
            if ip.is_IPv4 and local(ip.ip) and not ip.ip.startswith("127.")
        ]
        with contextlib.ExitStack() as stack:
            if addresses:
                mdns = Zeroconf(interfaces=addresses)
                stack.callback(mdns.close)
                service = "_elementcast._tcp.local."
                info = ServiceInfo(
                    service,
                    "Nightglass." + service,
                    port=46980,
                    parsed_addresses=addresses,
                    properties={"id": receiver.fingerprint.hex()[:16]},
                    server=f"bubo-{receiver.fingerprint.hex()[:16]}.local.",
                )
                mdns.register_service(info, allow_name_change=True)
                stack.callback(mdns.unregister_service, info)
            print(f"Receiver key: {receiver.key}", flush=True)
            print("Nightglass listening on", ", ".join(addresses) or "127.0.0.1", flush=True)
            listener.serve_forever()
