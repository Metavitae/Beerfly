"""Beerfly widget: the logo as a 'mirage' holographic sticker (silver foil with a soft pearl tint; a band of light sweeps
across it and flashes pastel colour and a fine diffraction pattern, like tilting the sticker). Not a rainbow cycle.
Run: ~/.venvs/cutout/bin/python tools/mirage_frames.py  -> app/src/main/res/drawable-nodpi/mirage_*.png + a preview GIF"""
import sys, os, numpy as np
from PIL import Image
root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
src = Image.open(os.path.join(root, "app/src/main/assets/intro/logo.png")).convert("RGB")
W = 360; src = src.resize((W, round(src.height * W / src.width)), Image.LANCZOS); H = src.height
a = np.asarray(src).astype(np.float32) / 255.0
bg = np.array([11, 15, 26], np.float32) / 255.0
mx = a.max(axis=2)
m = np.clip((mx - 0.16) / 0.55, 0, 1)[..., None]                  # how much of the pixel is logo line (glow included)
lum = (a @ np.array([0.3, 0.55, 0.15], np.float32))[..., None]
y, x = np.mgrid[0:H, 0:W].astype(np.float32); x /= W; y /= H
rng = np.random.default_rng(7); spark = (rng.random((H, W)) > 0.9965).astype(np.float32)[..., None]
cx, cy = 0.62, 0.30                                                  # centre of the fine diffraction rings
ring = 0.5 + 0.5 * np.cos(np.hypot(x - cx, y - cy) * 260.0)[..., None]
def pastel(ph):
    k = np.stack([np.cos(ph), np.cos(ph + 2.094), np.cos(ph + 4.189)], axis=-1)
    return 0.5 + 0.5 * k
def frame(c):
    """c = where the band of light is along the diagonal (None = no band, the sticker at rest)"""
    d = x * 0.75 - y * 0.45                                          # the diagonal the light sweeps along
    g = np.zeros_like(d) if c is None else np.exp(-((d - c) / 0.11) ** 2)
    g = g[..., None]
    silver = 0.42 + 0.62 * np.clip(lum / max(lum.max(), 1e-3), 0, 1) ** 0.8
    pearl = pastel((x * 0.9 + y * 0.7) * 6.3 + 0.8)                  # soft pearl shades across the foil
    foil = silver * (0.86 + 0.20 * pearl)
    flash = pastel((d - (c or 0)) * 26.0 + y[..., None][..., 0] * 3.0) # colours that run through the light band
    lines = foil * (1 - 0.55 * g) + g * (0.55 * flash + 0.6)
    back = bg + g * (0.10 * ring * flash + 0.04) + spark * (0.25 + 1.6 * g)
    out = back * (1 - m) + lines * m
    return Image.fromarray((np.clip(out, 0, 1) * 255).astype(np.uint8))
out = os.path.join(root, "app/src/main/res/drawable-nodpi")
for f in os.listdir(out):
    if f.startswith("holo_") or f.startswith("mirage_"): os.remove(os.path.join(out, f))
steps = [-0.55 + 1.35 * k / 11 for k in range(12)]
frames = [frame(None)] + [frame(c) for c in steps]
for i, im in enumerate(frames): im.save(os.path.join(out, f"mirage_{i:02d}.png"), optimize=True)
if len(sys.argv) > 1:   # a preview GIF: the sweep, then rest
    seq = frames[1:] + [frames[0]] * 8
    seq[0].save(sys.argv[1], save_all=True, append_images=seq[1:], duration=110, loop=0)
print(W, H, len(frames))
