import base64
import heapq
import json
import os
import queue
import re
import struct
import subprocess
import sys
import threading
import time
from fractions import Fraction
from pathlib import Path

import av

ORIGIN = "chrome-extension://lnbekcaficdfkghlnghbbboehooncfgl/"
RELAY = re.compile(r"http://127\.0\.0\.1:([1-9][0-9]{0,4})/[0-9a-f]{32}/[0-9]+(?:\.[a-zA-Z0-9]{1,5})?")


class Bridge:
    def __init__(self):
        binary = Path(__file__).resolve().parent.parent / "dist/bubo-bridge"
        if not binary.is_file():
            raise RuntimeError("Install the Bubo bridge first.")
        self.child = subprocess.Popen([binary, ORIGIN], stdin=subprocess.PIPE, stdout=subprocess.PIPE)
        self.messages = queue.Queue(maxsize=64)
        threading.Thread(target=self.read, daemon=True).start()

    def read(self):
        try:
            while header := self.child.stdout.read(4):
                (size,) = struct.unpack("<I", header)
                if not 0 < size <= 1024 * 1024:
                    break
                msg = json.loads(self.child.stdout.read(size))
                if msg["t"] != "state":
                    self.messages.put(msg)
        except (OSError, ValueError, KeyError, struct.error):
            return
        finally:
            self.messages.put({"t": "failed"})

    def receive(self, timeout=12):
        msg = self.messages.get(timeout=timeout)
        if msg["t"] in ("failed", "stopped"):
            raise RuntimeError("Bubo connection closed.")
        return msg

    def send(self, kind, **fields):
        data = json.dumps(dict(t=kind, **fields)).encode()
        self.child.stdin.write(struct.pack("<I", len(data)) + data)
        self.child.stdin.flush()

    def close(self):
        try:
            self.child.stdin.close()
        except BrokenPipeError:
            pass
        try:
            self.child.wait(timeout=2)
        except subprocess.TimeoutExpired:
            self.child.kill()
            self.child.wait()
        self.child.stdout.close()

    def list(self):
        while True:
            msg = self.receive()
            if msg["t"] == "tvs":
                return [{"id": tv["id"], "name": tv["name"]} for tv in msg["tvs"] if tv["paired"]]

    def pair(self, address):
        self.send("pair", address=address)
        while True:
            msg = self.receive(100)
            match msg["t"]:
                case "code":
                    print("Enter the code on the receiver:", file=sys.stderr, flush=True)
                    self.send("code", code=input().strip())
                case "confirm":
                    print("Approve on the receiver.", file=sys.stderr, flush=True)
                case "paired":
                    return msg["id"]


def encoder(video):
    codec = av.CodecContext.create("libx264", "w")
    ratio = min(1, 1920 / video.width, 1080 / video.height)
    codec.width, codec.height = (int(n * ratio / 2) * 2 for n in (video.width, video.height))
    codec.pix_fmt = "yuv420p"
    codec.time_base = Fraction(1, 90000)
    codec.framerate = Fraction(30)
    codec.options = {
        "preset": "veryfast",
        "tune": "zerolatency",
        "crf": "22",
        "x264-params": "keyint=30:repeat-headers=1:annexb=1:vbv-maxrate=6000:vbv-bufsize=3000",
    }
    codec.open()
    return codec


def ordered_frames(source, tracks):
    pending = []
    for index, frame in enumerate(source.decode(*tracks)):
        if frame.pts is None:
            continue
        heapq.heappush(pending, (frame.time, index, frame))
        while len(pending) >= 32 or (pending and frame.time - pending[0][0] >= 0.4):
            yield heapq.heappop(pending)[2]
    while pending:
        yield heapq.heappop(pending)[2]


def stream(bridge, tv, source):
    video = source.streams.video[0]
    h264 = encoder(video)
    spec = {"video": {"width": h264.width, "height": h264.height}}
    tracks = [video]
    if source.streams.audio:
        tracks.append(source.streams.audio[0])
        spec["audio"] = {"rate": 48000, "channels": 2}
        opus = av.CodecContext.create("libopus", "w")
        opus.sample_rate, opus.layout, opus.format = 48000, "stereo", "s16"
        opus.bit_rate = 128000
        opus.open()
        resampler = av.AudioResampler(format="s16", layout="stereo", rate=48000, frame_size=960)
    bridge.send("start", tv=tv, spec=spec)
    while bridge.receive()["t"] != "ready":
        pass
    announced = False
    start = origin = None
    last_video = -1
    force = True
    for frame in ordered_frames(source, tracks):
        while not bridge.messages.empty():
            msg = bridge.receive()
            if msg["t"] in ("slow", "keyframe"):
                force = True
        if start is None:
            start, origin = time.monotonic(), frame.time
        pts = frame.time - origin
        now = time.monotonic() - start
        if abs(pts - now) > 3:
            origin, pts, force = frame.time - now, now, True
        if pts < 0:
            continue
        if pts > now:
            time.sleep(pts - now)
        if isinstance(frame, av.VideoFrame):
            if pts - last_video < 0.032:
                continue
            last_video = pts
            picture = frame.reformat(h264.width, h264.height, "yuv420p")
            picture.time_base = h264.time_base
            picture.pts = round(pts * 90000)
            picture.pict_type = av.video.frame.PictureType.I if force else av.video.frame.PictureType.NONE
            force = False
            for packet in h264.encode(picture):
                bridge.send(
                    "v", k=packet.is_keyframe, p=round(pts * 1e6), d=base64.b64encode(packet).decode()
                )
                if not announced:
                    print("ready", flush=True)
                    announced = True
        else:
            frame.time_base = Fraction(1, frame.sample_rate)
            frame.pts = round(pts * frame.sample_rate)
            for block in resampler.resample(frame):
                for packet in opus.encode(block):
                    bridge.send(
                        "a", p=max(0, round(packet.pts * 1e6 / 48000)), d=base64.b64encode(packet).decode()
                    )
    bridge.send("stop")
    if not announced:
        raise RuntimeError("No video frames")


def cast(bridge, tv):
    url = sys.stdin.readline(2048).removesuffix("\n")
    match = RELAY.fullmatch(url)
    if not match or int(match[1]) > 65535 or not re.fullmatch("[0-9a-f]{16}", tv):
        raise ValueError("Invalid Nightglass request")

    def disconnect():
        os.read(0, 1)
        bridge.child.terminate()
        bridge.child.wait()
        os._exit(0)

    threading.Thread(target=disconnect, daemon=True).start()
    av.logging.set_level(av.logging.PANIC)
    with av.open(url, timeout=(12, 10), options={"protocol_whitelist": "tcp,http,crypto"}) as source:
        stream(bridge, tv, source)
