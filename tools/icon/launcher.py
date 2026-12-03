"""Значок приложения «Тетрадь» (0.9.1): пересобрать значки Android и iPhone из шрифта Caveat.

Запуск: python3 tools/icon/launcher.py (нужны fonttools и cairosvg: pip install fonttools cairosvg).
Пишет app/src/main/res/drawable/ic_launcher_{background,foreground,monochrome}.xml:
фон — бумага в клетку с красными полями, сверху — ₽ «от руки» (глиф Caveat Bold) с волнистой чертой пером.
Для iPhone — iosApp/iosApp/Assets.xcassets/AppIcon.appiconset: тот же рисунок 1024×1024 (середина 72×72 холста
Android — то, что видно в маске значка), обычный, тёмный и «тонированный» (iOS 18).
"""
import io
import json
from pathlib import Path

from fontTools.pens.boundsPen import BoundsPen
from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.pens.transformPen import TransformPen
from fontTools.ttLib import TTFont

ROOT = Path(__file__).resolve().parents[2]
FONT = ROOT / 'ui/src/androidMain/res/font/caveat_bold.ttf'
RES = ROOT / 'app/src/main/res/drawable'
IOS = ROOT / 'iosApp/iosApp/Assets.xcassets'

PAPER, GRID, MARGIN, INK = '#FFFCFCFA', '#FFC9D7EE', '#FFE58F8F', '#FF1D3C8F'


def glyph(ch: str, height: float, cx: float, cy: float) -> str:
    """Контур буквы шрифта: высота [height], центр рамки в (cx, cy); y — вниз, как в pathData."""
    font = TTFont(FONT)
    glyphs = font.getGlyphSet()
    g = glyphs[font.getBestCmap()[ord(ch)]]
    bounds = BoundsPen(glyphs)
    g.draw(bounds)
    x0, y0, x1, y1 = bounds.bounds
    s = height / (y1 - y0)
    pen = SVGPathPen(glyphs, ntos=lambda v: f'{v:.2f}'.rstrip('0').rstrip('.'))
    g.draw(TransformPen(pen, (s, 0, 0, -s, cx - (x0 + x1) / 2 * s, cy + (y0 + y1) / 2 * s)))
    return pen.getCommands()


def wave(x0: float, x1: float, y: float, amp: float = 1.6) -> str:
    """Волнистая черта пером — как под суммой в карточке операции."""
    w = x1 - x0
    return (f'M{x0:g},{y:g} C{x0 + w * 0.2:g},{y - amp:g} {x0 + w * 0.35:g},{y + amp:g} {x0 + w * 0.55:g},{y:g} '
            f'S{x0 + w * 0.85:g},{y - amp * 0.8:g} {x1:g},{y - amp * 0.3:g}')


HEAD = '''<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">'''


def background() -> str:
    grid = ' '.join(f'M{k * 9},0 V108 M0,{k * 9} H108' for k in range(1, 12))
    return f'''<?xml version="1.0" encoding="utf-8"?>
<!--
  Значок «Тетрадь», фон: бумага в клетку (клетка 9 из 108 — в маске видно 8 клеток) и красные поля слева.
  Клетка и поля чуть темнее, чем в приложении: на маленьком значке иначе не видно. Собран tools/icon/launcher.py.
-->
{HEAD}
    <path
        android:fillColor="{PAPER}"
        android:pathData="M0,0 H108 V108 H0 Z" />
    <path
        android:strokeColor="{GRID}"
        android:strokeWidth="0.7"
        android:pathData="{grid}" />
    <path
        android:strokeColor="{MARGIN}"
        android:strokeWidth="1.6"
        android:pathData="M31.5,0 V108" />
</vector>
'''


def foreground(color: str, comment: str) -> str:
    return f'''<?xml version="1.0" encoding="utf-8"?>
<!--
  {comment}
  ₽ — глиф шрифта Caveat Bold (OFL, как заголовки «от руки»), под ним волнистая черта пером, как под суммой
  в карточке операции. Всё внутри безопасной зоны адаптивной иконки (круг 66 в центре 108×108).
  Собран tools/icon/launcher.py.
-->
{HEAD}
    <path
        android:fillColor="{color}"
        android:pathData="{glyph('₽', 44, 56.5, 50)}" />
    <path
        android:fillColor="#00000000"
        android:strokeColor="{color}"
        android:strokeWidth="3.2"
        android:strokeLineCap="round"
        android:pathData="{wave(38.5, 75.5, 78.5)}" />
</vector>
'''


def ios_svg(paper: str | None, grid: str, margin: str, ink: str) -> str:
    """Значок iPhone: та же бумага и ₽, что у Android, — видимая середина холста 108×108 (18…90)."""
    lines = ' '.join(f'M{k * 9},0 V108 M0,{k * 9} H108' for k in range(1, 12))
    sheet = '' if paper is None else (
        f'<rect x="0" y="0" width="108" height="108" fill="{paper}"/>'
        f'<path d="{lines}" stroke="{grid}" stroke-width="0.7" fill="none"/>'
        f'<path d="M31.5,0 V108" stroke="{margin}" stroke-width="1.6" fill="none"/>')
    return (f'<svg xmlns="http://www.w3.org/2000/svg" width="1024" height="1024" viewBox="18 18 72 72">{sheet}'
            f'<path d="{glyph("₽", 44, 56.5, 50)}" fill="{ink}"/>'
            f'<path d="{wave(38.5, 75.5, 78.5)}" stroke="{ink}" stroke-width="3.2" stroke-linecap="round" fill="none"/>'
            f'</svg>')


def ios() -> None:
    import cairosvg
    from PIL import Image

    out = IOS / 'AppIcon.appiconset'
    out.mkdir(parents=True, exist_ok=True)
    # Обычный — непрозрачный (App Store не принимает альфа-канал); тёмный — бумага тёмной темы приложения
    # (клетка и поля чуть светлее, чтобы были видны); «тонированный» — серый ₽ на прозрачном, цвет даёт система.
    variants = {
        'icon-1024.png': (ios_svg('#FCFCFA', '#C9D7EE', '#E58F8F', '#1D3C8F'), 'RGB'),
        'icon-1024-dark.png': (ios_svg('#13161D', '#2A3344', '#7A3A40', '#8FB0FF'), 'RGB'),
        'icon-1024-tinted.png': (ios_svg(None, '', '', '#FFFFFF'), 'LA'),
    }
    for name, (svg, mode) in variants.items():
        png = Image.open(io.BytesIO(cairosvg.svg2png(bytestring=svg.encode()))).convert('RGBA')
        if mode == 'RGB':
            flat = Image.new('RGB', png.size, (0, 0, 0))
            flat.paste(png, mask=png.getchannel('A'))
            png = flat
        else:
            png = png.convert('LA')
        png.save(out / name, optimize=True)
    image = {'idiom': 'universal', 'platform': 'ios', 'size': '1024x1024'}
    contents = {
        'images': [
            {**image, 'filename': 'icon-1024.png'},
            {**image, 'filename': 'icon-1024-dark.png',
             'appearances': [{'appearance': 'luminosity', 'value': 'dark'}]},
            {**image, 'filename': 'icon-1024-tinted.png',
             'appearances': [{'appearance': 'luminosity', 'value': 'tinted'}]},
        ],
        'info': {'author': 'xcode', 'version': 1},
    }
    (out / 'Contents.json').write_text(json.dumps(contents, indent=2, ensure_ascii=False) + '\n', encoding='utf-8')
    (IOS / 'Contents.json').write_text(json.dumps({'info': {'author': 'xcode', 'version': 1}}, indent=2) + '\n',
                                       encoding='utf-8')


if __name__ == '__main__':
    (RES / 'ic_launcher_background.xml').write_text(background(), encoding='utf-8')
    (RES / 'ic_launcher_foreground.xml').write_text(
        foreground(INK, 'Значок «Тетрадь»: ₽, написанный синими чернилами, и подчёркивание.'), encoding='utf-8')
    (RES / 'ic_launcher_monochrome.xml').write_text(
        foreground('#FFFFFFFF', 'Одноцветный значок для тематических значков Android 13+: тот же ₽ с подчёркиванием.'),
        encoding='utf-8')
    ios()
    print('Готово:', ', '.join(f'ic_launcher_{n}.xml' for n in ('background', 'foreground', 'monochrome')),
          '+ iosApp/iosApp/Assets.xcassets/AppIcon.appiconset')
