"""Neiro's Brush splash from brush.json: the AnimatedVectorDrawable (drawable/neiro_splash.xml, Android 12+), its last
frame (drawable/neiro_splash_still.xml, older versions and the exit animation) and the theme values
(values/, values-v27/, values-v31/, values-night/neiro_splash.xml). Hand edits to those files are overwritten. Its last frame is the launcher icon.

    python3 scripts/brush/brush_splash.py .

Each brush stroke is a group clipped to its outline; inside it a wide round-capped stroke along the centre line
has its trimPathEnd animated, so the shape appears as the brush moves.
"""
import json
import math
import os
import sys

sys.dont_write_bytecode = True
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from brush_icon import C, DISC_R, INK_SCALE, TOL, circle, fmt, parse, path_data, rdp, simplify_closed, transform  # noqa: E402

HERE = os.path.dirname(os.path.abspath(__file__))

# timings (ms) and easing curves
ENSO_START, ENSO_DUR = 60, 500
# the disc (radius 104 in the drawable) grows to the icon's DISC_R and fades in while the ensō is brushed
DISC_DUR, DISC_FROM, DISC_TO = 440, 0.78, round(DISC_R / 104, 3)
GLYPH_START, SPEED, MIN_STROKE, LIFT = 380, 1.9, 40, 14
EASE = (0.2, 0, 0, 1)
IN_OUT = (0.4, 0, 0.2, 1)
ACCEL = (0.3, 0, 0.8, 0.15)
ENSO_EASE = (0.45, 0, 0.6, 1)
KINDS = ["dot", "tome", "dot", "harai", "tome", "tome", "tome", "tome", "tome"]


def polyline(pts):
    return "M" + "L".join(f"{fmt(x)},{fmt(y)}" for x, y in pts)


def length(pts):
    return sum(math.hypot(b[0] - a[0], b[1] - a[1]) for a, b in zip(pts, pts[1:]))


def interp(b):
    return (
        '<aapt:attr name="android:interpolator">'
        f'<pathInterpolator android:controlX1="{b[0]}" android:controlY1="{b[1]}" '
        f'android:controlX2="{b[2]}" android:controlY2="{b[3]}" /></aapt:attr>'
    )


def anim(prop, start, dur, frm, to, ease=None):
    e = interp(ease) if ease else ""
    end = "/>" if not e else f">{e}</objectAnimator>"
    return (
        f'<objectAnimator android:propertyName="{prop}" android:startOffset="{int(round(start))}" '
        f'android:duration="{int(round(dur))}" android:valueFrom="{frm}" android:valueTo="{to}" '
        f'android:valueType="floatType" {end}'
    )


def target(name, *anims):
    body = anims[0] if len(anims) == 1 else '<set android:ordering="together">' + "".join(anims) + "</set>"
    return f'\n    <target android:name="{name}">\n        <aapt:attr name="android:animation">{body}</aapt:attr>\n    </target>'


def brush_group(name, outline, centre, width, color):
    return (
        f'\n            <group android:name="{name}">'
        f'\n                <clip-path android:pathData="{outline}" />'
        f'\n                <path android:name="{name}_ink" android:pathData="{centre}" android:strokeColor="{color}"'
        f' android:strokeWidth="{width}" android:strokeLineCap="round" android:strokeLineJoin="round"'
        ' android:trimPathEnd="0" />'
        "\n            </group>"
    )


def main():
    app = sys.argv[1]
    data = json.load(open(os.path.join(HERE, "brush.json")))
    enso_outline = path_data([r for d in data["enso"] for r in simplify_closed(parse(d))])
    enso_centre = rdp([tuple(p) for p in data["ensoCentre"]], TOL / 2)
    glyph = []
    t = GLYPH_START
    for i, (d, centre) in enumerate(zip(data["glyph"], data["glyphCentres"])):
        centre = [tuple(p) for p in centre]
        dur = max(MIN_STROKE, length(centre) / SPEED)
        glyph.append((path_data(simplify_closed(parse(d))), polyline(centre), t, dur, KINDS[i]))
        t += dur + LIFT
    total = int(round(t - LIFT))
    glyph_still = path_data([transform(r, INK_SCALE) for d in data["glyph"] for r in simplify_closed(parse(d))])

    vec = (
        '<vector android:width="288dp" android:height="288dp" android:viewportWidth="432" android:viewportHeight="432">'
        f'\n        <group android:name="disc" android:pivotX="{fmt(C)}" android:pivotY="{fmt(C)}"'
        f' android:scaleX="{DISC_FROM}" android:scaleY="{DISC_FROM}">'
        f'\n            <path android:name="disc_fill" android:fillAlpha="0" android:fillColor="@color/neiro_splash_disc"'
        f' android:pathData="{circle(104)}" />'
        "\n        </group>"
        '\n        <group android:name="enso_layer">'
        + brush_group("enso", enso_outline, polyline(enso_centre), 54, "@color/neiro_splash_enso")
        + "\n        </group>"
        + f'\n        <group android:pivotX="{fmt(C)}" android:pivotY="{fmt(C)}" android:scaleX="{INK_SCALE}"'
        f' android:scaleY="{INK_SCALE}">'
        + "".join(brush_group(f"stroke{i}", o, c, 34, "@color/neiro_splash_ink") for i, (o, c, *_r) in enumerate(glyph))
        + "\n        </group>\n    </vector>"
    )
    targets = target(
        "disc",
        anim("scaleX", 0, DISC_DUR, DISC_FROM, DISC_TO, EASE),
        anim("scaleY", 0, DISC_DUR, DISC_FROM, DISC_TO, EASE),
    )
    targets += target("disc_fill", anim("fillAlpha", 0, DISC_DUR, 0, 1, EASE))
    targets += target("enso_ink", anim("trimPathEnd", ENSO_START, ENSO_DUR, 0, 1, ENSO_EASE))
    for i, (_o, _c, start, dur, kind) in enumerate(glyph):
        targets += target(f"stroke{i}_ink", anim("trimPathEnd", start, dur, 0, 1, ACCEL if kind == "harai" else IN_OUT))

    avd = (
        '<?xml version="1.0" encoding="utf-8"?>\n'
        "<!-- Generated by scripts/brush/brush_splash.py; the last frame is the launcher icon. -->\n"
        '<animated-vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
        '    xmlns:aapt="http://schemas.android.com/aapt">\n'
        f'    <aapt:attr name="android:drawable">\n    {vec}\n    </aapt:attr>{targets}\n</animated-vector>\n'
    )
    res = os.path.join(app, "app/src/main/res")
    with open(os.path.join(res, "drawable/neiro_splash.xml"), "w") as f:
        f.write(avd)
    # the last frame as a plain vector: the exit animation moves this copy, since Android 12+ shows the
    # animated icon on a surface that view transforms don't reach
    still = (
        '<?xml version="1.0" encoding="utf-8"?>\n'
        "<!-- Generated by scripts/brush/brush_splash.py: the splash icon's last frame. -->\n"
        '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
        '    android:width="288dp" android:height="288dp" android:viewportWidth="432" android:viewportHeight="432">\n'
        f'    <path android:fillColor="@color/neiro_splash_disc" android:pathData="{circle(DISC_R)}" />\n'
        f'    <path android:fillColor="@color/neiro_splash_enso" android:pathData="{enso_outline}" />\n'
        f'    <path android:fillColor="@color/neiro_splash_ink" android:pathData="{glyph_still}" />\n'
        "</vector>\n"
    )
    with open(os.path.join(res, "drawable/neiro_splash_still.xml"), "w") as f:
        f.write(still)
    with open(os.path.join(res, "values/neiro_splash.xml"), "w") as f:
        f.write(
            '<?xml version="1.0" encoding="utf-8"?>\n'
            '<resources xmlns:tools="http://schemas.android.com/tools">\n'
            '    <color name="neiro_splash_background">#FAFAFA</color>\n'
            '    <color name="neiro_splash_disc">#E0F5F1</color>\n'
            '    <color name="neiro_splash_enso">#00897B</color>\n'
            '    <color name="neiro_splash_ink">#031019</color>\n'
            "    <!-- Android 8.0 has no dark navigation buttons, so the light splash needs a scrim behind them. -->\n"
            '    <color name="neiro_splash_navigation_bar">#66000000</color>\n'
            f'    <integer name="neiro_splash_duration">{total}</integer>\n'
            "    <!-- Below Android 12 the splash shows the icon without animating it, so it shows the last frame. -->\n"
            '    <item name="neiro_splash_icon" type="drawable">@drawable/neiro_splash_still</item>\n\n'
            "    <!-- The launch screen: paper, the brush icon written as the app starts. -->\n"
            '    <style name="Theme.Neiro.SplashScreen" parent="Theme.SplashScreen">\n'
            '        <item name="windowSplashScreenAnimatedIcon">@drawable/neiro_splash_icon</item>\n'
            '        <item name="windowSplashScreenAnimationDuration">@integer/neiro_splash_duration</item>\n'
            '        <item name="windowSplashScreenBackground">@color/neiro_splash_background</item>\n'
            '        <item name="postSplashScreenTheme">@style/Theme.Tachiyomi</item>\n'
            '        <item name="android:statusBarColor">@android:color/transparent</item>\n'
            '        <item name="android:navigationBarColor">@color/neiro_splash_navigation_bar</item>\n'
            '        <item name="android:windowLightStatusBar">@bool/lightStatusBar</item>\n'
            '        <item name="android:windowLightNavigationBar" tools:targetApi="o_mr1">@bool/lightNavigationBar</item>\n'
            "    </style>\n"
            "</resources>\n"
        )
    os.makedirs(os.path.join(res, "values-v27"), exist_ok=True)
    with open(os.path.join(res, "values-v27/neiro_splash.xml"), "w") as f:
        f.write(
            '<?xml version="1.0" encoding="utf-8"?>\n<resources>\n'
            '    <color name="neiro_splash_navigation_bar">@android:color/transparent</color>\n'
            "</resources>\n"
        )
    os.makedirs(os.path.join(res, "values-v31"), exist_ok=True)
    with open(os.path.join(res, "values-v31/neiro_splash.xml"), "w") as f:
        f.write(
            '<?xml version="1.0" encoding="utf-8"?>\n<resources>\n'
            '    <item name="neiro_splash_icon" type="drawable">@drawable/neiro_splash</item>\n'
            "</resources>\n"
        )
    os.makedirs(os.path.join(res, "values-night"), exist_ok=True)
    with open(os.path.join(res, "values-night/neiro_splash.xml"), "w") as f:
        f.write(
            '<?xml version="1.0" encoding="utf-8"?>\n<resources>\n'
            '    <color name="neiro_splash_background">#07090F</color>\n'
            '    <color name="neiro_splash_enso">#26A69A</color>\n'
            "</resources>\n"
        )
    print("splash", total, "ms,", os.path.getsize(os.path.join(res, "drawable/neiro_splash.xml")) // 1024, "KB")


if __name__ == "__main__":
    main()
