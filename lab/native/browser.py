import os
import socket
from http.server import ThreadingHTTPServer
from pathlib import Path
from urllib.parse import urlsplit

from lab import Lab, ORIGIN


class TestPage(Lab):
    def do_GET(self):
        if urlsplit(self.path).path == "/":
            return self.send(200, Path("native/browser.html").read_bytes(), "text/html",
                             Set_Cookie="lab=ok; HttpOnly; SameSite=Strict; Path=/",
                             Content_Security_Policy="frame-ancestors 'none'")
        super().do_GET()

    def do_POST(self):
        if self.path == "/result":
            return super().do_POST()
        if (self.path != "/chunk" or self.headers.get("Origin") != ORIGIN
                or self.headers.get("Host") != "127.0.0.1:18761"):
            return self.send(403)
        n = int(self.headers.get("Content-Length", "-1"))
        if not 0 <= n <= 4 * 1024**2:
            return self.send(400)
        data = self.rfile.read(n)
        if not data:
            self.server.receiver.close()
            return self.send(204)
        try:
            if not getattr(self.server,"connected",False):
                self.server.receiver.connect(("127.0.0.1",18764))
                self.server.connected = True
            self.server.receiver.sendall(data)
        except OSError:
            return self.send(502)
        self.send(204)


if __name__ == "__main__":
    if os.getenv("FCAST_PROBE"):
        raise SystemExit("Unset FCAST_PROBE")
    with ThreadingHTTPServer(("127.0.0.1",18761), TestPage) as server:
        server.receiver = socket.socket()
        server.receiver.settimeout(10)
        server.serve_forever()
