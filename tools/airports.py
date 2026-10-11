"""Ticket 09: makes the app's bundled airport list from OurAirports, whose data is public domain.

  python airports.py    # rewrites app/src/main/assets/airports.tsv

Keeps the airports that can have Airport traffic: large and medium ones, and small ones with airline flights. One per
line, largest first so that searches list them first: id, ICAO code, IATA code, name, city, country, latitude,
longitude, elevation in feet (empty if OurAirports lacks it). The id is OurAirports' number for the airport, which stays the same when its codes change; the app saves
it. Without an ICAO code, the code GPS databases use stands in, usually ICAO-style too (CYBW); the codes may be empty.
"""
import csv
import io
import os
import urllib.request

URL = "https://davidmegginson.github.io/ourairports-data/airports.csv"
OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "app", "src", "main", "assets", "airports.tsv")
SIZES = ["large_airport", "medium_airport", "small_airport"]


def main():
    with urllib.request.urlopen(URL) as answer:
        rows = list(csv.DictReader(io.TextIOWrapper(answer, encoding="utf-8")))
    kept = [r for r in rows
            if r["type"] in SIZES[:2] or r["type"] == "small_airport" and r["scheduled_service"] == "yes"]
    kept.sort(key=lambda r: SIZES.index(r["type"]))  # stable: within a size, OurAirports' order
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    with open(OUT, "w", encoding="utf-8", newline="\n") as f:
        for r in kept:
            f.write("\t".join([r["id"], r["icao_code"] or r["gps_code"], r["iata_code"], r["name"], r["municipality"],
                               r["iso_country"], r["latitude_deg"], r["longitude_deg"],
                               r["elevation_ft"]]) + "\n")
    print(len(kept), "airports written to", os.path.normpath(OUT))


if __name__ == "__main__":
    main()
