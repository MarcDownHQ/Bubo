import argparse
import json
import socket
import subprocess
from pathlib import Path


def packets(source):
    command = ["ffprobe", "-v", "error", "-protocol_whitelist", "file,pipe",
               "-show_packets", "-show_streams", "-show_data_hash", "sha256", "-show_entries",
               "stream=index,codec_type,codec_name,width,height:packet=stream_index,data_hash,pts_time",
               "-of", "json"]
    if isinstance(source, Path):
        report = subprocess.check_output(command + [str(source)])
    else:
        report = subprocess.check_output(command + ["pipe:0"], input=source)
    doc = json.loads(report)
    tracks = []
    for stream in doc["streams"]:
        items = [p for p in doc["packets"] if p["stream_index"] == stream["index"]]
        tracks.append((stream["codec_name"], [p["data_hash"] for p in items],
                       [float(p["pts_time"]) for p in items]))
    return tracks


def check(source, captured, selection=(0, 1), from_keyframe=False):
    if b"LAB_PRIVATE_SENTINEL" in captured or b"provider.invalid" in captured:
        raise ValueError("Private metadata found")
    original, output = packets(source), packets(captured)
    if [t[0] for t in output] != ["h264", "aac"]:
        raise ValueError("Unexpected track set")
    shifts = []
    for index, (received_codec, sent, times) in zip(selection, output, strict=True):
        codec, hashes, pts = original[index]
        offset = len(hashes) - len(sent)
        if (not sent or codec != received_codec or offset < 0 or
                (offset and not from_keyframe) or hashes[offset:] != sent):
            raise ValueError(f"{codec} payload mismatch, input={len(hashes)} output={len(sent)}")
        changes = [t-p for t,p in zip(times, pts[offset:])]
        shifts.extend(changes)
        print(codec, "identicalPackets", len(sent), "skippedLeading", offset,
              "ptsShiftMs", round(1000*min(changes),2), round(1000*max(changes),2))


    spread = 1000*(max(shifts) - min(shifts))
    print("relativeTimestampChangeMs", round(spread,2))
    return spread


def forward(chunks):
    data = bytearray()
    with socket.create_connection(("127.0.0.1",18764), timeout=15) as tv:
        for chunk in chunks:
            if len(data) + len(chunk) > 24 * 1024**2:
                raise ValueError("Oversized test run")
            tv.sendall(chunk)
            data.extend(chunk)
    return data


def phone():
    with socket.create_server(("127.0.0.1",18765)) as server:
        server.settimeout(90)
        print("Waiting for the phone", flush=True)
        client, _ = server.accept()
        with client:
            client.settimeout(15)
            return forward(iter(lambda:client.recv(65536),b""))


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("fixture",choices=["ElementTest","ElementSimple"])
    args = parser.parse_args()
    check(Path(f"media/{args.fixture}.mp4"), phone())
