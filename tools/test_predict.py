import math
import unittest

from predict import Alert, Pass, actual_passes, alerts, score

AIRPORT = (51.0, 0.0)
KM_LON = 111.195 * math.cos(math.radians(51.0))  # km per degree of longitude at the Airport
HOME = (51.0, 10 / KM_LON)  # 10 km east, on the approach line of a runway pointing west


def at(x_km, y_km=0.0):
    """lat, lon of a point x km east and y km north of the Airport."""
    return AIRPORT[0] + y_km / 111.195, AIRPORT[1] + x_km / KM_LON


def snapshot(id, t, x_km, alt_ft, km_per_poll, track, vrate_fpm):
    lat, lon = at(x_km)
    return {"id": id, "callsign": id, "lat": lat, "lon": lon, "alt_ft": alt_ft, "geo_alt_ft": None,
            "gs_kt": km_per_poll * 120 / 1.852, "track": track, "vrate_fpm": vrate_fpm if alt_ft else 0,
            "on_ground": alt_ft is None, "type": "A320", "t": t}


def landing(id, t0, x0, km_per_poll=2.5):
    """Snapshots of an aircraft flying west down the approach line from x0 km east, one per 30 s poll,
    on a 3 degree glide path, until it is on the ground at the Airport."""
    out, t, x = [], t0, x0
    while x > -1:
        alt = round(x * 172) if x > 0 else None  # 3 degrees is about 172 ft per km
        out.append(snapshot(id, t, x, alt, km_per_poll, 270, -700))
        t, x = t + 30, x - km_per_poll
    return out


def takeoff(id, t0):
    """Snapshots of an aircraft leaving the Airport eastwards towards Home, 2.5 km and 1,000 ft per 30 s poll.
    Over Home (10 km out) at t0+138, at 4,000 ft."""
    return [snapshot(id, t0 + 30 * k, x, round(x * 400) if x else None, 2.5, 90, 2000)
            for k, x in enumerate([0, 1, 3.5, 6, 8.5, 11, 13.5])]


def polls(*snapshot_lists):
    by_t = {}
    for s in (s for snapshots in snapshot_lists for s in snapshots):
        by_t.setdefault(s["t"], []).append(s)
    return [{"polled": t, "aircraft": by_t[t]} for t in sorted(by_t)]


class ActualPassesTest(unittest.TestCase):
    def test_a_landing_passes_home_at_its_closest_moment_between_snapshots(self):
        # 41 km out at t=0, 2.5 km per 30 s: over Home (10 km out) at t=372, between the snapshots at 360 and 390
        [p] = actual_passes(polls(landing("a", 0, 41)), HOME, AIRPORT)
        self.assertEqual((p.id, p.kind), ("a", "Landing"))
        self.assertAlmostEqual(p.t, 372, delta=1)

    def test_low_traffic_that_never_reaches_the_airport_is_not_a_pass(self):
        light = [dict(s, id="g", lat=s["lat"] + 0.03, alt_ft=1500) for s in landing("g", 0, 41) if s["alt_ft"]]
        self.assertEqual(actual_passes(polls(light), HOME, AIRPORT), [])

    def test_a_takeoff_passes_home_after_leaving_the_airport(self):
        [p] = actual_passes(polls(takeoff("t", 0)), HOME, AIRPORT)
        self.assertEqual((p.id, p.kind), ("t", "Takeoff"))
        self.assertAlmostEqual(p.t, 138, delta=1)


class AlertsTest(unittest.TestCase):
    def test_a_landing_lined_up_with_home_is_announced_at_the_lead_time(self):
        # over Home at t=372; at t=60 that is 312 s away, at t=90 it is 282 s away
        [a] = alerts(polls(landing("a", 0, 41)), HOME, AIRPORT, lead_s=300)
        self.assertEqual((a.id, a.kind, a.t), ("a", "Landing", 90))
        self.assertAlmostEqual(a.predicted, 372, delta=1)

    def test_once_landings_are_seen_passing_home_the_next_is_announced_long_before_it_lines_up(self):
        # 55 km out, 2 km per 30 s: over Home 675 s after starting, on the ground after 825 s; one every 15 minutes
        first, _, third = alerts(polls(landing("a", 0, 55, 2), landing("b", 900, 55, 2), landing("c", 1800, 55, 2)),
                                 HOME, AIRPORT, lead_s=600)
        self.assertGreater(first.t, 90)  # not the full Lead time ahead: nothing has been learned yet
        self.assertEqual(third.t, 1890)  # the first poll inside the Lead time: 585 s ahead
        self.assertAlmostEqual(third.predicted, 1800 + 675, delta=15)

    def test_descending_traffic_away_from_the_route_of_recent_landings_is_not_announced(self):
        # like the third Landing above, but 6 km north of the approach line, which keeps it outside the 5 km Range
        elsewhere = [dict(s, lat=s["lat"] + 6 / 111.195) for s in landing("c", 1800, 55, 2)]
        found = alerts(polls(landing("a", 0, 55, 2), landing("b", 900, 55, 2), elsewhere), HOME, AIRPORT, lead_s=900)
        self.assertEqual([a.id for a in found], ["a", "b"])

    def test_a_takeoff_towards_home_is_announced_once_it_climbs(self):
        # in the air and climbing at t=30, still over the Airport; over Home at t=138: short notice whatever the Lead time
        [a] = alerts(polls(takeoff("t", 0)), HOME, AIRPORT, lead_s=900)
        self.assertEqual((a.id, a.kind, a.t), ("t", "Takeoff", 30))
        self.assertAlmostEqual(a.predicted, 138, delta=1)


class ScoreTest(unittest.TestCase):
    def test_counts_missed_passes_and_false_alerts_and_measures_the_announced_pass_time(self):
        passes = [Pass("a", 1000, "Landing"), Pass("b", 2000, "Landing"), Pass("x", 9000, "Landing")]
        found = [Alert("a", "Landing", 700, 1030, 1020),  # announced 30 s after the actual Pass time, 300 s ahead
                 Alert("b", "Landing", 1700, 1900, 1750),  # withdrawn before b passed: false, and b missed
                 Alert("c", "Landing", 2500, 2800, 2600)]  # c never passed: false
        s = score(passes, found, start=0, end=5000)  # x is outside the measured period
        self.assertEqual((s["passes"], s["alerts"], s["missed"], s["false"]), (2, 3, 1, 2))
        self.assertEqual(s["first"], {passes[0]: found[0]})


if __name__ == "__main__":
    unittest.main()
