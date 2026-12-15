"""Packs the heights of Saudi Arabia and its borders for the contour lines, so that they need no internet.

Source: «Terrain Tiles» on AWS (SRTM and others), 256x256 pictures, height = R*256 + G + B/256 - 32768.
Out: little endian. «DKE1», uint32 count, then for each picture uint8 z, uint16 x, uint16 y, uint32 offset,
uint32 size; then the pictures (PNG, the part under a metre left out).

  python3 tools/car/elevation.py android/app/src/web/assets/dk_elevation.bin [cache folder]
"""
import io, math, os, struct, sys, time, urllib.error, urllib.request
from concurrent.futures import ThreadPoolExecutor
import numpy as np
from PIL import Image

URL = 'https://s3.amazonaws.com/elevation-tiles-prod/terrarium/%d/%d/%d.png'
# Around the country, with room to spare.
AREA = [(34, 29.8), (36.3, 30.2), (36.8, 32.2), (39.2, 33), (42.2, 32.2), (45, 30.2), (48.8, 30.4), (49, 28.8),
        (51, 27.2), (51.9, 26.4), (52.5, 24.6), (56.2, 23.4), (56.2, 19.4), (52.6, 17.8), (47.6, 15.9), (41.8, 15.7),
        (41.4, 17), (38.4, 20.5), (36.4, 24), (34, 27.8)]
ZOOMS = range(5, 10)

def tile(lon, lat, z):
    n = 1 << z
    r = math.radians(lat)
    return (lon + 180) / 360 * n, (1 - math.asinh(math.tan(r)) / math.pi) / 2 * n

def inside(x, y, poly):
    hit = False
    for (x1, y1), (x2, y2) in zip(poly, poly[1:] + poly[:1]):
        if (y1 > y) != (y2 > y) and x < (x2 - x1) * (y - y1) / (y2 - y1) + x1:
            hit = not hit
    return hit

def wanted():
    for z in ZOOMS:
        poly = [tile(lon, lat, z) for lon, lat in AREA]
        xs, ys = [p[0] for p in poly], [p[1] for p in poly]
        for x in range(int(min(xs)), int(max(xs)) + 1):
            for y in range(int(min(ys)), int(max(ys)) + 1):
                if any(inside(x + i / 4, y + j / 4, poly) for i in range(5) for j in range(5)):
                    yield z, x, y

def get(key, cache):
    path = os.path.join(cache, '%d_%d_%d.png' % key)
    if not os.path.exists(path):
        for n in range(6):
            try:
                with urllib.request.urlopen(URL % key, timeout=60) as r:
                    raw = r.read()
                break
            except (urllib.error.URLError, OSError):
                if n == 5:
                    raise
                time.sleep(2 ** n)
        a = np.asarray(Image.open(io.BytesIO(raw)).convert('RGB')).astype(np.int32).copy()
        h = a[..., 0] * 256 + a[..., 1] + (a[..., 2] >= 128)
        h = np.maximum(h, 32768)          # the sea floor is of no use here
        out = np.stack([h >> 8, h & 255, h * 0], -1).astype(np.uint8)
        b = io.BytesIO()
        Image.fromarray(out).save(b, 'PNG', optimize=True)
        with open(path + '.part', 'wb') as f:
            f.write(b.getvalue())
        os.replace(path + '.part', path)
    with open(path, 'rb') as f:
        return f.read()

def main(out, cache='dk_elevation_cache'):
    os.makedirs(cache, exist_ok=True)
    keys = sorted(wanted())
    with ThreadPoolExecutor(24) as pool:
        data = list(pool.map(lambda k: get(k, cache), keys))
    head = 8 + 13 * len(keys)
    with open(out, 'wb') as f:
        f.write(b'DKE1' + struct.pack('<I', len(keys)))
        for k, d in zip(keys, data):
            f.write(struct.pack('<BHHII', *k, head, len(d)))
            head += len(d)
        for d in data:
            f.write(d)
    print(len(keys), 'pictures,', head // 1000, 'KB')

if __name__ == '__main__':
    main(*sys.argv[1:])
