from fontTools.ttLib import TTFont
from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.pens.transformPen import TransformPen
import os
f = TTFont("/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf")
gs = f.getGlyphSet(); cmap = f.getBestCmap(); upm = f["head"].unitsPerEm
text = "OCR"
cap = 1493
H = 13.5                      # Versalhöhe im 108er-Raster
s = H / cap
adv = sum(gs[cmap[ord(c)]].width for c in text) - 60 * (len(text) - 1)
W = adv * s
x0 = 54 - W / 2; base = 48.5
pen = SVGPathPen(gs)
x = 0
for c in text:
    g = gs[cmap[ord(c)]]
    tp = TransformPen(pen, (s, 0, 0, -s, x0 + x * s, base))
    g.draw(tp); x += g.width - 60
ocr = pen.getCommands()

doc = "M35,24 H65 L77,36 V80 Q77,84 73,84 H35 Q31,84 31,80 V28 Q31,24 35,24 Z"
fold = "M65,24 V32 Q65,36 69,36 H77 Z"
def rr(x1, y1, x2, y2, r):
    return f"M{x1+r},{y1} H{x2-r} Q{x2},{y1} {x2},{y1+r} V{y2-r} Q{x2},{y2} {x2-r},{y2} H{x1+r} Q{x1},{y2} {x1},{y2-r} V{y1+r} Q{x1},{y1} {x1+r},{y1} Z"
lines = [rr(37, 63.2, 71, 65.8, 1.3), rr(37, 69.2, 67, 71.8, 1.3), rr(37, 75.2, 60, 77.8, 1.3)]
beam = rr(23, 54.6, 85, 57.4, 1.4)
glow = "M23,50 H85 V62 H23 Z"
shadow = "M36.5,25.5 H66.5 L78.5,37.5 V81.5 Q78.5,85.5 74.5,85.5 H36.5 Q32.5,85.5 32.5,81.5 V29.5 Q32.5,25.5 36.5,25.5 Z"

AAPT = 'xmlns:aapt="http://schemas.android.com/aapt"'
def vec(body, extra=""):
    return f'''<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android" {extra}
    android:width="108dp" android:height="108dp" android:viewportWidth="108" android:viewportHeight="108">
{body}</vector>
'''
bg = vec('''    <path android:pathData="M0,0 H108 V108 H0 Z">
        <aapt:attr name="android:fillColor">
            <gradient android:type="linear" android:startX="0" android:startY="0" android:endX="108" android:endY="108"
                android:startColor="#FF1E2A78" android:centerColor="#FF234E9E" android:endColor="#FF0E8C8C"/>
        </aapt:attr>
    </path>
    <path android:fillColor="#14FFFFFF" android:pathData="M0,0 H108 V34 C80,46 40,30 0,46 Z"/>
''', AAPT)
fg = vec(f'''    <path android:fillColor="#33000000" android:pathData="{shadow}"/>
    <path android:fillColor="#FFFFFFFF" android:pathData="{doc}"/>
    <path android:fillColor="#FFC5CAE9" android:pathData="{fold}"/>
    <path android:fillColor="#FF1E2A78" android:pathData="{ocr}"/>
    <path android:fillColor="#FFB0BEC5" android:pathData="{lines[0]}"/>
    <path android:fillColor="#FFB0BEC5" android:pathData="{lines[1]}"/>
    <path android:fillColor="#FFB0BEC5" android:pathData="{lines[2]}"/>
    <path android:pathData="{glow}">
        <aapt:attr name="android:fillColor">
            <gradient android:type="linear" android:startX="0" android:startY="50" android:endX="0" android:endY="62"
                android:startColor="#00FFB300" android:centerColor="#66FFB300" android:endColor="#00FFB300"/>
        </aapt:attr>
    </path>
    <path android:fillColor="#FFFFB300" android:pathData="{beam}"/>
''', AAPT)
mono = vec(f'''    <path android:fillColor="#FF000000" android:fillType="evenOdd" android:pathData="{doc} {ocr}"/>
    <path android:fillColor="#FF000000" android:pathData="{beam}"/>
''')
# Statusleisten-Symbol (24dp, weiß)
stat = f'''<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="24dp" android:height="24dp" android:viewportWidth="108" android:viewportHeight="108">
    <group android:translateX="-8" android:translateY="-8" android:scaleX="1.15" android:scaleY="1.15">
        <path android:fillColor="#FFFFFFFF" android:fillType="evenOdd" android:pathData="{doc} {ocr}"/>
        <path android:fillColor="#FFFFFFFF" android:pathData="{beam}"/>
    </group>
</vector>
'''
import os
ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
res = os.path.join(ROOT, "app/src/main/res")
os.makedirs(res + "/drawable", exist_ok=True); os.makedirs(res + "/mipmap-anydpi-v26", exist_ok=True)
open(res + "/drawable/ic_launcher_background.xml", "w").write(bg)
open(res + "/drawable/ic_launcher_foreground.xml", "w").write(fg)
open(res + "/drawable/ic_launcher_monochrome.xml", "w").write(mono)
open(res + "/drawable/ic_stat_ocr.xml", "w").write(stat)
adaptive = '''<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@drawable/ic_launcher_background"/>
    <foreground android:drawable="@drawable/ic_launcher_foreground"/>
    <monochrome android:drawable="@drawable/ic_launcher_monochrome"/>
</adaptive-icon>
'''
open(res + "/mipmap-anydpi-v26/ic_launcher.xml", "w").write(adaptive)
open(res + "/mipmap-anydpi-v26/ic_launcher_round.xml", "w").write(adaptive)
# SVG-Vorschau
svg = f'''<svg xmlns="http://www.w3.org/2000/svg" width="432" height="432" viewBox="0 0 108 108">
<defs><linearGradient id="g" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#1E2A78"/><stop offset="0.5" stop-color="#234E9E"/><stop offset="1" stop-color="#0E8C8C"/></linearGradient>
<linearGradient id="b" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#FFB300" stop-opacity="0"/><stop offset="0.5" stop-color="#FFB300" stop-opacity="0.4"/><stop offset="1" stop-color="#FFB300" stop-opacity="0"/></linearGradient>
<clipPath id="c"><circle cx="54" cy="54" r="54"/></clipPath></defs>
<g clip-path="url(#c)"><rect width="108" height="108" fill="url(#g)"/><path fill="#fff" fill-opacity="0.08" d="M0,0 H108 V34 C80,46 40,30 0,46 Z"/>
<path fill="#000" fill-opacity="0.2" d="{shadow}"/><path fill="#fff" d="{doc}"/><path fill="#C5CAE9" d="{fold}"/><path fill="#1E2A78" d="{ocr}"/>
{''.join(f'<path fill="#B0BEC5" d="{l}"/>' for l in lines)}<path fill="url(#b)" d="{glow}"/><path fill="#FFB300" d="{beam}"/></g></svg>'''
open("preview.svg", "w").write(svg)
open(os.path.join(ROOT, "app/src/main/ic_launcher-playstore.svg"), "w").write(svg)
