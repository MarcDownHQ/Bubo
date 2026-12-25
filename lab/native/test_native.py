from http.client import HTTPConnection
from http.server import HTTPServer
from threading import Thread
import unittest
from unittest.mock import patch

from direct import Stream
from linux import Fixture, SOURCE, private_stream, send
from witness import check, packets


class TrackTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        if not SOURCE.exists():
            raise RuntimeError("Run sh fixtures.sh and sh native/fixtures.sh from the repository root")
        cls.media = []

        def observe(chunks):
            cls.media.append(b"".join(chunks))
            return cls.media[-1]

        private_stream(False, observe)
        send((2, 3), 0, deliver=observe)

    def test_selected_payloads_and_timestamps(self):
        self.assertIn(b"LAB_PRIVATE_SENTINEL", SOURCE.read_bytes())
        self.assertEqual(len(packets(SOURCE)), 4)
        for data, selection in zip(self.media, [(0, 1), (2, 3)], strict=True):
            with self.subTest(selection=selection):
                self.assertLess(check(SOURCE, data, selection), 1)

    def test_reject_other_pair(self):
        with self.assertRaisesRegex(ValueError, "payload mismatch"):
            check(SOURCE, self.media[1])

    def test_reject_unfiltered_container(self):
        with self.assertRaisesRegex(ValueError, "Private metadata"):
            check(SOURCE, SOURCE.read_bytes())

    def test_detect_relative_shift(self):
        tracks = packets(self.media[0])
        tracks[1][2][:] = [t + .05 for t in tracks[1][2]]
        with patch("witness.packets", side_effect=[packets(SOURCE), tracks]):
            self.assertAlmostEqual(check(SOURCE, self.media[0]), 50, places=2)

    def test_keyframe_suffix(self):
        send((2, 3), 5.866667, verify_only=True)


class AccessTests(unittest.TestCase):
    def request(self, handler, path, headers=None, used=False):
        with HTTPServer(("127.0.0.1", 0), handler) as server:
            server.code = b"fixture"
            server.used = used
            server.timeout = 3
            worker = Thread(target=server.handle_request)
            worker.start()
            connection = HTTPConnection("127.0.0.1", server.server_port, timeout=3)
            try:
                connection.request("GET", path, headers=headers or {})
                response = connection.getresponse()
                response.read()
                return response.status
            finally:
                connection.close()
                worker.join()

    def test_provider_requires_cookie(self):
        self.assertEqual(self.request(Fixture, "/LAB_PRIVATE_SENTINEL"), 403)

    def test_sender_requires_correct_code_and_path(self):
        self.assertEqual(self.request(Stream, "/media"), 403)
        self.assertEqual(self.request(Stream, "/media", {"X-Lab-Code": "wrong"}), 403)
        self.assertEqual(self.request(Stream, "/other", {"X-Lab-Code": "fixture"}), 403)

    def test_no_second_viewer(self):
        self.assertEqual(self.request(Stream, "/media", {"X-Lab-Code": "fixture"}, used=True), 403)
