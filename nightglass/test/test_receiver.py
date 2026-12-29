import base64
import io
import json
import socket
import ssl
import struct
import tempfile
import threading
import unittest
from concurrent.futures import ThreadPoolExecutor
from contextlib import redirect_stderr, redirect_stdout
from http.client import HTTPConnection
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import Mock, call, patch

import av
import receiver
from matroska import sample
from OpenSSL import SSL
from receiver import Cast, LocalHTTP, Player, Receiver, Wire, digest, supported
from sender import encoder

SPEC = {
    "live": True,
    "video": {"mime": "video/avc", "width": 160, "height": 90},
    "audio": {"mime": "audio/opus", "channels": 2, "rate": 48000},
}


def b64(data):
    return base64.b64encode(data).decode()


def message(data):
    return struct.pack(">IB", len(data) + 1, 0) + data


def keyframe():
    frame = av.VideoFrame(160, 90, "yuv420p")
    frame.pts = 0
    for plane in frame.planes:
        plane.update(bytes(plane.buffer_size))
    return bytes(encoder(frame).encode(frame)[0])


class Framing(unittest.TestCase):
    def test_fragmented_reads_and_writes(self):
        wire = object.__new__(Wire)
        wire.tls = Mock()
        data = message(b'{"t":"hello"}')
        wire.tls.recv.side_effect = [data[:2], data[2:5], data[5:8], data[8:]]
        self.assertEqual(wire.expect("hello"), {"t": "hello"})
        wire.tls.send.side_effect = lambda data: min(len(data), 2)
        wire.send("hello", v=2)
        written = b"".join(c.args[0][:2] for c in wire.tls.send.call_args_list)
        self.assertEqual(written, message(json.dumps({"t": "hello", "v": 2}).encode()))

    def test_deadline_and_readiness(self):
        wire = object.__new__(Wire)
        wire.socket = Mock()
        operation = Mock(side_effect=[SSL.WantWriteError, SSL.WantReadError, b"ready"])
        with patch("receiver.select.select", return_value=([wire.socket], [], [])) as select:
            with patch("receiver.time.monotonic", return_value=0):
                self.assertEqual(wire.io(operation, 3), b"ready")
                self.assertEqual(
                    select.call_args_list,
                    [call([], [wire.socket], [], 3), call([wire.socket], [], [], 3)],
                )
                with self.assertRaises(TimeoutError):
                    wire.io(Mock(side_effect=SSL.WantReadError), 0)

    def test_closed_and_malformed_control_messages(self):
        wire = object.__new__(Wire)
        wire.tls = Mock()
        wire.tls.recv.return_value = b""
        with self.assertRaises(EOFError):
            wire.frame()
        for data in [b"[" * 65, b"[]", b'{"t":1}', b'{"t":"start"}']:
            wire.tls.recv.side_effect = [message(data)[:5], data]
            with self.subTest(data=data), self.assertRaises(ValueError):
                wire.expect("hello")


class Media(unittest.TestCase):
    def test_video_dimensions_and_audio_capability(self):
        self.assertTrue(supported(SPEC))
        for width in [True, -1, 0, 16385]:
            self.assertFalse(supported(dict(SPEC, video=dict(SPEC["video"], width=width))))
        self.assertFalse(supported(dict(SPEC, audio=dict(SPEC["audio"], mime="audio/flac"))))

    def test_invalid_annex_b(self):
        for frame in [b"unframed", b"\0\0\1x" * 1025]:
            with self.assertRaisesRegex(ValueError, "Annex B"):
                sample(SPEC, 1, True, 0, frame)

    def test_waits_for_video_keyframe_then_muxes_and_ends(self):
        cast = Cast(b"owner", SPEC)
        wire = Mock(peer=cast.peer)
        wire.frame.side_effect = [
            (0, {"t": "ping"}),
            (2, struct.pack(">Bq", 0, 0) + b"early"),
            (1, struct.pack(">Bq", 1, 9000) + keyframe()),
            (0, {"t": "end"}),
        ]
        cast.attach(wire, cast.token)
        self.assertTrue(cast.closed)
        self.assertEqual((cast.position, cast.rendered, cast.count), (9000, 1, 1))
        data = b"".join(cast.watch())
        with av.open(io.BytesIO(data)) as container:
            self.assertEqual([s.codec_context.name for s in container.streams], ["h264", "opus"])
            (frame,) = container.decode(video=0)
            self.assertEqual((frame.width, frame.height), (160, 90))

    def test_media_rejects_bad_packet_and_closes(self):
        for frame in [
            (0, {"t": "start"}),
            (1, b"x"),
            (2, bytes(10)),
            (1, b"\2" + bytes(9)),
            (1, struct.pack(">Bq", 1, -1) + b"x"),
        ]:
            cast = Cast(b"owner", {"video": SPEC["video"]})
            wire = Mock(peer=cast.peer)
            wire.frame.return_value = frame
            with self.subTest(frame=frame), self.assertRaises(ValueError):
                cast.attach(wire, cast.token)
            self.assertTrue(cast.closed)
            self.assertEqual(cast.count, 0)

    def test_viewer_timeout(self):
        cast = Cast(b"owner", SPEC)
        cast.init = b"initialization"
        with patch.object(cast.condition, "wait_for", return_value=False):
            self.assertEqual(list(cast.watch()), [cast.init])


class Sessions(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.folder = Path(temp.name)
        self.receiver = Receiver(self.folder)
        self.peer = b"identity"
        self.path = self.receiver.peers / self.peer.hex()

    def test_credentials_persist_and_corrupt_key_is_rejected(self):
        again = Receiver(self.folder)
        self.assertEqual(self.receiver.key, again.key)
        self.assertEqual(self.receiver.fingerprint, again.fingerprint)
        (self.folder / "key").write_text("bad")
        with self.assertRaises(ValueError):
            Receiver(self.folder)

    def test_tls_handshake_with_local_client_certificate(self):
        pem = str(self.folder / "receiver.pem")
        ctx = ssl.create_default_context(cafile=pem)
        ctx.load_cert_chain(pem)
        with ThreadPoolExecutor(max_workers=1) as pool:
            server, client = socket.socketpair()
            client.settimeout(5)
            with server, client:
                accepted = pool.submit(Wire, server, self.receiver.ctx)
                with ctx.wrap_socket(client, server_hostname="Bubo Nightglass") as secure:
                    wire = accepted.result(timeout=5)
                    self.assertEqual(secure.version(), "TLSv1.3")
                    self.assertEqual(wire.peer, self.receiver.fingerprint)
                    secure.sendall(struct.pack(">IB", 4, 1) + b"abc")
                    self.assertEqual(wire.frame(media=True), (1, b"abc"))

    def test_pairing_requires_commitment_and_explicit_confirmation(self):
        own, remote = b"a" * 32, b"b" * 32
        proof = digest(b"bubo pairing 1", self.peer, self.receiver.fingerprint, remote, own)
        code = int.from_bytes(proof[:4]) % 1000000
        for approval in ["no", f"allow {code:06d}"]:
            wire = Mock(peer=self.peer)
            wire.expect.side_effect = [
                {"v": 2, "name": "TV"},
                {"commit": b64(digest(remote))},
                {"nonce": b64(remote)},
                {},
            ]
            with (
                patch("receiver.Wire", return_value=wire),
                patch("receiver.secrets.token_bytes", return_value=own),
                patch("receiver.select.select", return_value=([True], [], [])),
                patch("sys.stdin", io.StringIO(approval)),
                redirect_stdout(io.StringIO()) as output,
            ):
                self.receiver.connect(Mock())
            self.assertIn(f"code {code:06d}", output.getvalue())
            self.assertEqual(
                wire.send.call_args_list[0],
                call("hello", v=2, paired=False, name="Nightglass"),
            )
            self.assertEqual(wire.send.call_args_list[1], call("nonce", nonce=b64(own)))
            if approval == "no":
                self.assertFalse(self.path.exists())
                self.assertEqual(wire.send.call_args, call("stopped", reason="refused"))
            else:
                self.assertTrue(self.path.is_file())
                self.assertEqual(wire.send.call_args, call("paired"))

    def test_failed_or_busy_pairing(self):
        wire = Mock()
        wire.expect.side_effect = [{"commit": b64(b"wrong")}, {"nonce": b64(bytes(32))}]
        with self.assertRaises(ValueError):
            self.receiver.pair(wire, self.path, "TV")
        self.assertFalse(self.receiver.pairing.locked())
        wire.expect.side_effect = None
        wire.expect.return_value = {"commit": b64(bytes(32))}
        with self.receiver.pairing:
            self.receiver.pair(wire, self.path, "TV")
        self.receiver.cast = Cast(self.peer, SPEC)
        self.receiver.pair(wire, self.path, "TV")
        self.assertEqual(wire.send.call_args_list[-2:], [call("stopped", reason="busy")] * 2)
        self.assertFalse(self.path.exists())

    def connect(self, hello, spec=SPEC):
        wire = Mock(peer=self.peer)
        wire.expect.side_effect = [hello, {"spec": spec}]
        wire.frame.return_value = (0, {"t": "stop"})
        with patch("receiver.Wire", return_value=wire):
            self.receiver.connect(Mock())
        return wire.send.call_args_list

    def test_start_requires_supported_spec_and_free_receiver(self):
        self.path.touch()
        self.assertEqual(self.connect({"v": 1}), [])
        self.assertEqual(
            self.connect({"v": 2}, dict(SPEC, live=False))[-1],
            call("stopped", reason="unsupported"),
        )
        calls = self.connect({"v": 2})
        self.assertEqual(
            calls[0],
            call("hello", v=2, paired=True, name="Nightglass", capabilities=receiver.CAPS),
        )
        self.assertEqual(calls[1].args, ("ready",))
        self.assertEqual(len(base64.b64decode(calls[1].kwargs["session"])), 32)
        self.assertEqual(calls[2].kwargs["state"], "buffering")
        self.assertIsNone(self.receiver.cast)
        self.receiver.cast = Cast(self.peer, SPEC)
        self.assertEqual(self.connect({"v": 2})[-1], call("stopped", reason="busy"))

    def test_media_hello_checks_pairing(self):
        cast = self.receiver.cast = Mock()
        hello = {"v": 2, "media": b64(b"token")}
        self.assertEqual(self.connect(hello), [])
        cast.attach.assert_not_called()
        self.path.touch()
        self.connect(hello)
        self.assertEqual(cast.attach.call_args.args[1], b"token")

    def test_pause_resume_and_media_deadline(self):
        wire = Mock()
        cast = Cast(self.peer, SPEC)
        cast.init = b"header"
        wire.frame.side_effect = [
            (0, {"t": "pause"}),
            (0, {"t": "resume"}),
            (0, {"t": "ping"}),
        ]
        with patch("receiver.time.monotonic", side_effect=[0, 0, 0, 1, 1, 2, 2, 9]):
            self.receiver.control(wire, cast)
        self.assertEqual(
            [c.kwargs["state"] for c in wire.send.call_args_list],
            ["playing", "paused", "playing"],
        )
        self.assertFalse(cast.closed)


class Servers(unittest.TestCase):
    def test_authenticated_player_readiness_and_stream(self):
        with LocalHTTP(("127.0.0.1", 0), Player) as http:
            http.receiver = SimpleNamespace(key="a" * 64, cast=None)
            thread = threading.Thread(target=http.serve_forever, kwargs={"poll_interval": 0.02})
            thread.start()
            try:

                def get(path, key=http.receiver.key):
                    client = HTTPConnection(*http.server_address, timeout=3)
                    try:
                        client.request("GET", path, headers={"Authorization": "Bearer " + key})
                        response = client.getresponse()
                        return response.status, response.headers, response.read()
                    finally:
                        client.close()

                self.assertEqual(get("/status", "wrong")[0], 401)
                self.assertEqual(get("/status")[0], 204)
                self.assertEqual(get("/live.mkv")[0], 404)
                cast = http.receiver.cast = Cast(b"owner", SPEC)
                cast.add(1, True, 0, keyframe())
                self.assertEqual(get("/status")[0], 200)
                self.assertEqual(get("/live.mkv", "wrong")[0], 401)
                self.assertEqual(get("/other")[0], 404)
                watch = cast.watch

                def finish_session():
                    stream = watch()
                    yield next(stream)
                    cast.close()
                    yield from stream

                with patch.object(cast, "watch", finish_session):
                    status, headers, body = get("/live.mkv")
                self.assertEqual(status, 200)
                self.assertEqual(headers["Cache-Control"], "no-store")
                self.assertEqual(headers["Content-Type"], "video/x-matroska")
                self.assertEqual(body, cast.init + cast.blocks[0])
                self.assertEqual(get("/status")[0], 204)
            finally:
                http.shutdown()
                thread.join(timeout=3)

    def test_nonlocal_and_saturated_requests_are_closed(self):
        with LocalHTTP(("127.0.0.1", 0), Player) as http:
            http.slots = threading.BoundedSemaphore(1)
            request = Mock()
            http.process_request(request, ("203.0.113.1", 8000))
            with http.slots:
                http.process_request(request, ("127.0.0.1", 8000))
            self.assertEqual(request.close.call_count, 2)
            request.settimeout.assert_not_called()

    def test_disconnected_sender_and_private_diagnostics(self):
        server = Mock()
        server.receiver.connect.side_effect = EOFError
        request = Mock()
        address = ("127.0.0.1", 8000)
        receiver.Sender(request, address, server)
        server.receiver.connect.assert_called_once_with(request)
        with redirect_stderr(io.StringIO()) as output:
            receiver.Limited().handle_error(request, address)
        self.assertEqual(output.getvalue(), "Connection ended.\n")

    def test_advertisement_uses_only_private_ipv4_and_unregisters_on_exit(self):
        adapter = SimpleNamespace(
            ips=[
                SimpleNamespace(ip=ip, is_IPv4=":" not in ip)
                for ip in ["127.0.0.1", "192.168.10.2", "::1", "203.0.113.3"]
            ]
        )
        with (
            tempfile.TemporaryDirectory() as temp,
            patch.dict("os.environ", XDG_CONFIG_HOME=temp),
            patch("receiver.os.umask") as umask,
            patch("receiver.LocalHTTP") as http,
            patch("receiver.Listener") as listen,
            patch("receiver.threading.Thread") as thread,
            patch("receiver.ifaddr.get_adapters", return_value=[adapter]),
            patch("receiver.Zeroconf") as zeroconf,
            redirect_stdout(io.StringIO()) as output,
        ):
            receiver.receive()
            listener = listen.return_value.__enter__.return_value
            player = http.return_value.__enter__.return_value
            listener.serve_forever.assert_called_once_with()
            thread.assert_called_once_with(target=player.serve_forever, daemon=True)
            thread.return_value.start.assert_called_once_with()
            umask.assert_called_once_with(0o077)
            self.assertIs(player.receiver, listener.receiver)
            self.assertIn("Nightglass listening on 192.168.10.2", output.getvalue())
            self.assertIn(player.receiver.key, output.getvalue())
            zeroconf.assert_called_once_with(interfaces=["192.168.10.2"])
            mdns = zeroconf.return_value
            info = mdns.register_service.call_args.args[0]
            self.assertEqual(info.name, "Nightglass._bubo._tcp.local.")
            self.assertEqual(info.port, 46980)
            self.assertEqual(info.parsed_addresses(), ["192.168.10.2"])
            self.assertEqual(
                info.properties,
                {b"id": player.receiver.fingerprint.hex()[:16].encode()},
            )
            mdns.unregister_service.assert_called_once_with(info)
            mdns.close.assert_called_once_with()
