"""Unwrap square, centered, ideal Blender equidistant renders with NumPy and Pillow.

frame IN.png OUT.png or single eyeL/ eyeR/ OUTDIR. Default canvas preserves
legacy 4096x2048 full-sphere coordinates with unseen directions black.
Use --projection vr180 for square front-hemisphere output per eye.
"""
import argparse
import math
from pathlib import Path

import numpy as np
from PIL import Image


def build_maps(source_size=1920, width=4096, projection='full', fov=190.0):
    if projection not in ('full', 'vr180') or width < 2 or width % 2:
        raise ValueError('Expected an even width and vr180 or full')
    if not 0 < fov <= 360:
        raise ValueError('Invalid circular fisheye FOV')
    height = width if projection == 'vr180' else width // 2
    lon = (np.arange(width, dtype=np.float32) + 0.5 - width/2) * (np.pi/height)
    lat = (height/2 - np.arange(height, dtype=np.float32)[:, None] - 0.5) * (np.pi/height)
    right = np.cos(lat) * np.sin(lon)
    up = np.sin(lat)
    forward = np.cos(lat) * np.cos(lon)
    transverse = np.hypot(right, up)
    theta = np.arctan2(transverse, forward)
    radius = theta * (source_size / math.radians(fov))
    scale = radius / np.maximum(transverse, 1e-10)
    center = (source_size - 1) / 2
    px = center + right * scale
    py = center - up * scale
    return px, py, radius <= source_size / 2


def unwrap(img, maps):
    source = np.asarray(img.convert('RGB'))
    px, py, valid = maps
    out = np.zeros((*px.shape, 3), dtype=np.uint8)
    for start in range(0, len(px), 128):
        rows = slice(start, start+128)
        x = np.clip(px[rows], 0, img.width-1)
        y = np.clip(py[rows], 0, img.height-1)
        x0, y0 = x.astype(np.int32), y.astype(np.int32)
        x1, y1 = np.minimum(x0+1, img.width-1), np.minimum(y0+1, img.height-1)
        fx, fy = (x-x0)[..., None], (y-y0)[..., None]
        top = source[y0,x0]*(1-fx) + source[y0,x1]*fx
        bottom = source[y1,x0]*(1-fx) + source[y1,x1]*fx
        out[rows] = np.rint(top*(1-fy) + bottom*fy)
    out[~valid] = 0
    return Image.fromarray(out)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('mode', choices=['frame', 'single'])
    parser.add_argument('paths', nargs='+', type=Path)
    parser.add_argument('--projection', choices=['full', 'vr180'], default='full')
    parser.add_argument('--width', type=int, default=4096)
    parser.add_argument('--fov', type=float, default=190.0)
    args = parser.parse_args()
    if args.mode == 'frame' and len(args.paths) == 2:
        jobs = [tuple(args.paths)]
    elif args.mode == 'single' and len(args.paths) == 3:
        left, right, dest = args.paths
        jobs = [(p, dest / f'{tag}_equirect_{p.name}')
                for tag, folder in [('eyeL',left), ('eyeR',right)]
                for p in sorted(folder.glob('*.png'))]
        if not jobs:
            parser.error('No PNG frames found')
    else:
        parser.error('Expected frame IN OUT or single LEFT_DIR RIGHT_DIR OUT_DIR')
    map_size = None
    for src, target in jobs:
        if src.resolve() == target.resolve():
            parser.error('Use a separate output path')
        with Image.open(src) as img:
            if img.width != img.height:
                parser.error(f'{src}: expected one square centered fisheye per file')
            if map_size != img.width:
                map_size = img.width
                maps = build_maps(map_size, args.width, args.projection, args.fov)
            target.parent.mkdir(parents=True, exist_ok=True)
            unwrap(img, maps).save(target)
    print(f'DONE: {len(jobs)} frame(s)')


if __name__ == '__main__':
    main()
