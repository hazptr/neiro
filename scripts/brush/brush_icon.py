"""Neiro's brush icon from brush.json (brush outlines and centre lines in the launcher icon's 432 viewport):
launcher layers, monochrome, debug layers, the in-app/notification mark, the web icon.svg (and parts.json, its
paths, for previews).

    python3 scripts/brush/brush_icon.py . <out dir for icon.svg>

brush.json is exported from the splash prototype the shapes were designed in.

The icon is the last frame of the Brush splash: paper, a mint disc (radius 88), the ensō, 音 at 0.92 around the
centre. Outlines are simplified (Ramer-Douglas-Peucker) to TOL viewport units, far below a pixel at any size.
"""
import json
import math
import os
import re
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
TOL = 0.12
C = 216.0
DISC_R = 88
INK_SCALE = 0.92

PALETTES = {
    # paper, disc, ensō, ink
    "main": ("#FAFAFA", "#E0F5F1", "#00897B", "#031019"),
    "debug": ("#2E3943", "#F2FAFF", "#7EBBED", "#031019"),
}


def parse(d):
    """'Mx,yLx,y...Z' outlines in brush.json -> list of points."""
    return [(float(x), float(y)) for x, y in re.findall(r"(-?[\d.]+),(-?[\d.]+)", d)]


def rdp(pts, tol):
    if len(pts) < 3:
        return pts
    (x1, y1), (x2, y2) = pts[0], pts[-1]
    dx, dy = x2 - x1, y2 - y1
    norm = math.hypot(dx, dy) or 1e-9
    best, idx = -1.0, 0
    for i in range(1, len(pts) - 1):
        px, py = pts[i]
        dist = abs(dy * px - dx * py + x2 * y1 - y2 * x1) / norm
        if dist > best:
            best, idx = dist, i
    if best <= tol:
        return [pts[0], pts[-1]]
    return rdp(pts[: idx + 1], tol)[:-1] + rdp(pts[idx:], tol)


def crossing(a, b, c, d):
    """Where segments ab and cd cross (not just touch), else None."""

    def side(p, q, r):
        return (q[0] - p[0]) * (r[1] - p[1]) - (q[1] - p[1]) * (r[0] - p[0])

    d1, d2, d3, d4 = side(c, d, a), side(c, d, b), side(a, b, c), side(a, b, d)
    if d1 * d2 < 0 and d3 * d4 < 0:
        t = d1 / (d1 - d2)
        return (a[0] + t * (b[0] - a[0]), a[1] + t * (b[1] - a[1]))
    return None


def signed_area(pts):
    return sum(a[0] * b[1] - b[0] * a[1] for a, b in zip(pts, pts[1:] + pts[:1])) / 2


def untangle(pts):
    """Splits an outline where it crosses itself (the inside of a sharp turn, a thin streak's tip) into rings.
    A piece wound against the rest is a twist that non-zero filling leaves as a hole, so the smaller of the two
    is dropped; pieces wound the same way are ink and stay as their own rings."""
    n = len(pts)
    hit = next(
        (
            (i, j, p)
            for i in range(n)
            for j in range(i + 2, n)
            if not (i == 0 and j == n - 1)
            for p in [crossing(pts[i], pts[i + 1], pts[j], pts[(j + 1) % n])]
            if p
        ),
        None,
    )
    if hit is None:
        return [pts]
    i, j, p = hit
    loop, rest = [p] + pts[i + 1 : j + 1], pts[: i + 1] + [p] + pts[j + 1 :]
    a_loop, a_rest = signed_area(loop), signed_area(rest)
    if a_loop * a_rest < 0:
        return untangle(rest if abs(a_rest) >= abs(a_loop) else loop)
    return untangle(rest) + untangle(loop)


def simplify_closed(pts):
    """-> list of rings (see untangle)."""
    # split the ring at its farthest point so RDP keeps both halves
    far = max(range(len(pts)), key=lambda i: (pts[i][0] - pts[0][0]) ** 2 + (pts[i][1] - pts[0][1]) ** 2)
    return untangle(rdp(pts[: far + 1], TOL)[:-1] + rdp(pts[far:] + [pts[0]], TOL)[:-1])


def fmt(v):
    s = f"{v:.2f}".rstrip("0").rstrip(".")
    return "0" if s == "-0" else s


def transform(pts, scale=1.0, tx=0.0, ty=0.0, about=(C, C)):
    ax, ay = about
    return [((x - ax) * scale + ax + tx, (y - ay) * scale + ay + ty) for x, y in pts]


def path_data(shapes):
    return "".join("M" + "L".join(f"{fmt(x)},{fmt(y)}" for x, y in s) + "Z" for s in shapes)


def circle(r, cx=C, cy=C):
    return f"M{fmt(cx)},{fmt(cy - r)}a{fmt(r)},{fmt(r)} 0,1 1,0 {fmt(2 * r)}a{fmt(r)},{fmt(r)} 0,1 1,0 {fmt(-2 * r)}Z"


def vector(paths, size=108, viewport=432):
    body = "".join(
        f'\n    <path\n        android:fillColor="{color}"\n        android:pathData="{d}" />' for color, d in paths
    )
    return (
        '<?xml version="1.0" encoding="utf-8"?>\n'
        '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
        f'    android:width="{size}dp"\n    android:height="{size}dp"\n'
        f'    android:viewportWidth="{viewport}"\n    android:viewportHeight="{viewport}">{body}\n</vector>\n'
    )


def main():
    app, out = sys.argv[1], sys.argv[2]
    data = json.load(open(os.path.join(HERE, "brush.json")))
    enso = [r for d in data["enso"] for r in simplify_closed(parse(d))]
    glyph_raw = [r for d in data["glyph"] for r in simplify_closed(parse(d))]
    glyph = [transform(s, INK_SCALE) for s in glyph_raw]
    enso_d, glyph_d = path_data(enso), path_data(glyph)

    res = os.path.join(app, "app/src/{}/res/drawable")
    for variant, (paper, disc, ring, ink) in PALETTES.items():
        d = res.format(variant)
        with open(os.path.join(d, "ic_launcher_background.xml"), "w") as f:
            f.write(vector([(paper, "M0,0h432v432h-432z"), (disc, circle(DISC_R))]))
        with open(os.path.join(d, "ic_launcher_foreground.xml"), "w") as f:
            f.write(vector([(ring, enso_d), (ink, glyph_d)]))
    with open(os.path.join(res.format("main"), "ic_launcher_monochrome.xml"), "w") as f:
        f.write(vector([("#FFFFFFFF", enso_d + glyph_d)]))

    # the bare mark (notifications, the More screen's logo): 音 filling a 112 viewport like before
    xs = [x for s in glyph_raw for x, _ in s]
    ys = [y for s in glyph_raw for _, y in s]
    k = 108 / max(max(xs) - min(xs), max(ys) - min(ys))
    cx, cy = (max(xs) + min(xs)) / 2, (max(ys) + min(ys)) / 2
    mark = [[((x - cx) * k + 56, (y - cy) * k + 56) for x, y in s] for s in glyph_raw]
    with open(os.path.join(res.format("main"), "ic_mihon.xml"), "w") as f:
        f.write(vector([("#FFFFFFFF", path_data(mark))], size=256, viewport=112))

    paper, disc, ring, ink = PALETTES["main"]
    svg = (
        '<svg xmlns="http://www.w3.org/2000/svg" viewBox="72 72 288 288" width="288" height="288">\n'
        "  <title>Neiro</title>\n"
        '  <clipPath id="mask"><circle cx="216" cy="216" r="144"/></clipPath>\n'
        '  <g clip-path="url(#mask)">\n'
        f'  <path d="M0,0h432v432h-432z" fill="{paper}"/>\n'
        f'  <path d="{circle(DISC_R)}" fill="{disc}"/>\n'
        f'  <path d="{enso_d}" fill="{ring}"/>\n'
        f'  <path d="{glyph_d}" fill="{ink}"/>\n'
        "  </g>\n</svg>\n"
    )
    os.makedirs(out, exist_ok=True)
    with open(os.path.join(out, "icon.svg"), "w") as f:
        f.write(svg)
    with open(os.path.join(out, "parts.json"), "w") as f:
        json.dump({"enso": enso_d, "glyph": glyph_d, "disc": circle(DISC_R), "mark": path_data(mark)}, f)
    print("points: enso", sum(map(len, enso)), "glyph", sum(map(len, glyph)), "svg bytes", len(svg))


if __name__ == "__main__":
    main()
