import sys, pikepdf
src, dst = sys.argv[1], sys.argv[2]
pdf = pikepdf.open(src)
for page in pdf.pages:
    c = page.obj.get("/Contents")
    if isinstance(c, pikepdf.Array) and len(c) > 0:
        last = c[len(c) - 1]
        data = last.read_bytes().replace(b"3 Tr", b"0 Tr 1 0 0 rg", 1)
        last.write(data)
pdf.save(dst)
