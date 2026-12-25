import json
import re
import sys
from pathlib import Path


def summarize(trace):
    ports = [int(p) for p in re.findall(r"sin6?_port=htons\((\d+)\)", trace)]
    return dict(connect_calls=len(re.findall(r"\bconnect\(", trace)),
                ip_destinations_observed=len(ports),
                test_origin_destinations=sum(p in (18761, 18762) for p in ports))


if __name__ == "__main__":
    for name in sys.argv[1:]:
        result = summarize(Path(name).read_text())
        print(json.dumps(result))
        if not result["ip_destinations_observed"] or result["test_origin_destinations"] or result["connect_calls"]:
            sys.exit("Trace inconclusive or unexpected network activity. Inspect locally.")
