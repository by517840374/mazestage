"""Rebuild the layer palettes and the entrance ivy texture with Pillow and NumPy."""
from pathlib import Path
import math
import random

import numpy as np
from PIL import Image, ImageDraw, ImageFilter


MATERIALS = Path(__file__).resolve().parent
TEXTURES = MATERIALS.parents[1] / "app/src/main/assets/textures"
LUMA = (0.2126, 0.7152, 0.0722)


def load(name):
    with Image.open(TEXTURES / (name + ".png")) as image:
        return image.convert("RGB")


def rgb(pixels):
    return Image.fromarray(np.clip(np.rint(pixels), 0, 255).astype(np.uint8))


def save(image, name):
    image.save(TEXTURES / (name + ".png"), optimize=True)


def blend_tile_edges(image, band):
    pixels = np.array(image, dtype=np.float32)
    weights = (1 + np.cos(np.pi * np.arange(band) / band)) * 0.25
    # Match both edge pairs while preserving the interior of the supplied art.
    for axis in (0, 1):
        lines = np.moveaxis(pixels, axis, 0)
        start = lines[:band]
        end = lines[-band:][::-1]
        adjustment = (end - start) * weights[:, None, None]
        start += adjustment
        end -= adjustment
    return rgb(pixels)


def save_floor_tile(name, edge_band):
    with Image.open(MATERIALS / (name + ".source.png")) as source:
        floor = source.convert("RGB").resize((1024, 1024), Image.Resampling.LANCZOS)
    save(blend_tile_edges(floor, edge_band), name)


def save_now_wall():
    with Image.open(MATERIALS / "now_ancient_wall.source.png") as source:
        wall = source.convert("RGB").resize((768, 1024), Image.Resampling.LANCZOS)
    # Lift the dark midtones for the unlit material while keeping the source palette.
    midtone_curve = [round(255 * (value / 255) ** 0.84) for value in range(256)]
    save(blend_tile_edges(wall.point(midtone_curve * 3), 24), "now_ancient_wall")


def save_future_tiles():
    with Image.open(MATERIALS / "future_inlaid_wall.source.png") as source:
        # Crop just above the photographed floor and reflections.
        wall = source.convert("RGB").crop((0, 0, source.width, round(source.height * 0.943)))
    wall = wall.resize((1024, round(wall.height * 1024 / wall.width)), Image.Resampling.LANCZOS)
    save(blend_tile_edges(wall, 16), "future_inlaid_wall")

    save_floor_tile("future_inlaid_floor", 12)


def grade_sky(name, top, horizon, cloud_detail):
    source = np.asarray(load("celadon_memory_sky").resize((1024, 683), Image.Resampling.LANCZOS))
    clouds = np.clip((source @ LUMA - 110.0) * cloud_detail, -20, 20)
    height = np.linspace(0, 1, source.shape[0])[:, None, None]
    glow = np.exp(-((height - 0.51) / 0.34) ** 2)
    backdrop = np.array(top) * (1 - glow) + np.array(horizon) * glow
    pixels = backdrop + clouds[..., None]
    # Even color at the wrap keeps a seam from appearing as the player turns.
    for column in range(32):
        weight = (1.0 - column / 32) / 2
        average_shift = (pixels[:, -1 - column] - pixels[:, column]) * weight
        pixels[:, column] += average_shift
        pixels[:, -1 - column] -= average_shift
    save(rgb(pixels), name)


def save_ivy():
    stone = load("now_ancient_wall").convert("RGBA")
    stems = Image.new("RGBA", stone.size)
    draw = ImageDraw.Draw(stems)
    rng = random.Random(42)
    colors = [(64, 81, 45), (77, 94, 54), (94, 108, 63), (57, 77, 42)]
    for start_x, length, drift in [(170, 580, 85), (350, 415, 90), (650, 650, -110), (825, 320, -50)]:
        phase = rng.random() * 5.0
        path = [((start_x + drift * y / length + 24 * math.sin(y / 62 + phase)) * stone.width / 1024, y)
                for y in range(0, length, 4)]
        draw.line(path, fill=(44, 58, 33, 255), width=6)
        for index in range(5, len(path) - 3, 5):
            x, y = path[index]
            reach = rng.randint(16, 49) * rng.choice((-1, 1))
            drop = rng.randint(10, 30)
            tip = (x + reach, y + drop)
            draw.line([(x, y), (x + reach * 0.55, y + drop * 0.6)], fill=(56, 69, 38, 255), width=3)
            draw.polygon([(x + reach * 0.37, y + drop * 0.43),
                          (x + reach * 0.69, y + drop * 0.14), tip,
                          (x + reach * 0.62, y + drop * 1.15)],
                         fill=rng.choice(colors) + (255,))
            draw.line([(x + reach * 0.42, y + drop * 0.49), tip], fill=(108, 115, 72, 160), width=1)
    shadow_alpha = stems.getchannel("A").filter(ImageFilter.GaussianBlur(4)).point(lambda value: value // 2)
    shadow = Image.new("RGBA", stone.size, (25, 35, 27))
    shadow.putalpha(shadow_alpha)
    wall = Image.alpha_composite(Image.alpha_composite(stone, shadow), stems).convert("RGB")
    save(blend_tile_edges(wall, 24), "now_ivy_wall")


if __name__ == "__main__":
    save_floor_tile("now_stone_floor", 24)
    save_now_wall()
    save_future_tiles()
    grade_sky("now_celadon_sky", (44, 55, 55), (81, 94, 86), 0.35)
    grade_sky("future_violet_sky", (91, 96, 135), (151, 145, 174), 0.30)
    save_ivy()
