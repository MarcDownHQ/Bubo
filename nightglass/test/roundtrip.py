import contextlib
import json
import os
import re
import select
import signal
import struct
import subprocess
import tempfile
import urllib.error
import urllib.request
from pathlib import Path

os.chdir(Path(__file__).resolve().parents[2])
cli = "dist/bubo-nightglass"


def line(proc):
    assert select.select([proc.stdout], [], [], 20)[0], "timed out"
    data = proc.stdout.readline().decode()
    assert data, f"process exited {proc.poll()}"
    return data.strip()


def send(proc, text):
    proc.stdin.write((text + "\n").encode())
    proc.stdin.flush()


@contextlib.contextmanager
def process(*args):
    with subprocess.Popen(args, stdin=subprocess.PIPE, stdout=subprocess.PIPE, bufsize=0) as proc:
        try:
            yield proc
        finally:
            proc.stdin.close()
            if "receive" in args:
                proc.send_signal(signal.SIGINT)
            try:
                proc.wait(timeout=4)
            except subprocess.TimeoutExpired:
                proc.kill()


def discover():
    with process("dist/bubo-bridge", "chrome-extension://lnbekcaficdfkghlnghbbboehooncfgl/") as bridge:
        for _ in range(5):
            assert select.select([bridge.stdout], [], [], 6)[0], "no mDNS announcement"
            (size,) = struct.unpack("<I", bridge.stdout.read(4))
            response = json.loads(bridge.stdout.read(size))
            if response.get("tvs"):
                (tv,) = response["tvs"]
                assert tv["online"] and not tv["paired"] and tv["name"] == "Nightglass"
                return tv["id"]
        raise AssertionError("Nightglass not discovered")


def check(folder, url):
    os.environ.update(
        XDG_CONFIG_HOME=folder, ELEMENT_CAST_HOME=folder + "/sender", NO_PROXY="*", no_proxy="*"
    )
    with process(cli, "receive") as receiver:
        key = line(receiver).split()[-1]
        assert len(key) == 64
        assert "10.77.0.1" in line(receiver)
        discovered = discover()
        for path in ["status", "live.mkv"]:
            try:
                urllib.request.urlopen(
                    urllib.request.Request(
                        "http://127.0.0.1:46982/" + path, headers={"Authorization": "Bearer wrong"}
                    )
                )
                raise AssertionError("wrong receiver key accepted")
            except urllib.error.HTTPError as error:
                assert error.code == 401
        with process(cli, "pair", "10.77.0.1:46980") as pair:
            code = line(receiver).split()[-1]
            assert re.fullmatch("[0-9]{6}", code)
            send(pair, code)
            assert "Allow" in line(receiver)
            send(receiver, "allow " + code)
            tv = line(pair)
            assert tv == discovered
            assert pair.wait(4) == 0
        assert json.loads(subprocess.check_output([cli, "list"])) == [{"id": tv, "name": "Nightglass"}]
        print("Paired and listed Nightglass", flush=True)
        with process("nightglass/target/test-nightglass-host") as host:
            send(host, key)
            send(host, url)
            outgoing = line(host)
            assert outgoing.startswith("http://127.0.0.1:") and outgoing != url
            print("Nightglass loaded the plugin, denied sharing and showed the idle prompt", flush=True)
            with process(cli, "cast", tv) as cast:
                send(cast, outgoing)
                assert line(cast) == "ready"
                req = urllib.request.Request(
                    "http://127.0.0.1:46982/status", headers={"Authorization": "Bearer " + key}
                )
                for _ in range(50):
                    if urllib.request.urlopen(req, timeout=2).status == 200:
                        break
                    select.select([], [], [], 0.1)
                else:
                    raise RuntimeError("no picture")
                send(host, "play")
                playback = line(host)
                assert playback.startswith("http://127.0.0.1:") and key not in playback
                import av

                with av.open(playback, timeout=7) as source:
                    assert [s.codec_context.name for s in source.streams] == ["h264", "opus"]
                    seen = {"audio": [], "video": []}
                    for frame in source.decode():
                        seen["video" if isinstance(frame, av.VideoFrame) else "audio"].append(frame.time)
                        if all(len(x) >= 55 for x in seen.values()):
                            break
                    assert all(len(x) >= 55 for x in seen.values())
                    print("Last timestamps (s)", seen["audio"][-1], seen["video"][-1])
                    assert abs(seen["audio"][-1] - seen["video"][-1]) < 0.15
                    print("Decoded both tracks through the Nightglass relay", flush=True)
                cast.stdin.close()
                assert cast.wait(timeout=4) == 0
            send(host, "stop")
            assert host.wait(timeout=4) == 0


if __name__ == "__main__":
    import http.server
    import threading

    class Video(http.server.BaseHTTPRequestHandler):
        def do_GET(self):
            assert self.headers.get("X-Test") == "fixture"
            manifest = self.path == "/live.m3u8"
            assert manifest or self.path == "/fixture.ts"
            self.send_response(200)
            self.send_header("Content-Type", "application/vnd.apple.mpegurl" if manifest else "video/mp2t")
            self.end_headers()
            try:
                self.wfile.write(playlist if manifest else fixture)
            except OSError:
                pass

        def log_message(self, *args):
            pass

    playlist = b"#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:16\n#EXT-X-MEDIA-SEQUENCE:0\n#EXTINF:16,\nfixture.ts\n#EXT-X-ENDLIST\n"
    fixture = subprocess.check_output(
        [
            "ffmpeg",
            "-v",
            "error",
            "-f",
            "lavfi",
            "-i",
            "testsrc2=size=480x270:rate=30",
            "-f",
            "lavfi",
            "-i",
            "sine=frequency=440:sample_rate=48000",
            "-t",
            "16",
            "-c:v",
            "libx264",
            "-preset",
            "ultrafast",
            "-c:a",
            "aac",
            "-f",
            "mpegts",
            "-",
        ]
    )
    with (
        http.server.ThreadingHTTPServer(("127.0.0.1", 0), Video) as http,
        tempfile.TemporaryDirectory() as folder,
    ):
        url = f"http://127.0.0.1:{http.server_port}/"
        threading.Thread(target=http.serve_forever, daemon=True).start()
        check(folder + "/ts", url + "fixture.ts")
        check(folder + "/hls", url + "live.m3u8")
