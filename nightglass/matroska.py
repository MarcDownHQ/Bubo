import base64
import re
import struct

START = re.compile(b"\x00\x00\x00?\x01")


def element(tag, data):
    if isinstance(data, int):
        data = data.to_bytes(max(1, (data.bit_length() + 7) // 8))
    size = len(data)
    width = max(1, ((size + 1).bit_length() + 6) // 7)
    return bytes.fromhex(tag) + (size | 1 << (7 * width)).to_bytes(width) + data


def track(number, kind, codec, private, params):
    return element(
        "ae",
        element("d7", number)
        + element("73c5", number)
        + element("83", kind)
        + element("86", codec)
        + element("63a2", private)
        + params,
    )


def avc_config(nals):
    sps = next(n for n in nals if n[0] & 31 == 7)
    pps = next(n for n in nals if n[0] & 31 == 8)
    return (
        b"\x01" + sps[1:4] + b"\xff\xe1" + len(sps).to_bytes(2) + sps + b"\x01" + len(pps).to_bytes(2) + pps
    )


def header(spec, nals):
    video = spec["video"]
    audio = spec.get("audio")
    ebml = element("1a45dfa3", element("4282", b"matroska") + element("4287", 4) + element("4285", 2))
    segment = bytes.fromhex("1853806701ffffffffffffff")
    info = element(
        "1549a966", element("2ad7b1", 1000000) + element("4d80", b"Bubo") + element("5741", b"Bubo")
    )
    tracks = track(
        1,
        1,
        b"V_MPEG4/ISO/AVC",
        avc_config(nals),
        element("e0", element("b0", video["width"]) + element("ba", video["height"])),
    )
    if audio:
        if audio["mime"] == "audio/opus":
            codec = b"A_OPUS"
            private = b"OpusHead" + struct.pack("<BBHIhB", 1, audio["channels"], 0, 48000, 0, 0)
        else:
            codec, private = b"A_AAC", base64.b64decode(audio["csd"][0], validate=True)
        tracks += track(
            2,
            2,
            codec,
            private,
            element("e1", element("b5", struct.pack(">d", audio["rate"])) + element("9f", audio["channels"])),
        )
    return ebml + segment + info + element("1654ae6b", tracks)


def sample(spec, kind, key, pts, data):
    init = None
    if kind == 1:
        parts = START.split(data, maxsplit=1025)
        nals = [n for n in parts[1:] if n]
        if not nals or len(parts) > 1025:
            raise ValueError("Invalid Annex B sample")
        if key:
            init = header(spec, nals)
        data = b"".join(len(n).to_bytes(4) + n for n in nals)
    flags = 128 if key or kind == 2 else 0
    block = element("a3", bytes([128 | kind, 0, 0, flags]) + data)
    return init, element("1f43b675", element("e7", pts // 1000) + block)
