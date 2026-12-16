#!/usr/bin/env python3
"""Sprx 统一图标：白底 + 黑色方框 + 线条 SP（全平台共用）。"""
import math, os
from PIL import Image, ImageDraw

SVG = ('<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 32 32">'
       '<rect width="32" height="32" fill="#fff"/>'
       '<rect x="2" y="2" width="28" height="28" fill="none" stroke="#000" stroke-width="2"/>'
       '<path d="M14.6 11.4 C12.6 9.9 7.2 9.9 7.2 13.4 C7.2 16.4 14.6 15.6 14.6 18.6 C14.6 22.0 8.4 22.0 6.6 20.4" '
       'fill="none" stroke="#000" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>'
       '<path d="M18.6 21.8 L18.6 10.8 M18.6 10.8 L22.4 10.8 C26.2 10.8 26.2 16.6 22.4 16.6 L18.6 16.6" '
       'fill="none" stroke="#000" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>'
       '</svg>')

def bez(p0, p1, p2, p3, n=60):
    out = []
    for i in range(n + 1):
        t = i / n
        mt = 1 - t
        x = mt**3*p0[0] + 3*mt*mt*t*p1[0] + 3*mt*t*t*p2[0] + t**3*p3[0]
        y = mt**3*p0[1] + 3*mt*mt*t*p1[1] + 3*mt*t*t*p2[1] + t**3*p3[1]
        out.append((x, y))
    return out

def draw_icon(S=1024):
    img = Image.new("RGB", (S, S), "white")
    d = ImageDraw.Draw(img)
    k = S / 32.0
    w = max(1, int(round(2 * k)))
    d.rectangle([2*k, 2*k, 30*k, 30*k], outline="black", width=w)

    s_pts = []
    s_pts += bez((14.6,11.4), (12.6,9.9), (7.2,9.9), (7.2,13.4))
    s_pts += bez((7.2,13.4), (7.2,16.4), (14.6,15.6), (14.6,18.6))
    s_pts += bez((14.6,18.6), (14.6,22.0), (8.4,22.0), (6.6,20.4))
    s_pts = [(x*k, y*k) for x, y in s_pts]
    d.line(s_pts, fill="black", width=w, joint="curve")
    for p in (s_pts[0], s_pts[-1]):
        d.ellipse([p[0]-w/2, p[1]-w/2, p[0]+w/2, p[1]+w/2], fill="black")

    d.line([(18.6*k, 21.8*k), (18.6*k, 10.8*k)], fill="black", width=w)
    d.line([(18.6*k, 10.8*k), (22.4*k, 10.8*k)], fill="black", width=w)
    cy = (10.8 + 16.6) / 2.0
    ry = (16.6 - 10.8) / 2.0
    pts = []
    for i in range(0, 91):
        ang = -math.pi/2 + math.pi * i / 90.0
        pts.append(((22.4 + ry*math.cos(ang))*k, (cy + ry*math.sin(ang))*k))
    d.line(pts, fill="black", width=w, joint="curve")
    d.line([(22.4*k, 16.6*k), (18.6*k, 16.6*k)], fill="black", width=w)
    for p in [(18.6*k,21.8*k),(18.6*k,10.8*k),(18.6*k,16.6*k)]:
        d.ellipse([p[0]-w/2,p[1]-w/2,p[0]+w/2,p[1]+w/2], fill="black")
    return img

out = "/sandbox/workspace/browser/assets"
os.makedirs(out, exist_ok=True)
open(os.path.join(out, "sprx.svg"), "w").write(SVG)
big = draw_icon(1024)
for px in [16, 32, 48, 64, 128, 180, 192, 256, 512, 1024]:
    big.resize((px, px), Image.LANCZOS).save(os.path.join(out, "sprx_%d.png" % px))
big.resize((256,256), Image.LANCZOS).save(os.path.join(out, "sprx.ico"), format="ICO", sizes=[(16,16),(32,32),(48,48),(64,64),(128,128),(256,256)])
print("icons written to", out)
