import socket
import threading
import unittest
from http.client import HTTPConnection
from http.server import ThreadingHTTPServer

from helper import HOST, Helper

ORIGIN = "chrome-extension://" + "a" * 32
FIRST, SECOND = "1" * 36, "2" * 36


class HelperTests(unittest.TestCase):
    def setUp(self):
        self.tv = socket.create_server(("127.0.0.1", 0))
        self.addCleanup(self.tv.close)
        Helper.cast, Helper.tv = None, self.tv.getsockname()
        server = ThreadingHTTPServer(("127.0.0.1", 0), Helper)
        threading.Thread(target=server.serve_forever, daemon=True).start()
        self.addCleanup(server.server_close)
        self.addCleanup(server.shutdown)
        self.port = server.server_port

    def post(self, path="/chunk", origin=ORIGIN, cast=FIRST, host=HOST, body=b"media"):
        client = HTTPConnection("127.0.0.1", self.port, timeout=5)
        client.request("POST", path, body, {"Origin": origin, "X-Cast": cast, "Host": host})
        status = client.getresponse().status
        client.close()
        return status

    def test_refuses_web_pages(self):
        self.assertEqual(self.post(origin="https://example.com"), 403)
        self.assertEqual(self.post(origin="http://127.0.0.1:18761"), 403)
        self.assertEqual(self.post(host="rebound.example"), 403)
        self.assertIsNone(Helper.cast)

    def test_one_cast_at_a_time(self):
        self.assertEqual(self.post(), 204)
        tv, _ = self.tv.accept()
        with tv:
            self.assertEqual(self.post(cast=SECOND), 409)
            self.assertEqual(self.post("/end", cast=SECOND, body=b"{}"), 204)
            self.assertEqual(self.post(body=b" two"), 204)
            self.assertEqual(self.post("/end", body=b"{}"), 204)
            self.assertEqual(b"".join(iter(lambda: tv.recv(64), b"")), b"media two")
        self.assertEqual(self.post(cast=SECOND), 204)
        self.tv.accept()[0].close()

    def test_unreachable_tv(self):
        self.tv.close()
        self.assertEqual(self.post(), 502)
        self.assertIsNone(Helper.cast)


if __name__ == "__main__":
    unittest.main()
