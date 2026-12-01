"""Render the code-owned cell maze as a portable top-down SVG."""

from pathlib import Path
import re
from xml.sax.saxutils import escape

PROJECT = Path(__file__).resolve().parents[1]
SOURCE = PROJECT / "app/src/main/java/com/example/mazestage/content/MazeGeometry.kt"
OUTPUT = PROJECT / "docs/maze-layout-v2.svg"
source = SOURCE.read_text(encoding="utf-8")

cells = {
    (int(col), int(row)): node
    for col, row, node in re.findall(
        r"MazeCell\((\d+),\s*(\d+),\s*MazeNode\.(\w+)\)", source
    )
}
passages = []
for c1, r1, c2, r2, gate in re.findall(
    r"passage\((\d+),\s*(\d+),\s*(\d+),\s*(\d+)"
    r"(?:,\s*MazeEdge\.(\w+))?\)", source
):
    passages.append(((int(c1), int(r1)), (int(c2), int(r2)), gate))
triggers = {
    (int(col), int(row)): label
    for label, col, row in re.findall(
        r"MazeTrigger\.(P1|K|P2|P3|EXIT) to cell\((\d+),\s*(\d+)\)\.center",
        source,
    )
}
assert len(cells) == 23 and len(passages) == 24 and len(triggers) == 5

pitch = 86
margin = 42
colors = {
    "S": "#254b56",
    "H": "#40504b",
    "A": "#234b43",
    "C": "#2c495d",
    "E": "#245448",
}
parts = [
    '<svg xmlns="http://www.w3.org/2000/svg" width="980" height="790" viewBox="0 0 980 790">',
    '<rect width="980" height="790" fill="#101a20"/>',
    '<text x="42" y="31" fill="#ecf2ef" font-size="20" font-family="sans-serif">MazeStage · 23-cell corridor maze</text>',
]
for (col, row), node in cells.items():
    x, y = margin + col * pitch, margin + row * pitch
    parts.append(
        f'<rect x="{x}" y="{y}" width="{pitch}" height="{pitch}" fill="{colors[node]}"/>'
    )
    parts.append(
        f'<text x="{x + 10}" y="{y + 19}" fill="#a7beb8" font-size="14" font-family="sans-serif">{node}</text>'
    )

connected = {frozenset((a, b)): gate for a, b, gate in passages}
for (col, row), _ in cells.items():
    x, y = margin + col * pitch, margin + row * pitch
    for dc, dr, coords in [
        (0, -1, (x, y, x + pitch, y)),
        (0, 1, (x, y + pitch, x + pitch, y + pitch)),
        (-1, 0, (x, y, x, y + pitch)),
        (1, 0, (x + pitch, y, x + pitch, y + pitch)),
    ]:
        neighbor = (col + dc, row + dr)
        if frozenset(((col, row), neighbor)) in connected:
            continue
        x1, y1, x2, y2 = coords
        parts.append(
            f'<line x1="{x1}" y1="{y1}" x2="{x2}" y2="{y2}" '
            'stroke="#92b9aa" stroke-width="7" stroke-linecap="round"/>'
        )

for a, b, gate in passages:
    if not gate:
        continue
    ax, ay = margin + a[0] * pitch, margin + a[1] * pitch
    bx, by = margin + b[0] * pitch, margin + b[1] * pitch
    if a[0] == b[0]:
        x1, x2 = ax + 8, ax + pitch - 8
        y1 = y2 = max(ay, by)
    else:
        x1 = x2 = max(ax, bx)
        y1, y2 = ay + 8, ay + pitch - 8
    color = "#e9b73c" if gate in ("S_H", "C_E") else "#53c8d7"
    parts.append(
        f'<line x1="{x1}" y1="{y1}" x2="{x2}" y2="{y2}" '
        f'stroke="{color}" stroke-width="11" stroke-dasharray="12 7"/>'
    )
    parts.append(
        f'<text x="{(x1 + x2) / 2 + 8}" y="{(y1 + y2) / 2 - 8}" '
        f'fill="{color}" font-size="13" font-family="sans-serif">{escape(gate)}</text>'
    )

for (col, row), label in triggers.items():
    x = margin + (col + 0.5) * pitch
    y = margin + (row + 0.5) * pitch
    color = "#40d1ab" if label == "EXIT" else "#efc04a"
    parts.append(f'<circle cx="{x}" cy="{y}" r="23" fill="{color}"/>')
    parts.append(
        f'<text x="{x}" y="{y + 5}" text-anchor="middle" fill="#152526" '
        f'font-size="14" font-weight="bold" font-family="sans-serif">{label}</text>'
    )

parts.extend([
    '<circle cx="430" cy="85" r="11" fill="#ffffff"/>',
    '<text x="448" y="90" fill="#ffffff" font-size="13" font-family="sans-serif">START</text>',
    '<text x="800" y="80" fill="#e9b73c" font-size="14" font-family="sans-serif">gold = G1 / G3</text>',
    '<text x="800" y="108" fill="#53c8d7" font-size="14" font-family="sans-serif">cyan = W2</text>',
    '<text x="800" y="136" fill="#d5e2dd" font-size="13" font-family="sans-serif">2 m per cell</text>',
    '</svg>',
])
OUTPUT.write_text("\n".join(parts) + "\n", encoding="utf-8")
print(OUTPUT)
