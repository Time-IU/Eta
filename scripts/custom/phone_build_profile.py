#!/usr/bin/env python3
"""Choose a bounded Gradle profile from a fresh Android host snapshot."""
import argparse
from pathlib import Path
import re
import time


def profile(snapshot, now):
    try:
        def read(pattern, cast):
            return cast(re.search(pattern, snapshot, re.M)[1])
        age = now - read(r'^epoch (\d+)$', int)
        cores = read(r'^cores (\d+)$', int)
        load = read(r'^load (\d+(?:\.\d+)?) ', float)
        mem = read(r'^MemAvailable:\s*(\d+) kB$', int)
        thermal = read(r'^Thermal Status: (\d+)$', int)
        power = read(r'^\s*mWakefulness=(\w+)$', str)
        if 0 <= age <= 30 and cores >= 6 and load <= cores * .35 and mem >= 5 * 1024**2 \
                and thermal <= 1 and power in {'Asleep', 'Dozing'}:
            return 'idle', 2
    except (TypeError, ValueError):
        pass
    return 'gentle', 1


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('snapshot', type=Path)
    args = parser.parse_args()
    try:
        snapshot = args.snapshot.read_text()
    except (OSError, UnicodeError):
        snapshot = ''
    print(*profile(snapshot, time.time()))
