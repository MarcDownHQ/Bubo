import json
import re
import socket
import sys
import threading
from http.server import ThreadingHTTPServer
from pathlib import Path
from urllib.parse import urlsplit

sys.path.insert(0, str(Path(__file__).parent.parent))
from lab import Lab

HOST = "127.0.0.1:18767"


class Page(Lab):
    def do_GET(self):
        if urlsplit(self.path).path == "/":
            return self.send(200, Path(__file__).with_name("page.html").read_bytes(), "text/html",
                             Set_Cookie="lab=ok; HttpOnly; SameSite=Strict; Path=/")
        if step := re.fullmatch(r"/(step[01]\.mp4)", self.path):
            return self.send(200, (Path(__file__).parent.parent / "media" / step[1]).read_bytes(), "video/mp4")
        super().do_GET()


class Helper(Lab):
    tv = ("127.0.0.1", 18764)
    lock = threading.Lock()
    cast = None

    def do_GET(self):
        self.send(404)

    def do_POST(self):
        cast = self.headers.get("X-Cast", "")
        if (not re.fullmatch(r"chrome-extension://[a-p]{32}", self.headers.get("Origin", ""))
                or self.headers.get("Host") != HOST or not re.fullmatch(r"[0-9a-f-]{36}", cast)):
            return self.send(403)
        size = int(self.headers.get("Content-Length", "-1"))
        if not 0 < size <= 8 * 1024**2:
            return self.send(400)
        body = self.rfile.read(size)
        with self.lock:
            self.send(self.relay(cast, body))

    def relay(self, cast, body):
        active = type(self).cast
        if self.path == "/end":
            print(body.decode(), flush=True)
            if active and active[0] == cast:
                active[1].close()
                type(self).cast = None
            return 204
        if self.path != "/chunk":
            return 404
        if active and active[0] != cast:
            return 409
        try:
            if not active:
                active = type(self).cast = (cast, socket.create_connection(self.tv, timeout=10))
            active[1].sendall(body)
        except OSError:
            if active:
                active[1].close()
            type(self).cast = None
            return 502
        return 204


if __name__ == "__main__":
    for port, handler in ((18761, Page), (18762, Lab)):
        threading.Thread(target=ThreadingHTTPServer(("127.0.0.1", port), handler).serve_forever, daemon=True).start()
    print(json.dumps({"helper": HOST}), flush=True)
    ThreadingHTTPServer(("127.0.0.1", 18767), Helper).serve_forever()
