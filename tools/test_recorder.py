import json
import os
import tempfile
import unittest

from recorder import Obs, landing, parse, replay, visits


class ParseTest(unittest.TestCase):
    def test_turns_a_response_into_snapshots(self):
        body = {"now": 1_000_000_000_500, "ac": [
            {"hex": "abc123", "flight": "EZY12  ", "t": "A320", "lat": 51.2, "lon": -0.1,
             "alt_baro": 2500, "alt_geom": 2700, "gs": 160.5, "track": 257.6,
             "geom_rate": -700, "seen_pos": 2.5},
            {"hex": "def456", "lat": 51.15, "lon": -0.19, "alt_baro": "ground", "seen_pos": 0},
            {"hex": "nopos1", "alt_baro": 30000},
        ]}
        polled, aircraft = parse(body)
        self.assertEqual(polled, 1_000_000_000.5)
        self.assertEqual(aircraft, [
            {"id": "abc123", "callsign": "EZY12", "lat": 51.2, "lon": -0.1, "alt_ft": 2500,
             "geo_alt_ft": 2700, "gs_kt": 160.5, "track": 257.6, "vrate_fpm": -700,
             "on_ground": False, "type": "A320", "t": 999_999_998.0},
            {"id": "def456", "callsign": None, "lat": 51.15, "lon": -0.19, "alt_ft": None,
             "geo_alt_ft": None, "gs_kt": None, "track": None, "vrate_fpm": None,
             "on_ground": True, "type": None, "t": 1_000_000_000.5},
        ])


class ReplayTest(unittest.TestCase):
    def test_merges_files_in_time_order_and_skips_a_torn_last_line(self):
        with tempfile.TemporaryDirectory() as d:
            a, b = os.path.join(d, "a.jsonl"), os.path.join(d, "b.jsonl")
            with open(a, "w") as f:
                f.write(json.dumps({"polled": 10, "aircraft": []}) + "\n")
                f.write(json.dumps({"polled": 30, "aircraft": []}) + "\n")
                f.write('{"polled": 40, "airc')
            with open(b, "w") as f:
                f.write(json.dumps({"polled": 20, "aircraft": []}) + "\n")
            self.assertEqual([p["polled"] for p in replay(b, a)], [10, 20, 30])


class LandingTest(unittest.TestCase):
    def test_counts_a_landing_lost_high_but_not_the_later_takeoff(self):
        # Obs(t, km, alt_ft, on_ground, track, bearing to the Airport); same airframe, two hours apart
        lost_high = [Obs(0, 40, 6000, False, 258, 258), Obs(60, 30, 4500, False, 258, 257),
                     Obs(120, 20, 3500, False, 259, 258)]
        takeoff = [Obs(7200, 1, None, True, 258, 78), Obs(7260, 3, 800, False, 258, 78),
                   Obs(7320, 9, 2500, False, 258, 78)]
        found = [landing(v) for v in visits(lost_high + takeoff)]
        self.assertEqual(found, [{"descent": lost_high, "on_ground": False}, None])


if __name__ == "__main__":
    unittest.main()
