"""Ticket 02: replays a recording through a first version of the Pass prediction and measures it.

  python predict.py AIRPORT_LAT AIRPORT_LON HOME_LAT HOME_LON RECORDING...
  python predict.py 51.1481 -0.1903 51.1668 -0.0501 "../recordings/EGKK-*.jsonl"   # Gatwick, Home 10 km east
"""
import argparse
import glob
import math
from collections import deque, namedtuple
from statistics import median

from recorder import distance_km, replay, utc

# Tuning values, all in one place. Altitudes are pressure altitude, as recorded.
RANGE_KM = 5.0          # Range: the most the app allows
CEILING_FT = 4921       # Ceiling: the app's starting value, 1,500 m
AIRPORT_KM = 3.0        # at the Airport: on the ground or below AIRPORT_FT, within AIRPORT_KM of it
AIRPORT_FT = 1000
MAX_GAP_S = 120         # positions further apart than this are not joined into a track
TRUTH_WINDOW_S = 1800   # an actual Pass is Airport traffic if the aircraft is at the Airport this soon after it (a Landing,
                        # long enough for a go-around) or before it (a Takeoff)
TRAFFIC_MAX_FT = 20000  # highest a Landing is recognised: 15 minutes out is 14,000 to 19,500 ft at Gatwick
TRAFFIC_MAX_KM = 110    # furthest a Landing is recognised: 15 minutes out is 75 to 105 km; the recording's circle is 111 km
DESCENT_FPM = -300      # a Landing descends at least this fast while heading closer to the Airport
CLIMB_FPM = 300         # climbing this fast ends a Landing, and makes a Takeoff of an aircraft in the air over the Airport
TAKEOFF_S = 300         # a Takeoff is not descending, and was at the Airport at most this long ago
STRAIGHT_LINE_S = 300   # how far ahead the current track is extended in a straight line
LINED_UP_KM = 2         # a Landing's straight line counts only if it passes this close to the Airport
FLOW_LANDINGS = 3       # the Flow takes Landings over Home when FLOW_OVER_HOME of the last FLOW_LANDINGS passed it
FLOW_OVER_HOME = 2
ROUTES = 10             # how many recent Landings that passed Home are kept as routes
MATCH_KM = 4            # a route matches if it flew this close to the aircraft's position,
MATCH_FT = 1000         # height (ponytail: pressure altitude; fine within a day, a saved route needs correcting for QNH)
MATCH_DEG = 45          # and heading
MATCHES = 2             # routes needed before the median of their times to Home is trusted
HOLD_S = 120            # an Alert outlives its prediction by this much, unless the Pass time it gave has gone by
WARMUP_S = 3600         # not measured at the start of a recording, while routes are learned
ENDED_GRACE_S = 120     # an Alert is for a Pass that happens before it ends or this soon after

Pass = namedtuple("Pass", "id t kind")
Alert = namedtuple("Alert", "id kind t predicted ended")  # t: when announced; predicted: the Pass time announced
KM_PER_DEG = 111.195  # along a meridian, from the Earth diameter recorder.distance_km uses


def xy(o, origin):
    """km east and north of origin. Flat: off by well under 1% within 100 km."""
    return ((o["lon"] - origin[1]) * KM_PER_DEG * math.cos(math.radians(origin[0])),
            (o["lat"] - origin[0]) * KM_PER_DEG)


def heading(o):
    """Unit vector (east, north) of the snapshot's track."""
    return math.sin(math.radians(o["track"])), math.cos(math.radians(o["track"]))


def km_per_s(o):
    return o["gs_kt"] * 1.852 / 3600


def at_airport(o, airport):
    return distance_km(o["lat"], o["lon"], *airport) <= AIRPORT_KM and (
        o["on_ground"] or (o["alt_ft"] is not None and o["alt_ft"] < AIRPORT_FT))


def closest(a, b, home):
    """(km, t, alt_ft) at the point of the straight line from snapshot a to b that is closest to home."""
    (x1, y1), (x2, y2) = xy(a, home), xy(b, home)
    dx, dy = x2 - x1, y2 - y1
    u = min(1, max(0, -(x1 * dx + y1 * dy) / (dx * dx + dy * dy or 1)))
    return math.hypot(x1 + u * dx, y1 + u * dy), a["t"] + u * (b["t"] - a["t"]), a["alt_ft"] + u * (b["alt_ft"] - a["alt_ft"])


def passing(a, b, home):
    """(km, t) where the hop from snapshot a to b is closest to home, if it is within Range and below the Ceiling."""
    if a["alt_ft"] is None or b["alt_ft"] is None or b["t"] - a["t"] > MAX_GAP_S:
        return None
    km, t, alt = closest(a, b, home)
    return (km, t) if km <= RANGE_KM and alt <= CEILING_FT else None


def tracks(polls):
    """Each aircraft's snapshots in time order, a stale position repeated by later polls counted once."""
    seen = {}
    for p in polls:
        for a in p["aircraft"]:
            seen.setdefault(a["id"], {})[a["t"]] = a
    return {i: [obs[t] for t in sorted(obs)] for i, obs in seen.items()}


def actual_passes(polls, home, airport):
    """The Passes that really happened, using hindsight: the truth the prediction is measured against."""
    out = []
    for i, track in tracks(polls).items():
        landed = [o["t"] for o in track if at_airport(o, airport)]
        best = None  # closest (km, t) of the current run of hops that pass Home
        for a, b in zip(track, track[1:] + [None]):
            hit = b and passing(a, b, home)
            if hit:
                best = min(best or hit, hit)
                continue
            if best:
                t = best[1]
                if any(t < s <= t + TRUTH_WINDOW_S for s in landed):
                    out.append(Pass(i, t, "Landing"))
                elif any(t - TRUTH_WINDOW_S <= s < t for s in landed):
                    out.append(Pass(i, t, "Takeoff"))
            best = None
    return sorted(out, key=lambda p: p.t)


class Engine:
    """The prediction part of the Alert engine, first version: polls in, in time order; predicted Passes out.

    by_distance swaps the proposed long-range prediction (recent Landings' routes) for the one PLAN.md section 5
    describes (distance and speed), to compare them.
    """

    def __init__(self, home, airport, by_distance=False):
        self.home, self.airport, self.by_distance = home, airport, by_distance
        self.last, self.kind, self.was_at_airport = {}, {}, {}  # per aircraft: latest snapshot, Landing or Takeoff, when
        self.flown, self.passed = {}, {}  # per Landing: (x, y, alt_ft, track, t) so far, (km, t) when closest to Home
        self.predicted = {}  # per Landing: its last predicted Pass time
        self.flow = deque(maxlen=FLOW_LANDINGS)  # whether each recent Landing passed Home
        self.routes = deque(maxlen=ROUTES)  # per recent Landing that passed Home: (x, y, alt_ft, track, seconds until it did)

    def update(self, poll):
        """{aircraft id: (kind, predicted Pass time)} for the aircraft in this poll that are predicted to pass Home."""
        out = {}
        for o in poll["aircraft"]:
            i = o["id"]
            if i not in self.last or o["t"] > self.last[i]["t"]:  # a stale repeat changes nothing
                self.classify(o, self.last.get(i))
                self.last[i] = o
            o, kind = self.last[i], self.kind.get(i)
            t = kind and self.straight_line(o, kind)
            if not t and kind == "Landing" and i not in self.passed and sum(self.flow) >= FLOW_OVER_HOME:
                t = self.distance_and_speed(o) if self.by_distance else self.recent_landings(o)
                t = t or (self.predicted.get(i, 0) > o["t"] and self.predicted[i])  # a Landing off the usual routes keeps its time
            if t:
                out[i] = (kind, t)
                if kind == "Landing":
                    self.predicted[i] = t
        return out

    def classify(self, o, prev):
        i, vr = o["id"], o["vrate_fpm"] or 0
        hit = prev and self.kind.get(i) == "Landing" and passing(prev, o, self.home)
        if hit:
            self.passed[i] = min(self.passed.get(i, hit), hit)
        here = at_airport(o, self.airport)
        if here:
            self.was_at_airport[i] = o["t"]
            if self.kind.get(i) == "Landing":
                self.learn(i)
            self.forget(i)
        if o["on_ground"] or o["alt_ft"] is None:
            self.forget(i)
            return
        (x, y) = xy(o, self.airport)
        closing = o["track"] is not None and heading(o)[0] * x + heading(o)[1] * y < 0
        # a Takeoff still over the Airport must be climbing; once it has left, only not descending
        if o["t"] - self.was_at_airport.get(i, -math.inf) <= TAKEOFF_S and vr > (CLIMB_FPM if here else DESCENT_FPM):
            self.kind[i] = "Takeoff"
        elif not here and math.hypot(x, y) <= TRAFFIC_MAX_KM and (
                self.kind.get(i) == "Landing" and vr < CLIMB_FPM or
                o["alt_ft"] <= TRAFFIC_MAX_FT and vr <= DESCENT_FPM and closing):
            self.kind[i] = "Landing"
            if o["track"] is not None:
                self.flown.setdefault(i, []).append((x, y, o["alt_ft"], o["track"], o["t"]))
        else:
            self.forget(i)

    def learn(self, i):
        """A Landing reached the Airport: note whether it passed Home and, if it did, keep its route."""
        self.flow.append(i in self.passed)
        if i in self.passed:
            tp = self.passed[i][1]
            self.routes.append([(*point, tp - t) for *point, t in self.flown[i] if t < tp])

    def forget(self, i):
        for d in (self.kind, self.flown, self.passed, self.predicted):
            d.pop(i, None)

    def distance_and_speed(self, o):
        """PLAN.md section 5: straight to Home at the current speed."""
        return o["gs_kt"] and o["t"] + distance_km(o["lat"], o["lon"], *self.home) / km_per_s(o)

    def recent_landings(self, o):
        """The median time recent Landings took to reach Home from about here, at about this height and heading."""
        if o["track"] is None:
            return None
        x, y = xy(o, self.airport)
        times = []
        for route in self.routes:
            km, s = min(((math.hypot(rx - x, ry - y), s) for rx, ry, alt, track, s in route
                         if abs(alt - o["alt_ft"]) <= MATCH_FT and abs((track - o["track"] + 180) % 360 - 180) <= MATCH_DEG),
                        default=(math.inf, None))
            if km <= MATCH_KM:
                times.append(s)
        return o["t"] + median(times) if len(times) >= MATCHES else None

    def straight_line(self, o, kind):
        """When the current track, extended straight, passes Home within Range and below the Ceiling, if soon.

        A Landing's track must lead to the Airport, reaching Home first.
        """
        if not o["gs_kt"] or o["track"] is None:
            return None
        ex, ey = heading(o)
        hx, hy = (-v for v in xy(o, self.home))  # from the aircraft to Home
        ax, ay = (-v for v in xy(o, self.airport))
        along, across = hx * ex + hy * ey, abs(hx * ey - hy * ex)
        secs = along / km_per_s(o)
        alt = o["alt_ft"] + (o["vrate_fpm"] or 0) * secs / 60
        if 0 < secs <= STRAIGHT_LINE_S and across <= RANGE_KM and alt <= CEILING_FT and (
                kind == "Takeoff" or along < ax * ex + ay * ey and abs(ax * ey - ay * ex) <= LINED_UP_KM):
            return o["t"] + secs
        return None


def alerts(polls, home, airport, lead_s, by_distance=False):
    """The Alerts a resident with this Lead time would get: one per predicted Pass, announced once it is lead_s
    or less away, ended when the prediction goes (the aircraft passed or turned away), held through short gaps."""
    engine, live, last, out = Engine(home, airport, by_distance), {}, {}, []  # last: id -> (poll, Pass time) last predicted
    for p in polls:
        now = p["polled"]
        for i, (kind, t) in engine.update(p).items():
            last[i] = (now, t)
            if i not in live and t - now <= lead_s:
                live[i] = Alert(i, kind, now, t, None)
        for i in [i for i in live if now - last[i][0] >= HOLD_S or now > last[i][1] and last[i][0] < now]:
            out.append(live.pop(i)._replace(ended=now))
    return sorted(out + list(live.values()), key=lambda a: a.t)


def score(passes, found, start, end):
    """Compares Alerts with actual Passes between start and end.

    An Alert is for a Pass of the same aircraft from just before it was announced until shortly after it ended,
    so an Alert withdrawn before its aircraft passed is a false Alert and leaves that Pass missed. An Alert counts
    in the period of its Pass, or of the Pass time it announced if it was false.
    """
    inside = lambda t: start <= t <= end
    first, counted, false = {}, 0, 0  # first: Pass -> the first Alert for it
    for a in sorted(found, key=lambda a: a.t):
        p = next((p for p in passes if p.id == a.id and a.t - 60 <= p.t <= (a.ended or math.inf) + ENDED_GRACE_S), None)
        if p and inside(p.t):
            first.setdefault(p, a)
        counted += inside(p.t if p else a.predicted)
        false += not p and inside(a.predicted)
    measured = sum(inside(p.t) for p in passes)
    return {"passes": measured, "alerts": counted, "missed": measured - len(first), "false": false, "first": first}


LEADS = ((5, 60), (10, 180), (15, 180))  # Lead time (min), with the proposed target for timing error (s)


def report(polls, home, airport, by_distance, each):
    passes = actual_passes(polls, home, airport)
    start, end = polls[0]["polled"] + WARMUP_S, polls[-1]["polled"] - TRUTH_WINDOW_S
    if start >= end:
        print(f"Too short to measure: the first {WARMUP_S // 60} and last {TRUTH_WINDOW_S // 60} minutes are left out")
        return
    print(f"Measured {utc(start)} to {utc(end)} UTC")
    firsts = {}  # Lead time -> {Pass: its first Alert}
    for lead, target in LEADS:
        found = alerts(polls, home, airport, lead * 60, by_distance)
        for kind in ("Landing", "Takeoff"):
            s = score([p for p in passes if p.kind == kind], [a for a in found if a.kind == kind], start, end)
            firsts.setdefault(lead, {}).update(s["first"])
            if not (s["passes"] or s["alerts"]):
                continue
            print(f"Lead time {lead} min, {kind}s: {s['passes']} Passes, missed {s['missed']} ({pct(s['missed'], s['passes'])});"
                  f" {s['alerts']} Alerts, false {s['false']} ({pct(s['false'], s['alerts'])})")
            if s["first"]:
                e = sorted(a.predicted - p.t for p, a in s["first"].items())
                ahead = sorted(p.t - a.t for p, a in s["first"].items())
                print(f"  announced Pass time minus actual (s): median {median(e):+.0f}, 10% to 90% {e[len(e) // 10]:+.0f}"
                      f" to {e[-1 - len(e) // 10]:+.0f}, worst {max(e, key=abs):+.0f};"
                      f" within {target} s: {pct(sum(abs(x) <= target for x in e), len(e))}")
                print(f"  first Alert ahead of the Pass (s): median {median(ahead):.0f}, least {ahead[0]:.0f}")
    if each:
        print("Each Pass: UTC, aircraft, kind; per Lead time, first Alert ahead of the Pass / announced minus actual (s)")
        for p in (p for p in passes if start <= p.t <= end):
            cells = [f"{p.t - a.t:4.0f} / {a.predicted - p.t:+4.0f}" if (a := firsts[lead].get(p)) else "    missed"
                     for lead, _ in LEADS]
            print(f"  {utc(p.t)}  {p.id}  {p.kind:8}" + "".join(f"  {c:>12}" for c in cells))


def pct(n, of):
    return f"{100 * n / of:.0f}%" if of else "-"


if __name__ == "__main__":
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    for name in ("airport_lat", "airport_lon", "home_lat", "home_lon"):
        ap.add_argument(name, type=float)
    ap.add_argument("files", nargs="+", help="recording files; wildcards allowed")
    ap.add_argument("--distance", action="store_true", help="predict Landings beyond the straight line by distance"
                    " and speed, as PLAN.md section 5 describes, instead of by recent Landings' routes")
    ap.add_argument("--each", action="store_true", help="also list each measured Pass")
    args = ap.parse_args()
    # ponytail: holds the whole recording in memory, about 0.7 GB a day; stream it if recordings get longer
    polls = list(replay(*(path for f in args.files for path in sorted(glob.glob(f)))))
    report(polls, (args.home_lat, args.home_lon), (args.airport_lat, args.airport_lon), args.distance, args.each)
