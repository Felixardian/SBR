#!/usr/bin/env python3
"""Build the bundled offline exit-geo asset from DB-IP Lite databases.

Downloads (or reuses) dbip-country-lite / dbip-asn-lite / dbip-city-lite
MMDB files for an edition, then emits app/src/main/assets/geo/exit-geo.bin.gz:
merged IP ranges -> country (zh name + centroid from city locations) and
ASN organization, delta-varint encoded. DB-IP Lite is CC BY 4.0; keep the
attribution in the app (card editor) when updating.

Usage: build_exit_geo.py [YYYY-MM]   (default: current UTC month)
Requires: pip install maxminddb
"""
import collections
import gzip
import os
import struct
import sys
import urllib.request
from datetime import datetime, timezone

import maxminddb

EDITION = sys.argv[1] if len(sys.argv) > 1 else datetime.now(timezone.utc).strftime("%Y-%m")
CACHE = os.path.join(os.path.dirname(__file__), ".cache")
OUT = os.path.join(os.path.dirname(__file__), "..", "..",
                   "app", "src", "main", "assets", "geo", "exit-geo.bin.gz")


def fetch(kind):
    os.makedirs(CACHE, exist_ok=True)
    path = os.path.join(CACHE, f"dbip-{kind}-lite-{EDITION}.mmdb")
    if not os.path.exists(path):
        url = f"https://download.db-ip.com/free/dbip-{kind}-lite-{EDITION}.mmdb.gz"
        print("download", url)
        with urllib.request.urlopen(url) as response:
            data = gzip.decompress(response.read())
        with open(path, "wb") as fh:
            fh.write(data)
    return path


def ranges(path, keyfn):
    reader = maxminddb.open_database(path)
    out, last = [], None
    for net, rec in reader:
        if not rec:
            continue
        key = keyfn(rec)
        if key is None:
            continue
        start, end = int(net.network_address), int(net.broadcast_address)
        if last and last[0] == key and last[2] + 1 == start:
            last[2] = end
        else:
            last = [key, start, end]
            out.append(last)
    reader.close()
    return out


def varint(n):
    out = bytearray()
    while True:
        byte = n & 0x7F
        n >>= 7
        if n:
            out.append(byte | 0x80)
        else:
            out.append(byte)
            return bytes(out)


def text(value):
    encoded = value.encode("utf-8")
    return varint(len(encoded)) + encoded


def encode_ranges(buf, merged, values):
    index = {v: i for i, v in enumerate(values)}
    for version in (4, 6):  # IPv4 networks sit in the low 32 bits of the v6 tree
        selected = [(k, s, e) for k, s, e in merged if (s < 2**32) == (version == 4)]
        buf += varint(len(selected))
        prev = 0
        for key, start, end in selected:
            buf += varint(start - prev)
            buf += varint(end - start)
            buf += varint(index[key])
            prev = end + 1


def main():
    names = {}

    def country_key(rec):
        country = rec.get("country", {})
        iso = country.get("iso_code")
        if iso and iso not in names:
            names[iso] = (country.get("names", {}).get("zh-CN")
                          or country.get("names", {}).get("en") or iso)
        return iso

    country_ranges = ranges(fetch("country"), country_key)
    asn_ranges = ranges(fetch("asn"),
                        lambda rec: rec.get("autonomous_system_organization"))

    # Per-country centroid: mean of distinct city locations (0.1 degree grid).
    seen, acc = set(), collections.defaultdict(lambda: [0.0, 0.0, 0])
    reader = maxminddb.open_database(fetch("city"))
    for _net, rec in reader:
        if not rec:
            continue
        iso = rec.get("country", {}).get("iso_code")
        loc = rec.get("location")
        if not iso or not loc:
            continue
        key = (iso, round(loc["latitude"], 1), round(loc["longitude"], 1))
        if key in seen:
            continue
        seen.add(key)
        entry = acc[iso]
        entry[0] += key[1]
        entry[1] += key[2]
        entry[2] += 1
    reader.close()
    centroids = {iso: (a[0] / a[2], a[1] / a[2]) for iso, a in acc.items()}

    isos = sorted({k for k, _, _ in country_ranges})
    orgs = sorted({k for k, _, _ in asn_ranges})
    buf = bytearray(b"SBRGEO1\n")
    buf += varint(len(isos))
    for iso in isos:
        buf += iso.encode("ascii")[:2].ljust(2, b" ")
        buf += text(names.get(iso, iso))
        lat, lon = centroids.get(iso, (None, None))
        buf += struct.pack(">hh",
                           32767 if lat is None else round(lat * 100),
                           32767 if lon is None else round(lon * 100))
    buf += varint(len(orgs))
    for org in orgs:
        buf += text(org)
    encode_ranges(buf, country_ranges, isos)
    encode_ranges(buf, asn_ranges, orgs)

    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    with open(OUT, "wb") as fh:
        fh.write(gzip.compress(bytes(buf), 9, mtime=0))
    print(f"edition {EDITION}: countries={len(isos)} orgs={len(orgs)} "
          f"countryRanges={len(country_ranges)} asnRanges={len(asn_ranges)} "
          f"raw={len(buf)} gz={os.path.getsize(OUT)} -> {OUT}")
    print("Remember: bump ExitDatabase.EDITION to", EDITION)


if __name__ == "__main__":
    main()
