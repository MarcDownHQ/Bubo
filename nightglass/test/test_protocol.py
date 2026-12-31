import io
import socket
import struct
import unittest
from unittest.mock import Mock, patch

import av
from matroska import sample
from receiver import Cast, Wire, local, supported
from sender import RELAY, encoder

VIDEO = {"mime": "video/avc", "width": 480, "height": 270}
AUDIO = {"mime": "audio/mp4a-latm", "rate": 48000, "channels": 2, "csd": ["EZA="]}


class Protocol(unittest.TestCase):
    def test_only_local_relay(self):
        path = "/" + "f" * 32 + "/0.m3u8"
        self.assertTrue(RELAY.fullmatch("http://127.0.0.1:8080" + path))
        for url in [
            "https://tv.invalid" + path,
            "http://127.0.0.1:1@tv.invalid" + path,
            "http://127.0.0.1:1" + path + "?token=private",
            "file:///etc/hosts",
        ]:
            self.assertIsNone(RELAY.fullmatch(url))

    def test_private_addresses(self):
        for address in ("127.0.0.1", "169.254.1.1", "10.0.0.1", "172.20.100.1", "192.168.1.1"):
            self.assertTrue(local(address))
        for address in ("0.0.0.0", "224.0.0.1", "172.32.0.1", "203.0.113.1"):
            self.assertFalse(local(address))

    def test_invalid_framing(self):
        for size, kind in [(0, 0), (262146, 0), (1, 2), (10, 3), (8388619, 1)]:
            wire = object.__new__(Wire)
            wire.read = Mock(return_value=struct.pack(">IB", size, kind))
            with self.assertRaises(ValueError):
                wire.frame(media=True)
            wire.read.assert_called_once()
        wire.read = Mock(return_value=struct.pack(">IB", 512, 1))
        with self.assertRaises(ValueError):
            wire.expect("hello")
        wire.read.assert_called_once()

    def test_media_attachment_requires_paired_control_identity_and_is_use_once(self):
        cast = Cast(b"owner", {})
        wire = Mock(peer=b"other")
        with self.assertRaises(ValueError):
            cast.attach(wire, cast.token)
        wire.peer = b"owner"
        with self.assertRaises(ValueError):
            cast.attach(wire, b"wrong")
        self.assertIsNone(cast.media)
        wire.frame.return_value = (0, {"t": "end"})
        cast.attach(wire, cast.token)
        wire.send.assert_called_once_with("hello", v=2, paired=True)
        wire.socket.shutdown.assert_called_once_with(socket.SHUT_RDWR)
        with self.assertRaises(ValueError):
            cast.attach(wire, cast.token)

    def test_capabilities(self):
        spec = {"live": True, "video": VIDEO}
        self.assertTrue(supported(spec))
        self.assertTrue(supported(dict(spec, audio=AUDIO)))
        self.assertFalse(supported(dict(spec, live=False)))
        self.assertFalse(supported(dict(spec, video=dict(VIDEO, mime="video/vp9"))))
        self.assertFalse(supported(dict(spec, audio=dict(AUDIO, rate=44100))))

    def test_rolling_window(self):
        cast = Cast(b"", {})
        with patch("receiver.sample", return_value=(b"init", b"key")):
            cast.add(1, True, 0, b"")
        watcher = cast.watch()
        self.assertEqual(next(watcher), b"init")
        with patch("receiver.sample", return_value=(None, b"frame")):
            for i in range(1024):
                cast.add(1, False, i, b"")
        self.assertEqual(len(cast.blocks), 1024)
        self.assertEqual(cast.size, 5 * 1024)
        self.assertEqual(list(watcher), [])

    def test_aac_and_h264(self):
        spec = {"live": True, "video": VIDEO, "audio": AUDIO}
        frame = av.VideoFrame(480, 270, "yuv420p")
        frame.pts = 0
        codec = encoder(frame)
        packet = codec.encode(frame)[0]
        init, video = sample(spec, 1, True, 0, bytes(packet))
        aac = av.CodecContext.create("aac", "w")
        aac.sample_rate, aac.layout, aac.format = 48000, "stereo", "fltp"
        audio = av.AudioFrame(format="fltp", layout="stereo", samples=1024)
        for plane in audio.planes:
            plane.update(bytes(plane.buffer_size))
        audio.sample_rate = 48000
        packets = aac.encode(audio) + aac.encode(None)
        _, sound = sample(spec, 2, False, 0, bytes(packets[0]))
        with av.open(io.BytesIO(init + video + sound)) as source:
            self.assertEqual([s.codec_context.name for s in source.streams], ["h264", "aac"])
            self.assertEqual(len(list(source.decode())), 2)
