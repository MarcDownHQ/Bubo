import base64
import io
import json
import queue
import runpy
import struct
import subprocess
import unittest
from contextlib import redirect_stderr, redirect_stdout
from fractions import Fraction
from types import SimpleNamespace
from unittest.mock import Mock, call, patch

import av
import sender

RELAY = "http://127.0.0.1:8080/" + "f" * 32 + "/0.m3u8"
TV = "0123456789abcdef"


def command(*args):
    with (
        patch("sys.argv", ["bubo-nightglass", *args]),
        redirect_stdout(io.StringIO()) as output,
    ):
        runpy.run_module("main", run_name="__main__")
        return output.getvalue()


def packet(**message):
    data = json.dumps(message).encode()
    return struct.pack("<I", len(data)) + data


class Commands(unittest.TestCase):
    @patch("sender.Bridge")
    def test_receive_and_cast(self, bridge):
        with patch("receiver.receive") as receive:
            command("receive")
            receive.assert_called_once_with()
            bridge.assert_not_called()
        with patch("sender.cast") as cast:
            command("cast", TV)
            cast.assert_called_once_with(bridge.return_value, TV)
            bridge.return_value.close.assert_called_once_with()

    @patch("sender.Bridge")
    def test_list_and_pair(self, bridge):
        paired = [{"name": "TV", "id": TV}]
        bridge.return_value.list.return_value = paired
        self.assertEqual(json.loads(command("list")), paired)
        bridge.return_value.pair.return_value = TV
        self.assertEqual(command("pair", "192.168.1.4").strip(), TV)
        bridge.return_value.pair.assert_called_once_with("192.168.1.4")
        self.assertEqual(bridge.return_value.close.call_count, 2)

    @patch("sender.Bridge")
    def test_interrupt_and_failure_close_the_bridge(self, bridge):
        bridge.return_value.list.side_effect = [
            KeyboardInterrupt,
            RuntimeError("private details"),
        ]
        self.assertEqual(command("list"), "")
        with self.assertRaises(SystemExit) as caught:
            command("list")
        self.assertNotIn("private details", str(caught.exception))
        self.assertIn("Bubo", str(caught.exception))
        self.assertEqual(bridge.return_value.close.call_count, 2)


class NativeBridge(unittest.TestCase):
    def bridge(self, data):
        child = Mock(stdin=io.BytesIO(), stdout=io.BytesIO(data))
        with (
            patch("sender.Path.is_file", return_value=True),
            patch("sender.subprocess.Popen", return_value=child),
        ):
            bridge = sender.Bridge()
        self.addCleanup(bridge.close)
        return bridge

    def test_missing_installation(self):
        with (
            patch("sender.Path.is_file", return_value=False),
            self.assertRaisesRegex(RuntimeError, "Install"),
        ):
            sender.Bridge()

    def test_list_filters_state_and_unpaired_devices(self):
        raw = (
            packet(t="state")
            + packet(t="hello")
            + packet(
                t="tvs",
                tvs=[
                    dict(id=TV, name="Bedroom", paired=True),
                    dict(id="other", paired=False),
                ],
            )
        )
        self.assertEqual(self.bridge(raw).list(), [dict(id=TV, name="Bedroom")])

    def test_pairing_writes_native_messages(self):
        bridge = self.bridge(packet(t="code") + packet(t="confirm") + packet(t="paired", id=TV))
        with (
            patch("builtins.input", return_value=" 012345 "),
            redirect_stderr(io.StringIO()) as prompts,
        ):
            self.assertEqual(bridge.pair("10.0.0.1"), TV)
        self.assertIn("Approve", prompts.getvalue())
        self.assertEqual(
            bridge.child.stdin.getvalue(),
            packet(t="pair", address="10.0.0.1") + packet(t="code", code="012345"),
        )

    def test_bad_or_closed_connection(self):
        for raw in [
            b"",
            b"bad",
            struct.pack("<I", 1048577),
            packet(t="stopped"),
            packet(a=1),
        ]:
            with (
                self.subTest(raw=raw),
                self.assertRaisesRegex(RuntimeError, "connection closed"),
            ):
                self.bridge(raw).receive(timeout=2)

    def test_stalled_bridge_is_killed_after_grace_period(self):
        child = Mock()
        child.stdin.close.side_effect = BrokenPipeError
        child.wait.side_effect = [subprocess.TimeoutExpired("bridge", 2), 0]
        bridge = object.__new__(sender.Bridge)
        bridge.child = child
        bridge.close()
        self.assertEqual(child.wait.call_args_list, [call(timeout=2), call()])
        child.kill.assert_called_once_with()
        child.stdout.close.assert_called_once_with()


def picture(ms):
    frame = av.VideoFrame(160, 90, "yuv420p")
    frame.time_base = Fraction(1, 1000)
    frame.pts = ms
    for plane in frame.planes:
        plane.update(bytes(plane.buffer_size))
    return frame


def sound(ms):
    frame = av.AudioFrame(format="s16", layout="stereo", samples=1920)
    frame.time_base = Fraction(1, 1000)
    frame.sample_rate = 48000
    frame.pts = ms
    for plane in frame.planes:
        plane.update(bytes(plane.buffer_size))
    return frame


class Stream(unittest.TestCase):
    def test_reorders_buffers_and_drops_untimed_frames(self):
        source = Mock()
        source.decode.return_value = [picture(t) for t in (40, None, 0, 40, 800)]
        frames = list(sender.ordered_frames(source, ["video"]))
        source.decode.assert_called_once_with("video")
        self.assertEqual([frame.pts for frame in frames], [0, 40, 40, 800])
        self.assertIs(frames[1], source.decode.return_value[0])

    def stream(self, frames, audio=False):
        source = Mock()
        source.streams = SimpleNamespace(video=[picture(0)], audio=["audio"] if audio else [])
        bridge = Mock(messages=queue.Queue())
        bridge.receive.side_effect = lambda: bridge.messages.get_nowait()
        bridge.messages.put(dict(t="hello"))
        bridge.messages.put(dict(t="ready"))

        def sent(kind, **fields):
            if kind == "v" and fields["p"] == 0:
                bridge.messages.put(dict(t="keyframe"))

        bridge.send.side_effect = sent
        source.decode.return_value = frames
        with redirect_stdout(io.StringIO()) as output, patch("sender.time") as clock:
            clock.monotonic.return_value = 10
            sender.stream(bridge, TV, source)
        self.assertEqual(output.getvalue(), "ready\n")
        self.assertEqual(bridge.send.call_args_list[-1], call("stop"))
        return bridge.send.call_args_list, clock

    def test_transcodes_tracks_and_honors_keyframe_request(self):
        calls, clock = self.stream([picture(0), sound(0), picture(10), picture(40), picture(90)], audio=True)
        self.assertEqual(
            calls[0],
            call(
                "start",
                tv=TV,
                spec={
                    "video": {"width": 160, "height": 90},
                    "audio": {"rate": 48000, "channels": 2},
                },
            ),
        )
        video = [message.kwargs for message in calls if message.args == ("v",)]
        self.assertEqual([m["p"] for m in video], [0, 40000, 90000])
        self.assertTrue(video[0]["k"] and video[1]["k"])
        audio = [message.kwargs for message in calls if message.args == ("a",)]
        self.assertEqual(audio[0]["p"], 0)
        for msg in [*audio, *video]:
            self.assertTrue(base64.b64decode(msg["d"], validate=True))
        clock.sleep.assert_called_with(0.09)

    def test_discontinuities_do_not_sleep_through_a_time_jump(self):
        calls, clock = self.stream([picture(1000), picture(1500), picture(500), picture(10000)])
        self.assertNotIn("audio", calls[0].kwargs["spec"])
        clock.sleep.assert_called_once_with(0.5)
        self.assertEqual([c.kwargs["p"] for c in calls if c.args == ("v",)], [0, 500000])

    def test_no_picture(self):
        with self.assertRaisesRegex(RuntimeError, "No video frames"):
            self.stream([])

    def test_rejects_bad_urls_ports_and_tv_ids(self):
        for url, tv in [
            (RELAY, "invalid"),
            (RELAY.replace("8080", "99999"), TV),
            ("file:///x", TV),
        ]:
            with patch("sys.stdin", io.StringIO(url)), self.assertRaises(ValueError):
                sender.cast(Mock(), tv)

    def test_open_relay_and_stop_on_stdin_close(self):
        bridge = Mock()
        with (
            patch("sys.stdin", io.StringIO(RELAY + "\n")),
            patch("sender.threading.Thread") as thread,
            patch("sender.av.open") as opened,
            patch("sender.av.logging.set_level"),
            patch("sender.stream") as stream,
        ):
            sender.cast(bridge, TV)
            thread.return_value.start.assert_called_once_with()
            opened.assert_called_once_with(
                RELAY,
                timeout=(12, 10),
                options={"protocol_whitelist": "tcp,http,crypto"},
            )
            stream.assert_called_once_with(bridge, TV, opened.return_value.__enter__.return_value)
        with (
            patch("sender.os.read", return_value=b""),
            patch("sender.os._exit") as exit_process,
        ):
            thread.call_args.kwargs["target"]()
        bridge.child.terminate.assert_called_once_with()
        bridge.child.wait.assert_called_once_with()
        exit_process.assert_called_once_with(0)
