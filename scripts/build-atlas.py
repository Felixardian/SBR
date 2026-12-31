#!/usr/bin/env python3
"""Build SBR1 from unmodified Natural Earth 1:10m zip files.
Usage: python3 scripts/build-atlas.py DIR (pyshp 3.1.10, shapely 2.0.7).
No network access. Input: https://naturalearth.s3.amazonaws.com/
10m_physical/ne_10m_{land,lakes}.zip and 10m_cultural/ne_10m_urban_areas.zip
"""
from hashlib import sha256
from pathlib import Path
from struct import pack
import sys
import zlib

import shapefile
from shapely.geometry import shape
from shapely.ops import clip_by_rect
from shapely import STRtree, box

SOURCES = [
    ('land', 'e547d749445eaa0964aba76738090ec88f5e63c4585122170f98c67a7ea922dc', .002, .00002),
    ('lakes', '0803a06f9c3cb4671d89b68c48b142aad9366ba40f665245e12a913fbc61722a', .002, .00025),
    ('urban_areas', '2c593114e954ce1adb297ddee5465f05d9e81fa0a26deb13f8500d58a00d7051', .004, .0009),
]


def polygons(g):
    if not g.is_empty:
        if g.geom_type == 'Polygon':
            yield g
        elif hasattr(g, 'geoms'):
            for part in g.geoms:
                yield from polygons(part)


def load(name, digest, tolerance, minimum):
    source = Path(sys.argv[1]) / f'ne_10m_{name}.zip'
    assert sha256(source.read_bytes()).hexdigest() == digest
    with shapefile.Reader(str(source)) as src:
        return [piece for feature in src.iterShapes()
                for poly in polygons(shape(feature.__geo_interface__))
                if poly.area >= minimum
                for piece in polygons(poly.simplify(tolerance, preserve_topology=False))]


def encode(items, left, bottom, span):
    # One tile: land, lakes, then urban. Each layer has its own polygon
    # count. Polygon = ring count, then n and n (u16 x,u16 y) pairs/ring.
    out = bytearray()
    scale = 65535 / span
    for layer in items:
        out += pack('<I', len(layer))
        for poly in layer:
            out += pack('<H', 1 + len(poly.interiors))
            for ring in [poly.exterior, *poly.interiors]:
                out += pack('<H', len(ring.coords) - 1)
                for x, y in ring.coords[:-1]:
                    out += pack('<HH', round((x - left)*scale), round((y - bottom)*scale))
    return zlib.compress(out, 9) if any(items) else b''


def build():
    layers = [load(*s) for s in SOURCES]
    trees = [STRtree(layer) for layer in layers]
    # Entry 0 is the overview. Rest is 72 x 36 tiles starting at (-180,-90).
    overview = [[p for g in layer if g.area > .35
                 for p in polygons(g.simplify(.18, preserve_topology=False))]
                for layer in layers]
    tiles = [encode(overview, -180, -90, 360)]
    for y in range(-90, 90, 5):
        for x in range(-180, 180, 5):
            rect = box(x, y, x+5, y+5)
            parts = [[p for i in sorted(tree.query(rect))
                      for p in polygons(clip_by_rect(layer[i], *rect.bounds))]
                     for tree, layer in zip(trees, layers)]
            tiles.append(encode(parts, x, y, 5))
    offsets = [4 + (len(tiles)+1)*4]
    for tile in tiles:
        offsets.append(offsets[-1]+len(tile))
    atlas = b'SBR1' + pack(f'<{len(offsets)}I', *offsets) + b''.join(tiles)
    print('Bytes:', len(atlas), 'Largest tile:', max(map(len, tiles)), sha256(atlas).hexdigest())
    assert len(atlas) < 3_000_000
    root = Path(__file__).resolve().parents[1]
    (root / 'ui/flutter_module/assets/earth.sbr').write_bytes(atlas)


if __name__ == '__main__':
    build()
