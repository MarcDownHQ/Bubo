import argparse
from http.server import BaseHTTPRequestHandler, HTTPServer
import json
from pathlib import Path
import socket
import shutil
import subprocess
import threading
from urllib.request import build_opener, ProxyHandler, Request

from witness import check, forward

SOURCE = Path("media/ElementTest.mp4").resolve()


def mpv():
    with socket.socket(socket.AF_UNIX) as control:
        control.settimeout(3)
        control.connect(".local-lab/mpv.sock")
        reader = control.makefile("rb")

        def command(*args):
            control.sendall(json.dumps({"command": args, "request_id": 1}).encode()+b"\n")
            while True:
                result = json.loads(reader.readline())
                if result.get("request_id") == 1:
                    if result["error"] != "success":
                        raise RuntimeError(result["error"])
                    return result.get("data")

        if command("get_property", "path") != str(SOURCE):
            raise ValueError("This probe accepts the generated fixture only")
        command("set_property", "pause", True)
        tracks = command("get_property", "track-list")
        selection = []
        for kind in ("video", "audio"):
            track, = [t for t in tracks if t["type"] == kind and t["selected"]]
            if track.get("external") or track.get("albumart") or track.get("image"):
                raise ValueError("Only embedded media is supported")
            selection.append(track["ff-index"])
        position = command("get_property", "time-pos")
    frames = subprocess.check_output(["ffprobe", "-v", "error", "-select_streams", str(selection[0]),
        "-show_packets", "-show_entries", "packet=pts_time,dts_time,flags", "-of", "json", str(SOURCE)])
    key = max((p for p in json.loads(frames)["packets"] if "K" in p["flags"]
               and float(p["pts_time"]) <= position), key=lambda p:float(p["pts_time"]))
    print("mpv selection", selection, "position", position, "keyframe", key["pts_time"])
    return selection, max(0, float(key["dts_time"]))


class Fixture(BaseHTTPRequestHandler):
    def do_GET(self):
        if self.path != "/LAB_PRIVATE_SENTINEL" or self.headers.get("Cookie") != "lab=LAB_PRIVATE_SENTINEL":
            self.send_error(403)
            return
        self.send_response(200)
        self.send_header("Content-Length", str(SOURCE.stat().st_size))
        self.end_headers()
        with SOURCE.open("rb") as media:
            for chunk in iter(lambda:media.read(65536), b""):
                self.wfile.write(chunk)


def send(selection, start, stream=None, verify_only=False, deliver=forward):
    args = ["ffmpeg", "-v", "error", "-nostdin", "-protocol_whitelist", "file,pipe",
            "-i", "pipe:0" if stream else str(SOURCE)]
    if start:
        args += ["-ss", str(start)]
    args += ["-map", f"0:{selection[0]}", "-map", f"0:{selection[1]}", "-map_metadata", "-1",
             "-map_chapters", "-1", "-c", "copy", "-movflags", "delay_moov+frag_keyframe+default_base_moof",
             "-f", "mp4", "pipe:1"]
    with subprocess.Popen(args, stdin=subprocess.PIPE if stream else None, stdout=subprocess.PIPE) as process:
        if stream:
            def pump():
                with process.stdin:
                    shutil.copyfileobj(stream,process.stdin)
            worker = threading.Thread(target=pump)
            worker.start()
        chunks = iter(lambda:process.stdout.read(65536), b"")
        data = b"".join(chunks) if verify_only else deliver(chunks)
        if stream:
            worker.join()
        if process.wait():
            raise RuntimeError("Remux failed")
    if check(SOURCE, data, selection, start > 0) > 1:
        raise ValueError("Relative timestamp spread exceeds 1 ms")


def private_stream(verify_only, deliver=forward):
    with HTTPServer(("127.0.0.1",0), Fixture) as server:
        print("Fixture port", server.server_port, flush=True)
        url = f"http://127.0.0.1:{server.server_port}/LAB_PRIVATE_SENTINEL"
        request = Request(url, headers={"Cookie":"lab=LAB_PRIVATE_SENTINEL"})
        threading.Thread(target=server.handle_request, daemon=True).start()
        with build_opener(ProxyHandler({})).open(request, timeout=10) as response:
            send((0,1), 0, response, verify_only, deliver)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("source",choices=["mpv","cookie","local"])
    parser.add_argument("--verify-only",action="store_true")
    args = parser.parse_args()
    if args.source == "cookie":
        private_stream(args.verify_only)
    else:
        selection, start = mpv() if args.source == "mpv" else ((0,1),0)
        send(selection,start,verify_only=args.verify_only)
