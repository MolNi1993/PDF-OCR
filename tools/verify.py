"""Prüft OCR-Ausgaben: Gültigkeit, Schrift/ToUnicode, Textgenauigkeit, Gliederung, Tags, Altmüll, Optik."""
import json, os, re, subprocess, sys, unicodedata
import pikepdf
from PIL import Image, ImageChops, ImageStat

FIX, OUT = sys.argv[1], sys.argv[2]
names = sys.argv[3:] or ["scan_de_fr", "bad_ocr", "born_digital", "rotated", "encrypted_owner", "photo_uneven", "giant_page"]
gt = json.load(open(os.path.join(FIX, "ground_truth.json")))

def sh(*a):
    return subprocess.run(a, capture_output=True, text=True).stdout

def norm(s):
    s = unicodedata.normalize("NFC", s)
    s = s.replace("’", "'").replace("–", "-").replace("—", "-")
    return re.sub(r"\s+", " ", s).strip()

def cer(ref, hyp):
    # Levenshtein auf Zeichenebene (zeilensparend)
    r, h = ref, hyp
    if not r: return 0.0 if not h else 1.0
    prev = list(range(len(h) + 1))
    for i, rc in enumerate(r, 1):
        cur = [i] + [0] * len(h)
        for j, hc in enumerate(h, 1):
            cur[j] = min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (rc != hc))
        prev = cur
    return prev[-1] / len(r)

def outline(pdf):
    res = []
    with pdf.open_outline() as ol:
        def walk(items, d):
            for it in items:
                res.append(("  " * d) + str(it.title)); walk(it.children, d + 1)
        walk(ol.root, 0)
    return res

ok_all = True
for name in names:
    for suffix in ["_OCR", "_FORCE"]:
        out = os.path.join(OUT, name + suffix + ".pdf")
        if not os.path.exists(out): continue
        src = os.path.join(FIX, name + ".pdf")
        print(f"\n=== {name}{suffix} ===")
        q = subprocess.run(["qpdf", "--check", out], capture_output=True, text=True)
        print("qpdf:", "OK" if q.returncode == 0 else "FEHLER " + q.stdout[-300:] + q.stderr[-300:])
        ok_all &= q.returncode in (0, 3)
        fonts = sh("pdffonts", out)
        print("Schriften:", " | ".join(l for l in fonts.splitlines()[2:] if l.strip())[:300])
        info = sh("pdfinfo", out)
        print("Tagged:", re.search(r"Tagged:\s+(\S+)", info).group(1), "| Seiten:", re.search(r"Pages:\s+(\d+)", info).group(1))
        # Textgenauigkeit je Seite
        pages_gt = gt.get(name, [])
        for i, lines in enumerate(pages_gt):
            txt = sh("pdftotext", "-f", str(i + 1), "-l", str(i + 1), out, "-")
            ref = norm(" ".join(lines)); hyp = norm(txt)
            if not ref:
                print(f"  S{i+1}: (kein Sollwert) extrahiert: {hyp[:80]!r}")
                continue
            c = cer(ref, hyp)
            flag = "" if c < 0.03 else ("  <-- ACHTUNG" if c < 0.15 else "  <-- SCHLECHT")
            print(f"  S{i+1}: CER {c*100:.2f}%  ({len(ref)} Zeichen){flag}")
            if c >= 0.03: print("     IST :", hyp[:300]); print("     SOLL:", ref[:300])
        if name == "bad_ocr":
            alltxt = sh("pdftotext", out, "-")
            left = [g for g in gt["bad_ocr_garbage"] if g in alltxt]
            print("  Alt-OCR-Reste:", left or "keine")
            ok_all &= not left
        if name == "giant_page":
            po = pikepdf.open(out); ps = pikepdf.open(src)
            for i, pg in enumerate(po.pages):
                mb = [round(float(v), 1) for v in pg.MediaBox]
                print(f"  S{i+1} Seitengröße: {mb[2]-mb[0]} × {mb[3]-mb[1]} pt ({(mb[2]-mb[0])/72*2.54:.1f} × {(mb[3]-mb[1])/72*2.54:.1f} cm)")
            with po.open_outline() as ol:
                d = ol.root[1].destination
                print("  Lesezeichen-Ziel Seite 2:", [str(x) for x in list(d)[1:]], "(vorher /XYZ 100 1750 0)")
            a = po.pages[0].Annots[0]
            print("  Link-Rechteck:", [round(float(v), 1) for v in a.Rect], "Ziel:", [str(x) for x in list(a.Dest)[1:]])
            import re as _re
            for i, pg in enumerate(po.pages):
                d = pg.Contents[len(pg.Contents) - 1].read_bytes().decode("latin-1")
                sizes = sorted(float(x) for x in _re.findall(r"([\d.]+) Tf", d))
                print(f"  S{i+1} Schriftgrößen Textebene: min {sizes[0]:.1f}, Median {sizes[len(sizes)//2]:.1f}, max {sizes[-1]:.1f} pt")
        if name == "born_digital":
            t2 = sh("pdftotext", "-f", "2", "-l", "2", out, "-")
            print("  S1 unverändert:", norm(sh("pdftotext", "-f", "1", "-l", "1", src, "-")) == norm(sh("pdftotext", "-f", "1", "-l", "1", out, "-")))
            print("  S2 'ECHTERTEXT' Anzahl:", t2.count("ECHTERTEXT"), "(Soll 3, keine Doppelungen)")
        # Gliederung
        a, b = outline(pikepdf.open(src)), outline(pikepdf.open(out))
        print("  Gliederung erhalten:", a == b, b[:5])
        ok_all &= a == b
        # Optik: Rendern Eingabe vs. Ausgabe
        if suffix == "_OCR":
            os.makedirs("/tmp/vr", exist_ok=True)
            sh("pdftoppm", "-scale-to", "500", "-gray", src, "/tmp/vr/a"); sh("pdftoppm", "-scale-to", "500", "-gray", out, "/tmp/vr/b")
            diffs = []
            for f in sorted(os.listdir("/tmp/vr")):
                if f.startswith("a-"):
                    ia = Image.open("/tmp/vr/" + f); ib = Image.open("/tmp/vr/b-" + f[2:])
                    diffs.append(round(ImageStat.Stat(ImageChops.difference(ia, ib)).mean[0], 3) if ia.size == ib.size else "Größe!")
            for f in os.listdir("/tmp/vr"): os.remove("/tmp/vr/" + f)
            print("  Optische Abweichung je Seite (0 = identisch):", diffs)
            ok_all &= all(isinstance(d, float) and d < (3.0 if name == 'giant_page' else 0.5) for d in diffs)   # skalierte Seiten: nur Abtastunterschiede
print("\nGESAMT:", "OK" if ok_all else "PROBLEME")
