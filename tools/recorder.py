"""Desk-side recorder for the Free Data source (adsb.lol) around an Airport, with replay and a coverage report.

A recording is JSON Lines, one line per poll: {"polled": epoch_s, "aircraft": [snapshot, ...]}.
A snapshot follows the spec's aircraft snapshot contract in source units (feet, knots, feet per
minute, degrees true). Its "t" is the epoch second the position was observed.

  python recorder.py record 51.1481 -0.1903 EGKK        # until Ctrl+C or the window is closed
  python recorder.py coverage 51.1481 -0.1903 ../recordings/EGKK-*.jsonl
"""
import argparse
import glob
import heapq
import json
import math
import os
import time
import urllib.request
from collections import Counter, namedtuple
from datetime import datetime, timezone
from statistics import median

URL = "https://api.adsb.lol/v2/point/{lat}/{lon}/{radius}"
RECORDINGS = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "recordings")
MAX_BACKOFF_S = 600

# One position of one aircraft, as the coverage report sees it. alt_ft is pressure altitude.
Obs = namedtuple("Obs", "t km alt_ft on_ground track bearing")


def parse(body):
    """One adsb.lol response as (poll time, snapshots). Aircraft without a position are dropped."""
    now = body["now"] / 1000
    aircraft = []
    for a in body["ac"]:
        if "lat" not in a or "lon" not in a:
            continue
        alt = a.get("alt_baro")
        aircraft.append({
            "id": a["hex"],
            "callsign": (a.get("flight") or "").strip() or None,
            "lat": a["lat"],
            "lon": a["lon"],
            "alt_ft": alt if isinstance(alt, (int, float)) else None,
            "geo_alt_ft": a.get("alt_geom"),
            "gs_kt": a.get("gs"),
            "track": a.get("track"),
            "vrate_fpm": a.get("baro_rate", a.get("geom_rate")),
            "on_ground": alt == "ground",
            "type": a.get("t"),
            "t": round(now - a.get("seen_pos", 0), 1),
        })
    return now, aircraft


def record(lat, lon, name, radius_nm, interval_s):
    os.makedirs(RECORDINGS, exist_ok=True)
    path = os.path.join(RECORDINGS, f"{name}-{datetime.now(timezone.utc):%Y%m%dT%H%MZ}.jsonl")
    if os.name == "nt":  # keep Windows from sleeping; released when this process exits
        import ctypes
        ctypes.windll.kernel32.SetThreadExecutionState(0x80000001)  # ES_CONTINUOUS | ES_SYSTEM_REQUIRED
    req = urllib.request.Request(URL.format(lat=lat, lon=lon, radius=radius_nm),
                                 headers={"User-Agent": "flight-notifier-recorder (personal test)"})
    print(f"recording to {os.path.normpath(path)}; close this window to stop", flush=True)
    wait, last = interval_s, 0
    with open(path, "a") as out:
        while True:
            try:
                with urllib.request.urlopen(req, timeout=30) as r:
                    polled, aircraft = parse(json.load(r))
                if polled > last:  # keeps each file in time order, which replay relies on
                    out.write(json.dumps({"polled": polled, "aircraft": aircraft}) + "\n")
                    out.flush()
                    last = polled
                wait = interval_s
            except Exception as e:  # unattended for a day: any failure backs off and retries
                wait = min(wait * 2, MAX_BACKOFF_S)
                print(f"{datetime.now():%H:%M:%S} {e!r}; retrying in {wait} s", flush=True)
            time.sleep(wait)


def replay(*paths):
    """Recorded polls from all files, merged in time order. A torn last line is skipped.

    Polls come back as received, so a stale position repeats in later polls, as it does live.
    """
    def read(path):
        with open(path) as f:
            for line in f:
                try:
                    yield json.loads(line)
                except ValueError:
                    pass
    return heapq.merge(*(read(p) for p in paths), key=lambda p: p["polled"])


def distance_km(lat1, lon1, lat2, lon2):
    p1, p2 = math.radians(lat1), math.radians(lat2)
    h = math.sin((p2 - p1) / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(math.radians(lon2 - lon1) / 2) ** 2
    return 12742 * math.asin(math.sqrt(h))  # 12742 km is Earth's diameter


def bearing(lat1, lon1, lat2, lon2):
    p1, p2, dl = math.radians(lat1), math.radians(lat2), math.radians(lon2 - lon1)
    y = math.sin(dl) * math.cos(p2)
    x = math.cos(p1) * math.sin(p2) - math.sin(p1) * math.cos(p2) * math.cos(dl)
    return math.degrees(math.atan2(y, x)) % 360


def visits(obs, silence_s=1200):
    """Splits one aircraft's observations into separate visits at long silences."""
    start = 0
    for i in range(1, len(obs)):
        if obs[i].t - obs[i - 1].t > silence_s:
            yield obs[start:i]
            start = i
    yield obs[start:]


def landing(visit):
    """The descent part of a visit if it looks like a Landing, else None.

    A Landing ends lined up with the Airport within 25 km, lower and closer than where it was first
    seen, so a Landing that coverage loses high up still counts and shows in the figures.
    ponytail: rough test, good enough for a coverage report; ticket 02 owns real classification.
    """
    end = next((i for i, o in enumerate(visit) if o.on_ground and o.km < 5), len(visit))
    descent = [o for o in visit[:end] if not o.on_ground and o.alt_ft is not None]
    if not descent:
        return None
    first, last = descent[0], descent[-1]
    lined_up = last.track is not None and abs((last.track - last.bearing + 180) % 360 - 180) < 20
    if lined_up and last.km < 25 and first.alt_ft > last.alt_ft + 1000 and first.km > last.km:
        return {"descent": descent, "on_ground": end < len(visit)}
    return None


def utc(t):
    return datetime.fromtimestamp(t, timezone.utc).strftime("%Y-%m-%d %H:%M")


def coverage(lat, lon, paths):
    """Prints how low and how far out Landings are seen, gaps in their tracks, and the Flow per hour."""
    polls, seen = [], {}
    for p in replay(*paths):
        polls.append(p["polled"])
        for a in p["aircraft"]:  # keyed on observation time, so a stale position repeated by later polls counts once
            seen.setdefault(a["id"], {})[a["t"]] = Obs(
                a["t"], distance_km(lat, lon, a["lat"], a["lon"]), a["alt_ft"], a["on_ground"], a["track"],
                bearing(a["lat"], a["lon"], lat, lon))
    if not polls:
        print("no polls recorded")
        return
    landings = [l for obs in seen.values() for v in visits(sorted(obs.values())) if (l := landing(v))]

    gaps = [(a, b - a) for a, b in zip(polls, polls[1:]) if b - a > 120]
    print(f"{len(polls)} polls over {(polls[-1] - polls[0]) / 3600:.1f} h, {utc(polls[0])} to {utc(polls[-1])} UTC")
    print("recorder gaps over 2 min:", ", ".join(f"{utc(a)} ({d / 60:.0f} min)" for a, d in gaps) or "none")
    print(f"landings found: {len(landings)}")
    if not landings:
        return
    lasts = [l["descent"][-1] for l in landings]
    firsts = [l["descent"][0] for l in landings if l["descent"][0].t > polls[0] + 900]  # not cut off by the start
    gap = [max((b.t - a.t for a, b in zip(l["descent"], l["descent"][1:]) if b.km < 30), default=0)
           for l in landings]
    print(f"last seen before landing: pressure altitude (ft) median {median(o.alt_ft for o in lasts):.0f},"
          f" highest {max(o.alt_ft for o in lasts):.0f}; distance (km) median {median(o.km for o in lasts):.1f},"
          f" furthest {max(o.km for o in lasts):.1f}; seen on the ground: {sum(l['on_ground'] for l in landings)}")
    if firsts:
        print(f"distance when first seen (km): median {median(o.km for o in firsts):.0f},"
              f" nearest {min(o.km for o in firsts):.0f} (the query radius caps this)")
    print(f"longest gap within 30 km (s): median {median(gap):.0f}, worst {max(gap):.0f};"
          f" landings with a gap over 60 s: {sum(g > 60 for g in gap)}")
    print("Flow by hour (UTC), Landings counted by final track rounded to 10 degrees:")
    for (hour, track), n in sorted(Counter((utc(o.t)[:13], round(o.track, -1) % 360) for o in lasts).items()):
        print(f"  {hour}:00  {track:03.0f}  x{n}")


if __name__ == "__main__":
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)
    r = sub.add_parser("record", help="poll adsb.lol around an Airport and append to recordings/")
    r.add_argument("lat", type=float)
    r.add_argument("lon", type=float)
    r.add_argument("name", help="file name prefix, e.g. the Airport code")
    r.add_argument("--radius-nm", type=int, default=60)
    r.add_argument("--interval-s", type=int, default=30, help="30 to 60, to stay polite")
    c = sub.add_parser("coverage", help="report Free data coverage of Landings in recordings")
    c.add_argument("lat", type=float)
    c.add_argument("lon", type=float)
    c.add_argument("files", nargs="+", help="recording files; wildcards allowed")
    args = ap.parse_args()
    if args.cmd == "record":
        if not 30 <= args.interval_s <= 60:
            ap.error("--interval-s must be 30 to 60")
        record(args.lat, args.lon, args.name, args.radius_nm, args.interval_s)
    else:
        coverage(args.lat, args.lon, [path for f in args.files for path in sorted(glob.glob(f))])
