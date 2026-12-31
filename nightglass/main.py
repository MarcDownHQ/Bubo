import argparse
import json
import sys

from sender import Bridge, cast


def main():
    parser = argparse.ArgumentParser(prog="bubo-nightglass")
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("receive")
    commands.add_parser("list")
    commands.add_parser("pair").add_argument("address")
    commands.add_parser("cast").add_argument("tv")
    args = parser.parse_args()
    if args.command == "receive":
        from receiver import receive

        receive()
        return
    bridge = Bridge()
    try:
        if args.command == "list":
            print(json.dumps(bridge.list()))
        elif args.command == "pair":
            print(bridge.pair(args.address))
        else:
            cast(bridge, args.tv)
    finally:
        bridge.close()


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        pass
    except Exception:
        sys.exit("Bubo could not complete the request. Check the bridge, receiver and connection.")
