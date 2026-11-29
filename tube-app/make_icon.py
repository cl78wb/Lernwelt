# Erzeugt das App-Icon (rotes abgerundetes Quadrat mit weißem Play-Dreieck und "+")
import sys
from PIL import Image, ImageDraw
sizes = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}
for d, px in sizes.items():
    S = px * 4
    im = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    g = ImageDraw.Draw(im)
    g.rounded_rectangle([S*0.04, S*0.04, S*0.96, S*0.96], radius=S*0.22, fill=(229, 45, 39, 255))
    g.polygon([(S*0.36, S*0.28), (S*0.36, S*0.72), (S*0.72, S*0.5)], fill="white")
    c, r, w = (S*0.78, S*0.24), S*0.11, S*0.045
    g.ellipse([c[0]-r*1.3, c[1]-r*1.3, c[0]+r*1.3, c[1]+r*1.3], fill=(255, 255, 255, 255))
    g.rectangle([c[0]-r, c[1]-w/2, c[0]+r, c[1]+w/2], fill=(229, 45, 39, 255))
    g.rectangle([c[0]-w/2, c[1]-r, c[0]+w/2, c[1]+r], fill=(229, 45, 39, 255))
    import os
    os.makedirs(f"res/mipmap-{d}", exist_ok=True)
    im.resize((px, px), Image.LANCZOS).save(f"res/mipmap-{d}/ic_launcher.png")
