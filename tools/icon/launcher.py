"""Значок приложения «Кольцо» («Графит», этап 22, выбор Дмитрия 04.12): пересобрать значки Android и iPhone.

Запуск: python3 tools/icon/launcher.py (нужны cairosvg и Pillow: pip install cairosvg pillow).
Пишет app/src/main/res/drawable/ic_launcher_{background,foreground,monochrome}.xml:
фон — графит, сверху — серое кольцо-дорожка, салатовая дуга прогресса от верха по часовой и точка в центре
(как кольцо ранга на «Пути»). Для iPhone — iosApp/iosApp/Assets.xcassets/AppIcon.appiconset: тот же рисунок
1024×1024 (середина 72×72 холста Android — то, что видно в маске значка), обычный, тёмный и «тонированный» (iOS 18).
"""
import io
import json
import math
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
RES = ROOT / 'app/src/main/res/drawable'
IOS = ROOT / 'iosApp/iosApp/Assets.xcassets'

GRAPHITE, TRACK, LIME = '#16181B', '#33373D', '#C6F36B'

# Рисунок из макета (поле 24 × 24: кольцо r 8, толщина 3, дуга до точки (19.6, 14.5), точка r 2.4) — в центре
# холста 108 × 108, на 2/3 видимой части (72): масштаб 72 × 0.66 / 24.
K = 72 * 0.66 / 24
C = 54.0
R = 8 * K
STROKE = 3 * K
DOT = 2.4 * K
ARC_END = math.degrees(math.atan2(19.6 - 12, -(14.5 - 12)))  # угол от верха по часовой, ≈ 108°


def f(v: float) -> str:
    return f'{v:.2f}'.rstrip('0').rstrip('.')


def ring() -> str:
    """Окружность двумя дугами (в pathData нет circle)."""
    return f'M{f(C)},{f(C - R)} A{f(R)},{f(R)} 0 1,1 {f(C)},{f(C + R)} A{f(R)},{f(R)} 0 1,1 {f(C)},{f(C - R)}'


def arc() -> str:
    a = math.radians(ARC_END)
    x, y = C + R * math.sin(a), C - R * math.cos(a)
    large = 1 if ARC_END > 180 else 0
    return f'M{f(C)},{f(C - R)} A{f(R)},{f(R)} 0 {large},1 {f(x)},{f(y)}'


def dot() -> str:
    return f'M{f(C - DOT)},{f(C)} A{f(DOT)},{f(DOT)} 0 1,1 {f(C + DOT)},{f(C)} A{f(DOT)},{f(DOT)} 0 1,1 {f(C - DOT)},{f(C)} Z'


HEAD = '''<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">'''


def argb(hex_rgb: str, alpha: str = 'FF') -> str:
    return '#' + alpha + hex_rgb.lstrip('#').upper()


def background() -> str:
    return f'''<?xml version="1.0" encoding="utf-8"?>
<!-- Значок «Кольцо», фон: графит. Собран tools/icon/launcher.py. -->
{HEAD}
    <path
        android:fillColor="{argb(GRAPHITE)}"
        android:pathData="M0,0 H108 V108 H0 Z" />
</vector>
'''


def foreground(track: str, accent: str, comment: str) -> str:
    return f'''<?xml version="1.0" encoding="utf-8"?>
<!--
  {comment}
  Кольцо-дорожка, дуга прогресса от верха по часовой и точка в центре — внутри безопасной зоны адаптивной
  иконки (круг 66 в центре 108×108). Собран tools/icon/launcher.py.
-->
{HEAD}
    <path
        android:fillColor="#00000000"
        android:strokeColor="{track}"
        android:strokeWidth="{f(STROKE)}"
        android:pathData="{ring()}" />
    <path
        android:fillColor="#00000000"
        android:strokeColor="{accent}"
        android:strokeWidth="{f(STROKE)}"
        android:strokeLineCap="round"
        android:pathData="{arc()}" />
    <path
        android:fillColor="{accent}"
        android:pathData="{dot()}" />
</vector>
'''


def ios_svg(bg: str | None, track: str, accent: str) -> str:
    """Значок iPhone: тот же рисунок, видимая середина холста 108×108 (18…90)."""
    sheet = '' if bg is None else f'<rect x="0" y="0" width="108" height="108" fill="{bg}"/>'
    return (f'<svg xmlns="http://www.w3.org/2000/svg" width="1024" height="1024" viewBox="18 18 72 72">{sheet}'
            f'<path d="{ring()}" stroke="{track}" stroke-width="{f(STROKE)}" fill="none"/>'
            f'<path d="{arc()}" stroke="{accent}" stroke-width="{f(STROKE)}" stroke-linecap="round" fill="none"/>'
            f'<path d="{dot()}" fill="{accent}"/>'
            f'</svg>')


def ios() -> None:
    import cairosvg
    from PIL import Image

    out = IOS / 'AppIcon.appiconset'
    out.mkdir(parents=True, exist_ok=True)
    # Обычный и тёмный — один графит (значок и так тёмный); App Store не принимает альфа-канал у обычного.
    # «Тонированный» — серые кольцо и точка на прозрачном, цвет даёт система.
    variants = {
        'icon-1024.png': (ios_svg(GRAPHITE, TRACK, LIME), 'RGB'),
        'icon-1024-dark.png': (ios_svg('#0E0F11', '#2A2D33', LIME), 'RGB'),
        'icon-1024-tinted.png': (ios_svg(None, '#5A5A5A', '#FFFFFF'), 'LA'),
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
        foreground(argb(TRACK), argb(LIME), 'Значок «Кольцо»: салатовая дуга прогресса на сером кольце.'), encoding='utf-8')
    (RES / 'ic_launcher_monochrome.xml').write_text(
        foreground('#4DFFFFFF', '#FFFFFFFF', 'Одноцветный значок для тематических значков Android 13+: то же кольцо.'),
        encoding='utf-8')
    ios()
    print('Готово:', ', '.join(f'ic_launcher_{n}.xml' for n in ('background', 'foreground', 'monochrome')),
          '+ iosApp/iosApp/Assets.xcassets/AppIcon.appiconset')
