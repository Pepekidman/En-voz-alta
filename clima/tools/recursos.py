"""Genera los iconos, fondos y diseños del widget. Uso: python3 clima/tools/recursos.py"""
import math
from pathlib import Path

R = Path(__file__).resolve().parent.parent / 'app/src/main/res'
NS = 'xmlns:android="http://schemas.android.com/apk/res/android"'


def write(path, text):
    p = R / path
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(text)


# ---------- dibujo vectorial ----------
def vec(body, s):
    return (f'<vector {NS}\n    xmlns:aapt="http://schemas.android.com/aapt"\n'
            f'    android:width="{s}dp" android:height="{s}dp"\n'
            f'    android:viewportWidth="{s}" android:viewportHeight="{s}">\n{body}</vector>\n')


def grad(d, c1, c2, y1, y2):
    return (f'    <path android:pathData="{d}">\n        <aapt:attr name="android:fillColor">\n'
            f'            <gradient android:type="linear" android:startX="0" android:startY="{y1:g}" android:endX="0" '
            f'android:endY="{y2:g}" android:startColor="{c1}" android:endColor="{c2}" />\n'
            f'        </aapt:attr>\n    </path>\n')


def line(d, c, w):
    return (f'    <path android:pathData="{d}" android:strokeColor="{c}" android:strokeWidth="{w}" '
            f'android:strokeLineCap="round" android:strokeLineJoin="round" />\n')


def circ(x, y, r):
    return f'M{x-r:g},{y:g}a{r:g},{r:g} 0 1,0 {2*r:g},0a{r:g},{r:g} 0 1,0 {-2*r:g},0z'


def sun(x, y, r):
    rays = ''
    for i in range(8):
        c, s = math.cos(i * math.pi / 4), math.sin(i * math.pi / 4)
        rays += f'M{x+c*r*1.4:.2f},{y+s*r*1.4:.2f}L{x+c*r*1.75:.2f},{y+s*r*1.75:.2f}'
    return line(rays, '#FFFFC94D', round(r * .2, 2)) + grad(circ(x, y, r), '#FFFFE27A', '#FFFFAB2E', y - r, y + r)


def moon(x, y, r):
    d = (f'M{x+r*.25:.2f},{y-r:.2f}A{r:g},{r:g} 0 1,0 {x+r:.2f},{y+r*.25:.2f}'
         f'A{r*.8:.2f},{r*.8:.2f} 0 0,1 {x+r*.25:.2f},{y-r:.2f}z')
    return grad(d, '#FFFFF6D8', '#FFE6CF8E', y - r, y + r)


def cloud(dx=0, dy=0, colors=('#FFFFFFFF', '#FFD3E0F2'), s=1):
    p = lambda a, b: f'{dx+a*s:.2f},{dy+b*s:.2f}'
    r = lambda q: f'{q*s:.2f},{q*s:.2f}'
    d = f'M{p(18,48)}A{r(11)} 0 0,1 {p(17,26.2)}A{r(15)} 0 0,1 {p(45,22.5)}A{r(12.8)} 0 0,1 {p(46,48)}z'
    return grad(d, *colors, dy + 12 * s, dy + 48 * s)


DARK, STORM = ('#FFDCE6F4', '#FF9FB2CE'), ('#FFB9C6DC', '#FF7486A6')


def drops(pts, n):
    return line(''.join(f'M{x},{y}l{-n*.35:.2f},{n}' for x, y in pts), '#FF7CC8FF', 3)


def flakes(pts):
    d = ''
    for x, y in pts:
        for a in (math.pi / 2, math.pi / 6, -math.pi / 6):
            c, s = math.cos(a) * 3, math.sin(a) * 3
            d += f'M{x-c:.2f},{y-s:.2f}L{x+c:.2f},{y+s:.2f}'
    return line(d, '#FFFFFFFF', 1.5)


dark = cloud(0, -7, DARK)
shower = cloud(0, -3, DARK, .92) + drops([(21, 48), (31, 48), (41, 48)], 8)
ICONS = {
    'clear_day': sun(32, 32, 15.5),
    'clear_night': moon(31, 33, 19),
    'partly_day': sun(41, 23, 11) + cloud(-1, 10, s=.95),
    'partly_night': moon(42, 21, 12.5) + cloud(-1, 10, s=.95),
    'cloudy': cloud(17, 2, STORM, .72) + cloud(-1, 9, s=.95),
    'fog': cloud(0, -6) + line('M14,50H44M50,50H52M20,57H50', '#E6FFFFFF', 3),
    'drizzle': dark + drops([(23, 48), (33, 48), (43, 48)], 4),
    'rain': dark + drops([(21, 47), (31, 47), (41, 47), (49, 47)], 10),
    'showers_day': sun(43, 19, 9.5) + shower,
    'showers_night': moon(44, 16, 11) + shower,
    'sleet': dark + drops([(23, 47), (43, 47)], 8) + flakes([(32, 53)]),
    'snow': dark + flakes([(20, 49), (32, 54), (44, 49)]),
    'thunder': cloud(0, -7, STORM) + drops([(20, 47), (47, 47)], 8)
               + grad('M35,34L24,49H31L28,61L42,44H34.5L39,34z', '#FFFFE27A', '#FFFFAB2E', 34, 61),
}
for k, v in ICONS.items():
    write(f'drawable/ic_w_{k}.xml', vec(v, 64))

SUNLINE = 'M3,18H21M7,18A5,5 0 0,1 17,18M4,11L5.5,12.2M20,11L18.5,12.2'
GLYPHS = {
    'wind': 'M3,9H14A2.5,2.5 0 1,0 11.5,6.5M3,13H19A2.5,2.5 0 1,1 16.5,15.5M3,17H11A2,2 0 1,1 9,19',
    'humidity': 'M12,3.5C15,7.5 18,10.8 18,14.5A6,6 0 0,1 6,14.5C6,10.8 9,7.5 12,3.5z',
    'uv': circ(12, 12, 4) + 'M12,3V5M12,19V21M3,12H5M19,12H21M5.6,5.6L7,7M17,17L18.4,18.4M5.6,18.4L7,17M17,7L18.4,5.6',
    'pressure': 'M5.6,18.4A9,9 0 1,1 18.4,18.4M12,12L15.5,8.5',
    'umbrella': 'M3.5,12A8.5,8.5 0 0,1 20.5,12zM12,12V18A2,2 0 0,1 8,18M12,3.5V2.5',
    'sunrise': SUNLINE + 'M12,9V3M9,6L12,3L15,6',
    'sunset': SUNLINE + 'M12,3V9M9,6L12,9L15,6',
    'pin': 'M12,21C8,16.5 5.5,13.3 5.5,10A6.5,6.5 0 0,1 18.5,10C18.5,13.3 16,16.5 12,21z' + circ(12, 10, 2.3),
    'search': circ(10.5, 10.5, 6) + 'M15,15L20,20',
    'refresh': 'M19,12A7,7 0 1,1 16.9,7M17.2,3.2V7.2H13.2',
}
for k, d in GLYPHS.items():
    write(f'drawable/ic_{k}.xml', vec(line(d, '#FFFFFFFF', 1.8), 24))

# ---------- fondos del widget (mismos colores que Sky.kt) ----------
SKIES = {
    'clear_day': ('#1F6FD6', '#3A86D8'), 'clear_night': ('#0B1437', '#2B3A78'),
    'cloudy_day': ('#456A94', '#5F80A6'), 'cloudy_night': ('#161E36', '#3A4768'),
    'rain_day': ('#2D4A6E', '#54789E'), 'rain_night': ('#0F1A30', '#2B4163'),
    'snow_day': ('#4F7199', '#7593B4'), 'snow_night': ('#1C2949', '#4C6088'),
    'thunder': ('#1E1F45', '#514C86'),
}
for k, (a, b) in SKIES.items():
    write(f'drawable/bg_{k}.xml', f'<shape {NS}>\n    <corners android:radius="26dp" />\n'
          f'    <gradient android:angle="315" android:startColor="{a}" android:endColor="{b}" />\n</shape>\n')

# ---------- icono de la app ----------
GROUP = '    <group android:translateX="25" android:translateY="24" android:scaleX="0.92" android:scaleY="0.92">\n'
write('drawable/ic_launcher_bg.xml', vec(grad('M0,0h108v108h-108z', '#FF1B62CC', '#FF62B4F5', 0, 108), 108))
write('drawable/ic_launcher_fg.xml', vec(GROUP + ICONS['partly_day'] + '    </group>\n', 108))
write('drawable/ic_launcher_mono.xml', vec(GROUP + cloud(-1, 0) + '    </group>\n', 108))
write('mipmap-anydpi-v26/ic_launcher.xml', f'''<adaptive-icon {NS}>
    <background android:drawable="@drawable/ic_launcher_bg" />
    <foreground android:drawable="@drawable/ic_launcher_fg" />
    <monochrome android:drawable="@drawable/ic_launcher_mono" />
</adaptive-icon>
''')

# ---------- widget ----------
W0 = 'android:layout_width="0dp" android:layout_weight="1" android:layout_height="wrap_content"'
LIGHT, MED = 'android:fontFamily="sans-serif-light"', 'android:fontFamily="sans-serif-medium"'


def root(inner, orient='vertical', pad=14):
    return (f'<?xml version="1.0" encoding="utf-8"?>\n<LinearLayout {NS}\n    android:id="@android:id/background"\n'
            f'    android:layout_width="match_parent"\n    android:layout_height="match_parent"\n'
            f'    android:background="@drawable/bg_clear_day"\n    android:gravity="center_vertical"\n'
            f'    android:orientation="{orient}"\n    android:padding="{pad}dp">\n{inner}</LinearLayout>\n')


def tv(i, size, style, txt, extra=''):
    return f'<TextView style="@style/W.{style}" android:id="@+id/{i}" android:textSize="{size}sp" android:text="{txt}" {extra} />\n'


def iv(i, sz, src, extra=''):
    return (f'<ImageView android:id="@+id/{i}" android:layout_width="{sz}dp" android:layout_height="{sz}dp" '
            f'android:src="@drawable/ic_w_{src}" android:importantForAccessibility="no" {extra} />\n')


def box(inner, orient, size=W0, extra=''):
    return f'<LinearLayout {size} android:orientation="{orient}" {extra}>\n{inner}</LinearLayout>\n'


FULL = 'android:layout_width="match_parent" android:layout_height="wrap_content" android:gravity="center_vertical"'
WRAP = 'android:layout_width="wrap_content" android:layout_height="wrap_content"'
row = lambda inner, extra='': box(inner, 'horizontal', FULL, extra)
# FrameLayout y no Space/View: RemoteViews no admite esas clases en todas las versiones.
SPACER = '<FrameLayout android:layout_width="1dp" android:layout_height="0dp" android:layout_weight="1" />\n'
RULE = '<FrameLayout android:layout_width="match_parent" android:layout_height="1dp" android:background="#33FFFFFF" />\n'

PLACE, COND, RANGE = 'Tu ubicación', 'Parcialmente nublado', 'Máx 26° · Mín 16°'
HOURS = [('15 h', 'partly_day', '24°'), ('16 h', 'clear_day', '24°'), ('17 h', 'showers_day', '23°'),
         ('18 h', 'rain', '22°'), ('19 h', 'cloudy', '20°'), ('20 h', 'partly_night', '19°')]
DAYS = [('Mañana', 'clear_day', '', '27°  16°'), ('Jueves', 'rain', '80 %', '21°  15°'),
        ('Viernes', 'cloudy', '20 %', '23°  14°'), ('Sábado', 'clear_day', '', '26°  15°')]


def hours(icon):
    return row(''.join(box(
        tv(f'h{i}_t', 11, 'Soft', t) + iv(f'h{i}_i', icon, ic, 'android:layout_marginVertical="2dp"') + tv(f'h{i}_v', 13, 'Text', v, MED),
        'vertical', extra='android:gravity="center_horizontal"') for i, (t, ic, v) in enumerate(HOURS)))


def head(temp, icon):
    return row(box(tv('place', 13, 'Text', PLACE, MED) + tv('temp', temp, 'Text', '24°', LIGHT), 'vertical')
               + box(iv('icon', icon, 'partly_day') + tv('cond', 12, 'Text', COND, 'android:maxWidth="160dp"') + tv('range', 12, 'Soft', RANGE),
                     'vertical', WRAP, 'android:gravity="end"'))


write('layout/widget_strip.xml', root(
    iv('icon', 38, 'partly_day') + tv('temp', 28, 'Text', '24°', LIGHT + ' android:layout_marginStart="6dp"')
    + box(tv('place', 13, 'Text', PLACE, MED) + tv('range', 11, 'Soft', RANGE), 'vertical', extra='android:layout_marginStart="10dp"'),
    'horizontal', 10))
write('layout/widget_small.xml', root(
    tv('place', 12, 'Text', PLACE, MED)
    + row(box(tv('temp', 36, 'Text', '24°', LIGHT), 'vertical') + iv('icon', 38, 'partly_day'))
    + tv('cond', 12, 'Text', COND) + tv('range', 11, 'Soft', RANGE), pad=12))
write('layout/widget_medium.xml', root(head(38, 32) + SPACER + hours(22), pad=12))
write('layout/widget_large.xml', root(
    head(50, 46) + SPACER + hours(26) + SPACER + RULE + SPACER
    + SPACER.join(row(
        tv(f'd{i}_t', 13, 'Text', t, W0.replace('android:layout_height="wrap_content"', '')) + iv(f'd{i}_i', 24, ic)
        + tv(f'd{i}_p', 12, 'Soft', p, 'android:minWidth="52dp" android:gravity="center"')
        + tv(f'd{i}_v', 13, 'Text', v, MED + ' android:minWidth="66dp" android:gravity="end"'),
        f'android:id="@+id/d{i}"') for i, (t, ic, p, v) in enumerate(DAYS)), pad=16))
