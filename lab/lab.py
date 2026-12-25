import json
import re
import subprocess
import os
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import urlsplit

ROOT = Path(__file__).parent
ORIGIN = "http://127.0.0.1:18761"


class Lab(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def send(self, code, body=b"", mime="text/plain", **headers):
        self.send_response(code)
        for key, value in headers.items():
            self.send_header(key.replace("_", "-"), value)
        self.send_header("Content-Type", mime)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        try:
            self.wfile.write(body)
        except (BrokenPipeError, ConnectionResetError):
            pass

    def do_GET(self):
        path = urlsplit(self.path).path
        if path == "/":
            return self.send(200, (ROOT / "lab.html").read_bytes(), "text/html",
                             Set_Cookie="lab=ok; HttpOnly; SameSite=Strict; Path=/")
        if path == "/probe.js":
            return self.send(200, (ROOT / "probe.js").read_bytes(), "text/javascript")
        scripts = {"/hls.js": "hls.js/dist/hls.min.js", "/dash.js": "dashjs/dist/modern/umd/dash.all.min.js"}
        if path in scripts:
            return self.send(200, (ROOT / "node_modules" / scripts[path]).read_bytes(), "text/javascript")
        if re.fullmatch(r"/(demo\.mpd|(?:master|media_[01]|live)\.m3u8|live\d+\.ts|init-stream[01]\.m4s|chunk-stream[01]-\d+\.m4s)", path):
            mime = {"mpd": "application/dash+xml", "m3u8": "application/vnd.apple.mpegurl",
                    "ts": "video/mp2t", "m4s": "video/mp4"}[path.split(".")[-1]]
            try:
                return self.send(200, (ROOT / "media" / path[1:]).read_bytes(), mime)
            except FileNotFoundError:
                return self.send(404)
        match = re.fullmatch(r"/(cors/|private/)?(main\.mp4|other\.mp4|other\.webm|hd\.mp4|main\.webm|fragmented\.mp4)", path)
        if not match:
            return self.send(404)
        authorized = "lab=ok" in self.headers.get("Cookie", "").split("; ")
        print(json.dumps(dict(path=path, peer=self.client_address[0], cookie=authorized)), flush=True)
        if match[1] == "private/" and not authorized:
            return self.send(403)
        data = (ROOT / "media" / match[2]).read_bytes()
        headers = {"Accept_Ranges": "bytes"}
        if match[1] == "cors/":
            headers["Access_Control_Allow_Origin"] = ORIGIN
        requested = re.fullmatch(r"bytes=(\d+)-(\d*)", self.headers.get("Range", ""))
        if requested:
            start = int(requested[1])
            end = min(int(requested[2] or len(data)), len(data) - 1)
            if start > end:
                return self.send(416)
            headers["Content_Range"] = f"bytes {start}-{end}/{len(data)}"
            data = data[start:end+1]
        self.send(206 if requested else 200, data, "video/" + path.split(".")[-1], **headers)

    def fcast(self):
        size = int(self.headers.get("Content-Length", "0"))
        if not (os.getenv("FCAST_PROBE") and 0 < size < 65536
                and self.headers.get("Origin") == ORIGIN
                and self.headers.get("Content-Type") == "application/sdp"
                and self.headers.get("Host") == "127.0.0.1:18761"):
            return self.send(403)
        with subprocess.Popen([os.environ["FCAST_PROBE"], "--nocapture"],
                              env={**os.environ, **({"LONG_TEST":"1"} if self.headers.get("X-Long") == "1" else {})},
                              stdin=subprocess.PIPE, stdout=subprocess.PIPE) as test:
            test.stdin.write(self.rfile.read(size))
            test.stdin.close()
            for line in test.stdout:
                if line.startswith(b"ANSWER "):
                    self.send(200, test.stdout.read(int(line.split()[1])), "application/sdp")
                    break
            else:
                self.send(502)
            print(json.dumps({"fcastExit": test.wait(timeout=30)}), flush=True)

    def do_POST(self):
        if self.path == "/fcast":
            return self.fcast()
        if self.path != "/result" or self.headers.get("Origin") != ORIGIN:
            return self.send(403)
        length = int(self.headers.get("Content-Length", "0"))
        if not 0 < length < 8192:
            return self.send(400)
        print(json.dumps(json.loads(self.rfile.read(length))), flush=True)
        self.send(204)


if __name__ == "__main__":
    second = ThreadingHTTPServer(("127.0.0.1", 18762), Lab)
    threading.Thread(target=second.serve_forever, daemon=True).start()
    ThreadingHTTPServer(("127.0.0.1", 18761), Lab).serve_forever()
