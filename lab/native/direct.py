import argparse
import socket
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path
import secrets
import ssl
import time

from linux import private_stream

PAIR = Path(".local-lab/pair")


class Stream(BaseHTTPRequestHandler):
    def do_GET(self):
        if self.path != "/media" or self.server.used or not secrets.compare_digest(
            self.headers.get("X-Lab-Code", "").encode(), self.server.code
        ):
            self.send_error(403)
            return
        self.server.used = True
        print("TV session", self.connection.version(), flush=True)
        self.send_response(200)
        self.send_header("Content-Type","video/mp4")
        self.send_header("Cache-Control","no-store")
        self.end_headers()
        if self.server.browser:
            with socket.create_server(("127.0.0.1", 18764)) as listener:
                listener.settimeout(6)
                browser, _ = listener.accept()
                with browser:
                    browser.settimeout(5)
                    while chunk := browser.recv(65536):
                        self.wfile.write(chunk)
        else:
            private_stream(False, self.deliver)
        self.server.success = True

    def deliver(self, chunks):
        captured = bytearray()
        for chunk in chunks:
            self.wfile.write(chunk)
            captured.extend(chunk)
        return captured


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--browser", action="store_true")
    args = parser.parse_args()
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    context.minimum_version = ssl.TLSVersion.TLSv1_3
    context.load_cert_chain(PAIR/"res/raw/host.pem", PAIR/"host.key")
    with HTTPServer(("127.0.0.1",18766), Stream) as server:
        server.browser = args.browser
        server.socket = context.wrap_socket(server.socket,server_side=True)
        server.code = (PAIR/"assets/approval").read_bytes().strip()
        if len(server.code) != 64:
            raise ValueError("Invalid lab approval")
        server.used = server.success = False
        deadline = time.monotonic() + 90
        server.timeout = 1
        print("Waiting for one authorized receiver", flush=True)
        while not server.used and time.monotonic() < deadline:
            server.handle_request()
        if not server.success:
            raise SystemExit("No completed session")
