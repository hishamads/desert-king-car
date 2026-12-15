"""Draws the digits of the contour lines' numbers into libs/drape_frontend/contour_glyphs.inc.
High half of each byte: the glyph. Low half: the glyph with its halo. Run by hand, after a change only."""
import sys
from PIL import Image, ImageDraw, ImageFont, ImageFilter
font = ImageFont.truetype('data/fonts/01_dejavusans.ttf', 22)
H, PAD = 30, 3
cols, meta = [], []
for ch in '0123456789-م':
    w = round(font.getlength(ch))
    im = Image.new('L', ((w + 2 * PAD) * 4, H * 4))
    big = font.font_variant(size=22 * 4)
    ImageDraw.Draw(im).text((PAD * 4, 23 * 4), ch, 255, big, anchor='ls', stroke_width=2)
    halo = im.filter(ImageFilter.MaxFilter(17)).filter(ImageFilter.GaussianBlur(3))
    size = (w + 2 * PAD, H)
    cols.append((im.resize(size, Image.BOX), halo.resize(size, Image.BOX)))
    meta.append((size[0], w))
total = sum(m[0] for m in meta)
assert total <= 256, total
out = [f'// Made by tools/car/contour_glyphs.py from DejaVu Sans.\nint constexpr kGlyphHeight = {H};\nint constexpr kGlyphPad = {PAD};\n'
       f'int constexpr kGlyphsWidth = {total};\n// Width of the picture of each of «0123456789-م».\nint constexpr kGlyphWidths[] = {{{", ".join(str(m[0]) for m in meta)}}};\n'
       'uint8_t constexpr kGlyphs[] = {']
sheet = Image.new('L', (total, H)); halo = Image.new('L', (total, H)); x = 0
for a, b in cols:
    sheet.paste(a, (x, 0)); halo.paste(b, (x, 0)); x += a.width
d, h = sheet.tobytes(), halo.tobytes()
v = [(p >> 4) << 4 | (q >> 4) for p, q in zip(d, h)]
for i in range(0, len(v), 32):
    out.append('    ' + ','.join(map(str, v[i:i + 32])) + ',')
out.append('};\n')
open('libs/drape_frontend/contour_glyphs.inc', 'w', encoding='utf-8').write('\n'.join(out))
if len(sys.argv) > 1:
    Image.composite(Image.new('L', sheet.size, 255), Image.new('L', sheet.size, 90), sheet).save(sys.argv[1])
