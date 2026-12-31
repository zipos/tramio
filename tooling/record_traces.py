#!/usr/bin/env python3
"""
Writes down where the city's vehicles are, for `timing` and `off` to ride along with afterwards:

  python3 tooling/record_traces.py 20.85,52.20,21.02,52.26 west.jsonl [minutes] [seconds between two looks]
  ./gradlew :tools:run --args="timing west.jsonl"      how early or late the voice is
  ./gradlew :tools:run --args="off west.jsonl"         how long a ride goes on once its rider has got off

The box is west,south,east,north. The positions come from zbiorkom.live, whose terms
(https://api.zbiorkom.live/api6-open/license) ask not to take more than is needed: keep the box
small and the time short, and do not put the recordings into the repository.
"""

import json
import sys
import time
import urllib.request

SOURCE = "https://api.zbiorkom.live/api6-open/warsaw/positions/"


def look(box: str) -> list:
    ask = urllib.request.Request(SOURCE + box, headers={"User-Agent": "transit-app/1.0"})
    with urllib.request.urlopen(ask, timeout=9) as answer:
        return [
            [
                p["vehicle"]["id"],
                p["routeName"],
                p.get("headsign"),
                *reversed(p["location"]),
                p["timestamp"],
                p.get("bearing"),
                p.get("delay", 0),
                [[stop["sequence"], stop["name"]] for stop in p.get("upcomingStops", [])[:2]],
            ]
            for p in json.load(answer)["positions"]
        ]


def main() -> None:
    if len(sys.argv) < 3:
        sys.exit(__doc__)
    box, target = sys.argv[1:3]
    minutes, every = (float(a) for a in (sys.argv[3:5] + ["30", "6"][len(sys.argv[3:5]) :]))
    end = time.time() + minutes * 60
    good = failed = 0
    with open(target, "a", encoding="utf-8") as file:
        while time.time() < end and failed < 25:
            began = time.time()
            try:
                file.write(json.dumps([int(began * 1000), look(box)], ensure_ascii=False) + "\n")
                file.flush()
                good += 1
            except (OSError, ValueError, KeyError) as error:
                failed += 1
                print(time.strftime("%H:%M:%S"), repr(error)[:150], flush=True)
                time.sleep(10)
            time.sleep(max(0.0, every - (time.time() - began)))
    print(good, "looks,", failed, "failed")


if __name__ == "__main__":
    main()
