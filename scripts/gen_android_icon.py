#!/usr/bin/env python3
"""Makes the launcher icon from the iPhone's (docs/plan/03, TD-056), on a Mac with Icon Composer, Pillow and numpy.

    python3 scripts/gen_android_icon.py [<proof folder>]

It reads Brand/ at the pinned commit (contract.lock) out of the iOS repo (PLAIN_IOS_REPO, or ~/plainbrowser) and changes nothing there.
The iPhone's 1024 square is the 72 dp that a launcher shows; the ground runs on into the 18 dp around it.

- Foreground: the curl, the ring and the view as Icon Composer draws them, with their glass and shadows. It draws them once on black and
  once on white, and the difference is how much shows through.
- Background: the iPhone's gradient and its two blooms, as a vector.
- Monochrome, for themed icons: the brand's tinted art. How bright a part is there is how solid it is here.

At the end the layers are laid on each other and held against the iPhone's whole icon; a difference that can be seen stops the script.
"""
import io
import json
import math
import os
import pathlib
import re
import subprocess
import sys
import tarfile
import tempfile

import numpy as np
from PIL import Image, ImageCms

ROOT = pathlib.Path(__file__).resolve().parent.parent
IOS = pathlib.Path(os.environ.get("PLAIN_IOS_REPO", pathlib.Path.home() / "plainbrowser"))
ICTOOL = "/Applications/Xcode.app/Contents/Applications/Icon Composer.app/Contents/Executables/ictool"
RES = ROOT / "app/src/main/res"
ART = 1024                      # the iPhone's square
EDGE = ART * 18 // 72           # what an adaptive icon has around it
WHOLE = ART + 2 * EDGE
PIXELS = 432                    # 108 dp at xxxhdpi
FILL = 0.1, 0.9                 # Icon Composer runs the fill straight down between these heights, whatever direction icon.json names (measured)
HEAD = "<!-- Made by scripts/gen_android_icon.py from the iPhone's Brand/AppIcon.icon. Do not edit. -->\n"


def pinned(folder):
    commit = re.search(r"[0-9a-f]{40}", (ROOT / "contract.lock").read_text()).group()
    tar = subprocess.run(["git", "-C", IOS, "archive", commit, "Brand/AppIcon.icon", "Brand/tools/gen_icon.py"], capture_output=True, check=True)
    tarfile.open(fileobj=io.BytesIO(tar.stdout)).extractall(folder)
    return folder / "Brand"


def drawn(icon, doc, groups, fill=None):
    """Some groups of the icon as the iPhone draws them, RGB from 0 to 1, in Display P3 as it comes."""
    part = dict(doc, groups=[group for group in doc["groups"] if group["name"] in groups])
    if fill:
        part["fill-specializations"] = [{"value": {"solid": fill}}]
    (icon / "icon.json").write_text(json.dumps(part))
    out = icon.parent / "out.png"
    subprocess.run([ICTOOL, icon, "--export-image", "--output-file", out, "--platform", "iOS", "--rendition", "Default",
                    "--width", str(ART), "--height", str(ART), "--scale", "1"], check=True, stdout=subprocess.DEVNULL)
    picture = Image.open(out)
    assert b"Display P3" in picture.info["icc_profile"].replace(b"\0", b""), "Icon Composer draws in another colour space now"
    PROFILES["P3"] = picture.info["icc_profile"]
    return np.asarray(picture.convert("RGB")).astype(float) / 255


PROFILES = {}


def srgb(colours):
    source = ImageCms.ImageCmsProfile(io.BytesIO(PROFILES["P3"]))
    picture = Image.fromarray((colours.clip(0, 1) * 255).round().astype(np.uint8))
    return np.asarray(ImageCms.profileToProfile(picture, source, ImageCms.createProfile("sRGB"))).astype(float) / 255


def foreground(icon, doc):
    """RGBA, from 0 to 1."""
    marks = ["Curl", "Ring", "View"]
    black, white = drawn(icon, doc, marks, "srgb:0,0,0,1"), drawn(icon, doc, marks, "srgb:1,1,1,1")
    alpha = np.clip(1 - (white - black).mean(-1), 0, 1)
    # The square has a lit rim of its own; an Android launcher cuts its shape itself. The mark is far from it.
    alpha[:120], alpha[-120:], alpha[:, :120], alpha[:, -120:] = 0, 0, 0, 0
    alpha[alpha < 1.5 / 255] = 0
    colour = np.where(alpha[..., None] > 0, black / np.maximum(alpha, 1e-6)[..., None], 0)
    return np.dstack([srgb(colour), alpha])


def with_edges(front, ground, whole):
    """The glass darkens the ground along the mark's edge in a hair's breadth, which black and white cannot tell. There the layer gets just as
    solid as it must be to look like that on the ground."""
    lacks = np.abs(ground * (1 - front[..., 3:]) + front[..., :3] * front[..., 3:] - whole).max(-1) > 3 / 255
    lacks[:120], lacks[-120:], lacks[:, :120], lacks[:, -120:] = False, False, False, False
    needs = np.where(whole < ground, 1 - whole / np.maximum(ground, 1e-6), (whole - ground) / np.maximum(1 - ground, 1e-6)).max(-1)
    alpha = np.where(lacks, np.maximum(front[..., 3], needs), front[..., 3])[..., None]
    colour = np.where(lacks[..., None], (whole - ground * (1 - alpha)) / np.maximum(alpha, 1e-6), front[..., :3])
    return np.dstack([colour.clip(0, 1), alpha])


# --- Vectors ---

def stop(offset, hexes, alpha):
    return f'                <item android:offset="{offset:g}" android:color="#{round(float(alpha) * 255):02X}{hexes.lstrip("#").upper()}" />\n'


def filled(path, gradient):
    return (f'    <path android:pathData="{path}">\n        <aapt:attr name="android:fillColor">\n            <gradient {gradient[0]}>\n'
            + "".join(gradient[1]) + "            </gradient>\n        </aapt:attr>\n    </path>\n")


def vector(inner):
    return ('<?xml version="1.0" encoding="utf-8"?>\n' + HEAD +
            '<vector xmlns:android="http://schemas.android.com/apk/res/android" xmlns:aapt="http://schemas.android.com/aapt"\n'
            f'    android:width="108dp" android:height="108dp" android:viewportWidth="{WHOLE}" android:viewportHeight="{WHOLE}">\n'
            f'    <group android:translateX="{EDGE}" android:translateY="{EDGE}">\n' + inner + "    </group>\n</vector>\n")


def ground(doc, bloom):
    """The vector, and the same picture in numbers for the comparison."""
    fill = doc["fill-specializations"][0]["value"]
    ends = [[float(x) for x in colour.split(":")[1].split(",")[:3]] for colour in fill["linear-gradient"]]
    a, b = [(0, height * ART) for height in FILL]
    square = f"M{-EDGE},{-EDGE}h{WHOLE}v{WHOLE}h{-WHOLE}z"
    hexes = ["#" + "".join(f"{round(c * 255):02X}" for c in end) for end in ends]
    inner = filled(square, (f'android:type="linear" android:startX="{a[0]:g}" android:startY="{a[1]:g}" android:endX="{b[0]:g}" android:endY="{b[1]:g}"',
                            [stop(0, hexes[0], 1), stop(1, hexes[1], 1)]))
    y, x = np.mgrid[0:ART, 0:ART] + 0.5
    along = np.clip(((x - a[0]) * (b[0] - a[0]) + (y - a[1]) * (b[1] - a[1])) / ((b[0] - a[0]) ** 2 + (b[1] - a[1]) ** 2), 0, 1)[..., None]
    picture = np.array(ends[0]) * (1 - along) + np.array(ends[1]) * along
    found = re.findall(r'<radialGradient id="\w" gradientUnits="userSpaceOnUse" cx="(\d+)" cy="(\d+)" r="(\d+)"><stop offset="0" '
                       r'stop-color="(#\w+)" stop-opacity="([\d.]+)"/><stop offset="1" stop-color="\4" stop-opacity="0"/>', bloom)
    assert len(found) == 2, "bloom.svg has another form"
    for cx, cy, r, colour, opacity in found:
        inner += filled(square, (f'android:type="radial" android:centerX="{cx}" android:centerY="{cy}" android:gradientRadius="{r}"',
                                 [stop(0, colour, opacity), stop(1, colour, 0)]))
        share = (np.clip(1 - np.hypot(x - int(cx), y - int(cy)) / int(r), 0, 1) * float(opacity))[..., None]
        picture = picture * (1 - share) + np.array([int(colour[i:i + 2], 16) / 255 for i in (1, 3, 5)]) * share
    return vector(inner), picture


def monochrome(brand):
    """The mark in its own arcs (Brand/tools/gen_icon.py draws the same as polygons), with the light of the tinted art."""
    text = (brand / "tools/gen_icon.py").read_text()
    size = {name: float(value) for name, value in re.findall(r"\b([A-Z]+)=(-?[\d.]+)", re.search(r"^P = dict\((.*?)^\)", text, re.S | re.M).group(1))}
    cx, cy, outer, inner, crease = size["CX"], size["CY"], size["RO"], size["RI"], size["DC"]
    angle = math.radians(size["ANG"])
    u, d = (math.cos(angle), math.sin(angle)), (-math.sin(angle), math.cos(angle))

    def at(across, along):
        return cx + u[0] * across + d[0] * along, cy + u[1] * across + d[1] * along

    def p(point):
        return f"{point[0]:.2f},{point[1]:.2f}"

    def arc(radius, large, sweep, to):
        return f"A{radius:g},{radius:g} 0 {large} {sweep} {p(to)}"

    half = math.sqrt(outer ** 2 - crease ** 2)
    e1, e2 = at(crease, half), at(crease, -half)                    # where the crease meets the ring's edge
    across = (inner ** 2 - outer ** 2 + (2 * crease) ** 2) / (4 * crease)
    along = math.sqrt(inner ** 2 - across ** 2)
    k1, k2 = at(across, along), at(across, -along)                  # where the folded edge meets the window
    ring = f"M{p(e1)}{arc(outer, 1, 1, e2)}{arc(outer, 0, 0, k2)}{arc(inner, 1, 0, k1)}{arc(outer, 0, 0, e1)}Z"
    left, right, foot, corner = cx - outer, cx - outer + size["SW"], cy + outer + size["DROP"], size["RBL"]
    join = cy + math.sqrt(outer ** 2 - (right - cx) ** 2)
    turn = math.atan2(join - cy, right - cx) - size["WEB"] / outer
    web = (cx + outer * math.cos(turn), cy + outer * math.sin(turn))
    stem = (f"M{left:g},{cy:g}H{right:g}V{foot - corner:g}{arc(corner, 0, 1, (right - corner, foot))}H{left + corner:g}"
            f"{arc(corner, 0, 1, (left, foot - corner))}Z"
            f"M{right:g},{join + size['WEB']:.2f}Q{right:g},{join:.2f} {p(web)}L{right - 6:g},{join - 6:.2f}Z")
    flap = f"M{p(e1)}{arc(outer, 0, 1, e2)}Z"
    window = f"M{p(k1)}{arc(inner, 1, 1, k2)}{arc(outer, 0, 0, k1)}Z"

    horizon, sun_x, sun, planet = cy + inner * size["HY"], cx + inner * size["SX"], size["SUN"], 520
    def edge(x):
        return x, horizon + planet - math.sqrt(planet ** 2 - (x - sun_x) ** 2)
    a, b = edge(cx - inner), edge(cx + inner)
    top = cy - inner - 10
    sky = f"M{cx - inner:g},{top:g}H{cx + inner:g}L{p(b)}{arc(planet, 0, 0, a)}Z"
    reach = sun * math.sqrt(1 - (sun / (2 * planet)) ** 2)
    s1, s2 = edge(sun_x - reach), edge(sun_x + reach)
    disc = f"M{p(s1)}{arc(sun, 0, 1, s2)}{arc(planet, 0, 0, s1)}Z"

    def light(name, of):
        """The grey of the tinted art, as how solid the part is."""
        greys = re.findall(rf'<linearGradient id="{of}".*?</linearGradient>', (brand / f"AppIcon.icon/Assets/{name}-tinted.svg").read_text())[0]
        return [stop(float(offset), "FFFFFF", int(grey[:2], 16) / 255) for offset, grey in re.findall(r'offset="([\d.]+)" stop-color="#(\w+)"', greys)]

    c0, c1 = at(crease, 0), at(crease - (outer - crease), 0)
    solid = lambda path: f'        <path android:fillColor="#FFFFFFFF" android:pathData="{path}" />\n'
    return vector(
        solid(ring + stem) +
        filled(flap, (f'android:type="linear" android:startX="{c0[0]:.1f}" android:startY="{c0[1]:.1f}" android:endX="{c1[0]:.1f}" android:endY="{c1[1]:.1f}"',
                      light("curl", "f"))) +
        f'    <group>\n        <clip-path android:pathData="{window}" />\n' +
        filled(sky, (f'android:type="linear" android:startX="0" android:startY="{top:g}" android:endX="0" android:endY="{horizon:g}"', light("view", "sky"))) +
        solid(disc) +
        f'        <path android:strokeColor="#E6FFFFFF" android:strokeWidth="8" android:pathData="M{p(a)}{arc(planet, 0, 1, b)}" />\n    </group>\n')


def main():
    with tempfile.TemporaryDirectory() as folder:
        brand = pinned(pathlib.Path(folder))
        icon = brand / "AppIcon.icon"
        doc = json.loads((icon / "icon.json").read_text())
        front = foreground(icon, doc)
        whole = srgb(drawn(icon, doc, ["Curl", "Ring", "View", "Bloom"]))
        background, picture = ground(doc, (icon / "Assets/bloom.svg").read_text())
        front = with_edges(front, picture, whole)
        mono = monochrome(brand)

    ours = picture * (1 - front[..., 3:]) + front[..., :3] * front[..., 3:]
    off = np.abs(ours - whole)[120:-120, 120:-120] * 255
    print(f"beside the iPhone's icon, without its rim: {off.mean():.2f} of 255 apart on average, 99% within {np.percentile(off, 99):.1f}, at most {off.max():.0f}")
    if off.mean() > 2 or np.percentile(off, 99) > 8:
        sys.exit("gen_android_icon: the layers do not look like the iPhone's icon")

    # Scaled with its colour weighed by how solid it is, or the clear parts would darken the edges.
    solid = np.dstack([front[..., :3] * front[..., 3:], front[..., 3:]]).astype(np.float32)
    side = PIXELS * ART // WHOLE
    small = np.dstack([np.asarray(Image.fromarray(solid[..., i]).resize((side, side), Image.LANCZOS)) for i in range(4)]).clip(0, 1)
    small[..., :3] = np.where(small[..., 3:] > 0, small[..., :3] / np.maximum(small[..., 3:], 1e-6), 0).clip(0, 1)
    layer = Image.new("RGBA", (PIXELS, PIXELS))
    layer.paste(Image.fromarray((small * 255).round().astype(np.uint8)), ((PIXELS - side) // 2,) * 2)
    for name in ("mipmap-xxxhdpi", "mipmap-anydpi", "drawable"):
        (RES / name).mkdir(parents=True, exist_ok=True)
    layer.save(RES / "mipmap-xxxhdpi/ic_launcher_foreground.webp", lossless=True, method=6)
    (RES / "drawable/ic_launcher_background.xml").write_text(background)
    (RES / "drawable/ic_launcher_monochrome.xml").write_text(mono)
    (RES / "mipmap-anydpi/ic_launcher.xml").write_text(
        '<?xml version="1.0" encoding="utf-8"?>\n' + HEAD + '<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n'
        '    <background android:drawable="@drawable/ic_launcher_background" />\n    <foreground android:drawable="@mipmap/ic_launcher_foreground" />\n'
        '    <monochrome android:drawable="@drawable/ic_launcher_monochrome" />\n</adaptive-icon>\n')
    if len(sys.argv) > 1:
        proof = pathlib.Path(sys.argv[1])
        proof.mkdir(parents=True, exist_ok=True)
        pair = np.concatenate([whole, ours], axis=1)
        Image.fromarray((pair * 255).round().astype(np.uint8)).save(proof / "icon-iphone-left-android-right.png")


main()
