import argparse
from collections import Counter
import json
from pathlib import Path
import socket

import dpkt


def inspect(file, fixture_port):
    reader = dpkt.pcap.Reader(file)
    if reader.datalink() != dpkt.pcap.DLT_EN10MB:
        raise ValueError("Expected Ethernet capture")
    host = socket.inet_aton("10.0.2.2")
    counts = Counter()
    flows = set()
    for _, frame in reader:
        packet = dpkt.ethernet.Ethernet(frame).data
        if isinstance(packet, dpkt.arp.ARP):
            continue
        if not isinstance(packet, (dpkt.ip.IP, dpkt.ip6.IP6)):
            raise ValueError("Unrecognized network frame")
        segment = packet.data
        if getattr(segment, "dport", None) == fixture_port:
            counts["fixture"] += 1
        if isinstance(segment, dpkt.tcp.TCP):
            if packet.dst == host and segment.dport == 18766:
                flows.add((packet.src, segment.sport))
                counts["to_sender"] += 1
                continue
            if packet.src == host and segment.sport == 18766:
                flows.add((packet.dst, segment.dport))
                counts["from_sender"] += 1
                counts["payload_bytes"] += len(segment.data)
                continue
        counts["unexpected"] += 1
    return {key: counts[key] for key in ("to_sender", "from_sender", "payload_bytes", "fixture", "unexpected")} | {
        "flows": len(flows)
    }


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("pcap", type=Path)
    parser.add_argument("fixture_port", type=int)
    args = parser.parse_args()
    with args.pcap.open("rb") as capture:
        report = inspect(capture, args.fixture_port)
    print(json.dumps(report))
    if (report["fixture"] or report["unexpected"] or report["flows"] != 1
            or not report["to_sender"] or report["payload_bytes"] < 1000000):
        raise SystemExit("Inconclusive TV capture or unexpected traffic")
