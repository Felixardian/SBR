#!/usr/bin/env python3
"""Build the bundled offline exit-geo asset from DB-IP Lite databases.

Downloads (or reuses) dbip-country-lite / dbip-asn-lite / dbip-city-lite
MMDB files for an edition, then emits app/src/main/assets/geo/exit-geo.bin.gz
in SBRGEO2 format: merged IP ranges -> city (zh name preferred, else en,
plus city coordinates), country (zh name + centroid fallback) and ASN
organization, delta-varint encoded. DB-IP Lite is CC BY 4.0; keep the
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
        request = urllib.request.Request(
            url, headers={"User-Agent": "Mozilla/5.0 (X11; Linux x86_64)"})
        with urllib.request.urlopen(request) as response:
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


def encode_ranges(buf, merged, values, index_delta=False, versions=(4, 6)):
    index = {v: i for i, v in enumerate(values)}
    for version in versions:  # IPv4 networks sit in the low 32 bits of the v6 tree
        selected = [(k, s, e) for k, s, e in merged if (s < 2**32) == (version == 4)]
        buf += varint(len(selected))
        prev = 0
        prev_index = 0
        for key, start, end in selected:
            buf += varint(start - prev)
            buf += varint(end - start)
            idx = index[key]
            if index_delta:
                # Zigzag delta: neighbouring ranges usually share a
                # country, so sorted-city index deltas stay small.
                delta = idx - prev_index
                buf += varint(delta * 2 if delta >= 0 else -delta * 2 - 1)
                prev_index = idx
            else:
                buf += varint(idx)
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

    # City ranges merged by (iso, city name zh preferred else en);
    # DB-IP City Lite names are English/pinyin only in practice.
    # Representative coordinates are the address-weighted mean of the
    # city's record locations, on a 0.01-degree grid (~1 km).
    city_ranges = []
    city_acc = collections.defaultdict(lambda: [0.0, 0.0, 0])
    reader = maxminddb.open_database(fetch("city"))
    last = None
    for net, rec in reader:
        if not rec:
            continue
        iso = rec.get("country", {}).get("iso_code")
        loc = rec.get("location")
        if not iso or not loc:
            continue
        city_names = rec.get("city", {}).get("names", {})
        key = (iso, city_names.get("zh-CN") or city_names.get("en") or "")
        start, end = int(net.network_address), int(net.broadcast_address)
        # IPv6 ranges span huge address counts; cap the weight so one
        # /32 does not drag the representative point.
        weight = min(end - start + 1, 65536)
        acc = city_acc[key]
        acc[0] += loc["latitude"] * weight
        acc[1] += loc["longitude"] * weight
        acc[2] += weight
        if last and last[0] == key and last[2] + 1 == start:
            last[2] = end
        else:
            last = [key, start, end]
            city_ranges.append(last)
    reader.close()

    # Per-country centroid fallback: mean of distinct city points.
    acc = collections.defaultdict(lambda: [0.0, 0.0, 0])
    for (iso, _name), (lat_sum, lon_sum, weight) in city_acc.items():
        entry = acc[iso]
        entry[0] += lat_sum / weight
        entry[1] += lon_sum / weight
        entry[2] += 1
    centroids = {iso: (a[0] / a[2], a[1] / a[2]) for iso, a in acc.items()}

    isos = sorted({k for k, _, _ in country_ranges}
                  | {k[0] for k, _, _ in city_ranges})
    iso_index = {iso: i for i, iso in enumerate(isos)}
    cities = sorted({k for k, _, _ in city_ranges})
    orgs = sorted({k for k, _, _ in asn_ranges})
    buf = bytearray(b"SBRGEO2\n")
    buf += varint(len(isos))
    for iso in isos:
        buf += iso.encode("ascii")[:2].ljust(2, b" ")
        buf += text(names.get(iso, iso))
        lat, lon = centroids.get(iso, (None, None))
        buf += struct.pack(">hh",
                           32767 if lat is None else round(lat * 100),
                           32767 if lon is None else round(lon * 100))
    buf += varint(len(cities))
    for iso, name in cities:
        lat_sum, lon_sum, weight = city_acc[(iso, name)]
        buf += varint(iso_index[iso])
        buf += text(name)
        buf += struct.pack(">hh", round(lat_sum / weight * 100),
                           round(lon_sum / weight * 100))
    buf += varint(len(orgs))
    for org in orgs:
        buf += text(org)
    encode_ranges(buf, country_ranges, isos)
    encode_ranges(buf, asn_ranges, orgs)
    # City IPv4 ranges full precision; IPv6 ranges keyed by the top
    # 64 bits only (allocations are prefix-aligned there in practice,
    # and full 128-bit deltas/spans would dominate the asset size).
    encode_ranges(buf, [r for r in city_ranges if r[1] < 2**32],
                  cities, index_delta=True, versions=(4,))
    hi_ranges = []
    for key, start, end in city_ranges:
        if start < 2**32:
            continue
        hi_start, hi_end = start >> 64, end >> 64
        if hi_ranges and hi_ranges[-1][0] == key and hi_ranges[-1][2] + 1 >= hi_start:
            hi_ranges[-1][2] = max(hi_ranges[-1][2], hi_end)
        elif hi_ranges and hi_ranges[-1][2] >= hi_start:
            # Overlap in hi space: earlier range wins.
            if hi_ranges[-1][2] >= hi_end:
                continue
            hi_ranges.append([key, hi_ranges[-1][2] + 1, hi_end])
        else:
            hi_ranges.append([key, hi_start, hi_end])
    # encode_ranges splits by the 2**32 boundary; hi values are small,
    # so encode this section manually with the same wire shape.
    index = {v: i for i, v in enumerate(cities)}
    buf += varint(len(hi_ranges))
    prev = 0
    prev_index = 0
    for key, start, end in hi_ranges:
        buf += varint(start - prev)
        buf += varint(end - start)
        delta = index[key] - prev_index
        buf += varint(delta * 2 if delta >= 0 else -delta * 2 - 1)
        prev_index = index[key]
        prev = end + 1
    print(f"cityHiRanges={len(hi_ranges)}")

    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    with open(OUT, "wb") as fh:
        fh.write(gzip.compress(bytes(buf), 9, mtime=0))
    print(f"edition {EDITION}: countries={len(isos)} cities={len(cities)} "
          f"orgs={len(orgs)} countryRanges={len(country_ranges)} "
          f"asnRanges={len(asn_ranges)} cityRanges={len(city_ranges)} "
          f"raw={len(buf)} gz={os.path.getsize(OUT)} -> {OUT}")
    print("Remember: bump ExitDatabase.EDITION to", EDITION)


if __name__ == "__main__":
    main()
