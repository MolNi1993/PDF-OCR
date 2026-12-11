"""Erzeugt Test-PDFs mit frei erfundenen Texten (simulierte Scans, schlechtes Alt-OCR, Drehungen, Gliederung)."""
import io, json, os, random, sys, textwrap
from PIL import Image, ImageDraw, ImageFont, ImageFilter
import img2pdf, pikepdf
from reportlab.pdfgen import canvas
from reportlab.lib.utils import ImageReader

OUT = sys.argv[1]
os.makedirs(OUT, exist_ok=True)
random.seed(7)
DPI = 300
A4 = (2480, 3508)
FONTS = {
    "serif": "/usr/share/fonts/truetype/dejavu/DejaVuSerif.ttf",
    "sans": "/usr/share/fonts/truetype/liberation2/LiberationSans-Regular.ttf",
    "times": "/usr/share/fonts/truetype/liberation2/LiberationSerif-Regular.ttf",
}

DE = ["Die Stadt hat im vergangenen Jahr beschlossen, das alte Museum am Marktplatz zu renovieren. Die Arbeiten begannen im Frühjahr und sollen bis zum Herbst abgeschlossen sein.",
      "Während der Bauzeit wird die Ausstellung in einem provisorischen Gebäude neben dem Stadtpark gezeigt. Für Rückfragen steht der Besucherdienst montags bis freitags von 9 bis 17 Uhr zur Verfügung.",
      "Bitte beachten Sie, dass größere Gruppen sich vorher anmelden müssen. Die Öffnungszeiten der Bibliothek ändern sich ab dem 3. März."]
FR = ["La ville a décidé de rénover l'ancien musée situé sur la place du marché. Les travaux ont commencé au printemps et devraient être achevés à l'automne.",
      "Pendant ce temps, l'exposition sera présentée dans un bâtiment provisoire à côté du parc municipal. Pour toute question, le service des visiteurs est joignable du lundi au vendredi.",
      "Veuillez noter que les groupes plus importants doivent s'inscrire à l'avance. Les horaires de la bibliothèque changeront à partir du 3 mars."]
IT = ["Il comune ha deciso l'anno scorso di restaurare il vecchio museo in piazza del mercato. I lavori sono iniziati in primavera e dovrebbero terminare in autunno.",
      "Per informazioni il servizio visitatori è raggiungibile dal lunedì al venerdì dalle 9 alle 17. I gruppi più numerosi devono prenotare in anticipo."]
EN = ["The city council decided to renovate the old museum on the market square. Work began in spring and should be finished by autumn."]


def render_page(paras, font="serif", size_pt=11, heading=None, two_col=False, size=A4, margin=230):
    W, H = size
    im = Image.new("L", (W, H), 255)
    d = ImageDraw.Draw(im)
    px = int(size_pt * DPI / 72)
    f = ImageFont.truetype(FONTS[font], px)
    fh = ImageFont.truetype(FONTS[font].replace("Regular", "Bold").replace("DejaVuSerif.ttf", "DejaVuSerif-Bold.ttf"), int(px * 1.5))
    y = margin
    lines_gt = []
    if heading:
        d.text((margin, y), heading, font=fh, fill=0)
        lines_gt.append(heading)
        y += int(px * 2.6)
    cols = [(margin, W - margin)] if not two_col else [(margin, W // 2 - 60), (W // 2 + 60, W - margin)]
    lh = int(px * 1.45)
    y0 = y
    per_col = (len(paras) + len(cols) - 1) // len(cols)
    for ci, (x0, x1) in enumerate(cols):
        y = y0
        for para in paras[ci * per_col:(ci + 1) * per_col]:
            words = para.split()
            line = ""
            for w in words:
                t = (line + " " + w).strip()
                if d.textlength(t, font=f) > (x1 - x0):
                    d.text((x0, y), line, font=f, fill=0); lines_gt.append(line); y += lh; line = w
                else:
                    line = t
            if line:
                d.text((x0, y), line, font=f, fill=0); lines_gt.append(line); y += lh
            y += int(lh * 0.6)
    return im, lines_gt


def scanify(im, angle=0.35, noise=10, blur=0.6, uneven=False, contrast=1.0):
    im = im.rotate(angle, resample=Image.BICUBIC, fillcolor=255)
    if blur:
        im = im.filter(ImageFilter.GaussianBlur(blur))
    W, H = im.size
    px = im.load()
    # Papierton + Rauschen (schnell über Zufallsbild)
    noise_img = Image.effect_noise((W, H), noise).point(lambda v: v - 128)
    if uneven:
        grad = Image.linear_gradient("L").resize((W, H)).rotate(35, expand=False, fillcolor=0)
        grad = grad.point(lambda v: int(v * 0.55))
        base = Image.eval(im, lambda v: int(255 - (255 - v) * contrast))
        im = Image.composite(Image.new("L", (W, H), 90), base, grad.point(lambda v: int(v * 0.7)))
        im = Image.blend(im, Image.eval(base, lambda v: v), 0.0)
        # Schatten dunkler machen
        im = Image.composite(Image.eval(im, lambda v: int(v * 0.72)), im, grad)
    im = Image.eval(im, lambda v: max(0, min(255, int(v * 0.96 + 6))))
    im = Image.fromarray if False else im
    return im


def to_jpeg(im, q=78):
    b = io.BytesIO(); im.save(b, "JPEG", quality=q, dpi=(DPI, DPI)); return b.getvalue()


def scan_pdf(pages_jpg):
    layout = img2pdf.get_fixed_dpi_layout_fun((DPI, DPI))
    return img2pdf.convert(pages_jpg, layout_fun=layout)


gt = {}
# 1) Scan mit Gliederung
p1, g1 = render_page(DE, "serif", 11, heading="Kapitel 1 – Renovierung des Museums")
p2, g2 = render_page(FR, "times", 11, heading="Chapitre 2 – Rénovation du musée")
p3, g3 = render_page(IT + EN + DE[:1], "sans", 10, heading="Kapitel 3 – Zweispaltig", two_col=True)
pages = [scanify(p, a) for p, a in [(p1, 0.3), (p2, -0.4), (p3, 0.2)]]
data = scan_pdf([to_jpeg(p) for p in pages])
pdf = pikepdf.open(io.BytesIO(data))
with pdf.open_outline() as ol:
    k1 = pikepdf.OutlineItem("Kapitel 1 – Deutsch", 0)
    k2 = pikepdf.OutlineItem("Chapitre 2 – Français", 1)
    k2.children.append(pikepdf.OutlineItem("Abschnitt 2.1 – Unterpunkt", 1))
    k3 = pikepdf.OutlineItem("Kapitel 3 – Lëtzebuergesch & English", 2)
    ol.root.extend([k1, k2, k3])
pdf.docinfo["/Title"] = "Testscan Museum"
pdf.save(os.path.join(OUT, "scan_de_fr.pdf"))
gt["scan_de_fr"] = [g1, g2, g3]

# 2) Schlechtes Alt-OCR in verschiedenen Varianten
img_a, ga = render_page(DE[:2], "serif", 12, heading="Alte OCR-Ebene")
img_b, gb = render_page(FR[:2], "times", 12, heading="Texte caché sous l'image")
img_c, gc = render_page(IT, "sans", 12, heading="Formular-Ebene")
img_d, gd = render_page(EN + DE[2:], "serif", 12, heading="Transparent text layer")
scans = [scanify(x) for x in (img_a, img_b, img_c, img_d)]
buf = io.BytesIO()
W, H = 595.28, 841.89
c = canvas.Canvas(buf, pagesize=(W, H))
# Seite 1: Bild + unsichtbarer Mülltext (Tr 3)
c.drawImage(ImageReader(io.BytesIO(to_jpeg(scans[0]))), 0, 0, W, H)
t = c.beginText(); t.setTextRenderMode(3); t.setFont("Helvetica", 14)
for i in range(25):
    t.setTextOrigin(60, 780 - i * 28); t.textLine("QXJZGARBAGE Mtlleimer 0crfehIer zzz %d" % i)
c.drawText(t); c.showPage()
# Seite 2: sichtbarer Text UNTER dem Vollbild
t = c.beginText(); t.setFont("Helvetica", 12)
for i in range(20):
    t.setTextOrigin(60, 780 - i * 30); t.textLine("VERDECKTALT unter dem Bild %d" % i)
c.drawText(t)
c.drawImage(ImageReader(io.BytesIO(to_jpeg(scans[1]))), 0, 0, W, H); c.showPage()
# Seite 3: unsichtbarer Text in einem Formular-XObject
c.beginForm("ocrform")
t = c.beginText(); t.setTextRenderMode(3); t.setFont("Helvetica", 14)
for i in range(20):
    t.setTextOrigin(60, 780 - i * 30); t.textLine("FORMMUELL schlechtes OCR %d" % i)
c.drawText(t); c.endForm()
c.drawImage(ImageReader(io.BytesIO(to_jpeg(scans[2]))), 0, 0, W, H)
c.doForm("ocrform"); c.showPage()
# Seite 4: vollständig transparenter Text (Fülldeckkraft 0)
c.drawImage(ImageReader(io.BytesIO(to_jpeg(scans[3]))), 0, 0, W, H)
c.saveState(); c.setFillAlpha(0)
t = c.beginText(); t.setFont("Helvetica", 14)
for i in range(20):
    t.setTextOrigin(60, 780 - i * 30); t.textLine("TRANSPARENTMUELL %d" % i)
c.drawText(t); c.restoreState(); c.showPage()
c.save()
pdf = pikepdf.open(io.BytesIO(buf.getvalue()))
# alter (verwaister) Strukturbaum
st = pdf.make_indirect(pikepdf.Dictionary(Type=pikepdf.Name.StructTreeRoot, K=pikepdf.Array()))
pdf.Root.StructTreeRoot = st
pdf.Root.MarkInfo = pikepdf.Dictionary(Marked=True)
with pdf.open_outline() as ol:
    ol.root.append(pikepdf.OutlineItem("Alte OCR", 0))
    ol.root.append(pikepdf.OutlineItem("Transparent", 3))
pdf.save(os.path.join(OUT, "bad_ocr.pdf"))
gt["bad_ocr"] = [ga, gb, gc, gd]
gt["bad_ocr_garbage"] = ["QXJZGARBAGE", "VERDECKTALT", "FORMMUELL", "TRANSPARENTMUELL", "Mtlleimer"]

# 3) Digital erzeugte PDF (echter Text) + eingebetteter Scanausschnitt
snippet, gs_ = render_page(FR[:1] + DE[:1], "times", 12, size=(2000, 900), margin=60)
snippet = scanify(snippet, 0.2)
buf = io.BytesIO()
c = canvas.Canvas(buf, pagesize=(W, H))
c.setFont("Helvetica", 12)
y = 790
for line in textwrap.wrap(" ".join(DE), 85):
    c.drawString(60, y, line); y -= 16
c.showPage()
c.setFont("Helvetica-Bold", 16); c.drawString(60, 790, "ECHTERTEXT Ueberschrift der Seite")
c.setFont("Helvetica", 11); c.drawString(60, 770, "ECHTERTEXT Unter dem Bild folgt ein eingescannter Ausschnitt.")
c.drawImage(ImageReader(io.BytesIO(to_jpeg(snippet))), 60, 380, 475, 214)
c.setFont("Helvetica", 11); c.drawString(60, 350, "ECHTERTEXT Fusszeile unter dem Bild.")
c.showPage()
c.showPage()  # leere Seite
c.save()
pdf = pikepdf.open(io.BytesIO(buf.getvalue()))
with pdf.open_outline() as ol:
    ol.root.append(pikepdf.OutlineItem("Digitaler Text", 0))
    ol.root.append(pikepdf.OutlineItem("Mit Scanausschnitt", 1))
pdf.save(os.path.join(OUT, "born_digital.pdf"))
gt["born_digital"] = [[], gs_, []]

# 4) Drehungen und CropBox-Versatz
q1, h1 = render_page(DE[:2], "serif", 12, heading="Gedrehte Seite (Rotate 90)")
q2, h2 = render_page(FR[:2], "times", 12, heading="Seite steht auf dem Kopf")
q3, h3 = render_page(IT, "sans", 12, heading="Seitlich eingescannt")
q4, h4 = render_page(DE[2:] + EN, "serif", 12, heading="CropBox mit Versatz und Rotate 270")
s1 = scanify(q1).rotate(90, expand=True)     # gespeichert quer, Anzeige über /Rotate 90 aufrecht
s2 = scanify(q2).rotate(180)                  # Inhalt kopfüber, kein /Rotate
s3 = scanify(q3).rotate(-90, expand=True)     # Inhalt seitlich, Seite quer
s4 = scanify(q4).rotate(-90, expand=True)     # für /Rotate 270
data = scan_pdf([to_jpeg(x) for x in (s1, s2, s3, s4)])
pdf = pikepdf.open(io.BytesIO(data))
pdf.pages[0].Rotate = 90
p4 = pdf.pages[3]
mb = [float(v) for v in p4.MediaBox]
# MediaBox vergrößern + Inhalt verschieben, CropBox auf den Inhalt setzen
dx, dy = 40, 30
p4.MediaBox = pikepdf.Array([0, 0, mb[2] + 2 * dx, mb[3] + 2 * dy])
p4.CropBox = pikepdf.Array([dx, dy, dx + mb[2], dy + mb[3]])
content = b"q 1 0 0 1 %d %d cm\n" % (dx, dy) + p4.Contents.read_bytes() + b"\nQ"
p4.Contents = pdf.make_stream(content)
p4.Rotate = 270
with pdf.open_outline() as ol:
    for i, tt in enumerate(["Rotate 90", "Kopfüber", "Seitlich", "CropBox"]):
        ol.root.append(pikepdf.OutlineItem(tt, i))
pdf.save(os.path.join(OUT, "rotated.pdf"))
gt["rotated"] = [h1, h2, h3, h4]

# 5) Verschlüsselt (nur Besitzerkennwort)
e1, ge = render_page(DE[:1] + FR[:1], "serif", 12, heading="Geschützte Datei")
data = scan_pdf([to_jpeg(scanify(e1))])
pdf = pikepdf.open(io.BytesIO(data))
pdf.save(os.path.join(OUT, "encrypted_owner.pdf"), encryption=pikepdf.Encryption(owner="geheim", user="", R=6,
         allow=pikepdf.Permissions(extract=False, modify_other=False)))
gt["encrypted_owner"] = [ge]

# 6) Ungleichmäßig beleuchteter, kontrastarmer "Handyscan"
u1, gu = render_page(DE[:2] + FR[:1], "times", 11, heading="Ungleichmäßige Beleuchtung")
u = scanify(u1, angle=0.8, noise=18, blur=1.0, uneven=True, contrast=0.75)
data = scan_pdf([to_jpeg(u, 70)])
open(os.path.join(OUT, "photo_uneven.pdf"), "wb").write(data)
gt["photo_uneven"] = [gu]

# 7) Übergroße Seiten (JPEG→PDF-Konverter mit 72 dpi): Seite 1 JPEG mit 300-dpi-Angabe, Seite 2 ohne dpi-Angabe
g1, gg1 = render_page(DE[:2] + FR[:1], "serif", 11, heading="Übergroße Seite mit dpi-Angabe")
g2, gg2 = render_page(IT + EN, "times", 11, heading="Übergroße Seite ohne dpi-Angabe")
j1 = to_jpeg(scanify(g1))
b2 = io.BytesIO(); scanify(g2).save(b2, "JPEG", quality=80)   # ohne dpi → JFIF-Dichte 1:1 ohne Einheit
data = img2pdf.convert([j1, b2.getvalue()], layout_fun=img2pdf.get_fixed_dpi_layout_fun((72, 72)))
pdf = pikepdf.open(io.BytesIO(data))
p1, p2 = pdf.pages[0], pdf.pages[1]
with pdf.open_outline() as ol:
    ol.root.append(pikepdf.OutlineItem("Seite 1 oben", 0))
    ol.root.append(pikepdf.OutlineItem("Seite 2 Mitte", pikepdf.Array([p2.obj, pikepdf.Name.XYZ, 100, 1750, 0])))
link = pikepdf.Dictionary(Type=pikepdf.Name.Annot, Subtype=pikepdf.Name.Link, Rect=[200, 200, 800, 300], Border=[0, 0, 0],
                          Dest=pikepdf.Array([p2.obj, pikepdf.Name.XYZ, 0, 2000, 0]))
p1.obj.Annots = pdf.make_indirect(pikepdf.Array([pdf.make_indirect(link)]))
pdf.save(os.path.join(OUT, "giant_page.pdf"))
gt["giant_page"] = [gg1, gg2]

json.dump(gt, open(os.path.join(OUT, "ground_truth.json"), "w"), ensure_ascii=False, indent=1)
print("ok", sorted(os.listdir(OUT)))
