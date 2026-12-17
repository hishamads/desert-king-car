#!/usr/bin/env python3
"""The tracks: recorded, saved, their line changed, named on the map, hidden and shown. Usage as smoke.py."""
import io
import math
import subprocess
from pathlib import Path

subprocess.run(["adb", "uninstall", "sa.desertking.car"], capture_output=True)
source = (Path(__file__).parent / "smoke.py").read_text(encoding="utf-8")
exec(compile(source[:source.index("# Contour lines where the user")], "smoke.py", "exec"))
from PIL import Image  # noqa: E402

tap("أنماط الخريطة", 2, required=False)
sh("input keyevent BACK")
time.sleep(50)  # the map of the region comes down


def colour(name, near):
    """The pixels of the map in the colour of the line."""
    shot(name)
    im = Image.open(io.BytesIO((OUT / f"{count:02d}-{name}.png").read_bytes())).convert("RGB").crop((200, 180, 1700, 880))
    n = sum(1 for p in im.getdata() if all(abs(a - b) < 40 for a, b in zip(p, near)))
    print("pixels of the line,", name, n)
    return n


def check(what, ok):
    print("OK  " if ok else "FAIL", what)
    if not ok:
        failed.append(what)


def bounds(name):
    for n in nodes():
        if n.get("resource-id", "").endswith(":id/" + name):
            return [int(v) for v in re.findall(r"\d+", n.get("bounds"))]
    return None


def open_track():
    to_map()
    tap_id("btn_bookmarks")
    time.sleep(3)
    tap("أماكني", 6, required=False) or tap("My Places", 3, required=False)
    time.sleep(3)


def to_map():
    for _ in range(4):
        # The buttons of the map are still there below the card of a place.
        if bounds("btn_bookmarks") and not bounds("pp_buttons_layout") and not find("من البداية للنهاية", 0.1):
            return
        sh("input keyevent BACK")
        time.sleep(2)
    sh(f"monkey -p {PKG} -c android.intent.category.LAUNCHER 1")
    time.sleep(4)


def record(lat, lon, turn):
    menu("سجل مسار")
    time.sleep(3)
    for i in range(80):  # some twenty metres a second: what is faster is not believed
        fix(lat + i * 0.00018, lon + turn * math.sin(i / 25) * 0.002)
        time.sleep(1)


# How the new ones are drawn: the first colour of the list is another for each, the next is chosen here.
menu("الإعدادات")
tap("القيادة")
tap_below("شكل المسارات الجديدة")
time.sleep(1)
shot("new-tracks")
tap("لون 1")
tap("متقطع")
tap("عريض")
time.sleep(1)
shot("new-tracks-chosen")
tap("احفظ")
for _ in range(2):
    sh("input keyevent BACK")
    time.sleep(1.5)

record(26.3942, 50.1528, 1)
tap_id("my_position", required=False)
shot("recording-dashes")
tap_id("track_recording_status", required=False)
time.sleep(2)
shot("save-question")
tap("احفظ")
time.sleep(3)
shot("saved")

# The list, with the date.
to_map()
tap_id("btn_bookmarks")
time.sleep(3)
shot("lists")
tap("أماكني", 6, required=False) or tap("My Places", 3, required=False)
time.sleep(3)
shot("list")
check("the date in the list", find("2026", 4) is not None)
tap("مسار ")
time.sleep(6)
shot("track-card")
check("the date on the card", find("سُجّل", 4) is not None)
chart, buttons = bounds("elevation_profile_chart"), bounds("pp_buttons_layout")
print("chart", chart, "buttons", buttons)
if chart and buttons:
    check("the picture of heights is not cut", chart[3] <= buttons[1] + 2)
tap("حرر", 5, required=False) or tap("تعديل", 3, required=False) or tap("عدّل", 3, required=False)
time.sleep(3)
shot("edit")
tap("منقط")
tap("عريض جدًا")
time.sleep(1)
shot("edit-dots")
tap("لون مخصص")
time.sleep(1)
shot("edit-own-colour")
bars = find("اسحب لاختيار أي لون", 4)
if bars:
    y = bars[1] + 30
    sh(f"input swipe {bars[0] + 300} {y} {bars[0] + (bars[2] - bars[0]) * 3 // 4} {y} 500")
    time.sleep(1)
    shot("edit-own-colour-moved")
check("the bars of any colour", bars is not None)
tap_id("save")
time.sleep(4)
shot("track-dots")
to_map()
view(26.4020, 50.1528, 16)
time.sleep(5)
shot("map-dots-name")
before = Image.open(OUT / f"{count:02d}-map-dots-name.png").convert("RGB")
layers("أسماء المسارات")
time.sleep(4)
shot("map-without-name")
tap("أنماط الخريطة")
time.sleep(1)
shot("layers")
sh("input keyevent BACK")
time.sleep(1)
layers("مساراتي")
time.sleep(4)
shot("map-without-tracks")
hidden = Image.open(OUT / f"{count:02d}-map-without-tracks.png").convert("RGB")
layers("مساراتي")
time.sleep(4)
shot("map-with-tracks")
again = Image.open(OUT / f"{count:02d}-map-with-tracks.png").convert("RGB")


def differ(a, b):
    box = (300, 200, 1600, 880)
    return sum(1 for p, q in zip(a.crop(box).getdata(), b.crop(box).getdata())
               if max(abs(x - y) for x, y in zip(p, q)) > 60)


print("pixels: hidden", differ(before, hidden), "again", differ(hidden, again))
check("the tracks go from the map", differ(before, hidden) > 1500)
check("the tracks come back", differ(hidden, again) > 1500)
view(26.4020, 50.1528, 13)
time.sleep(4)
shot("map-z13")

# In the search, with the restaurants and the hotels.
tap_id("btn_search")
time.sleep(3)
tap("التصنيفات")
time.sleep(2)
shot("search")
check("the switch in the search", find("مساراتي", 4) is not None)

# One track alone hidden, then followed under a high bar like the one of the car.
to_map()
open_track()
tap("مسار ")
time.sleep(5)
tap("حرر", 5, required=False) or tap("تعديل", 3, required=False)
time.sleep(3)
sh("input swipe 960 800 960 300 400")
time.sleep(1)
shot("edit-switches")
tap("إظهار هذا المسار")
shot("edit-hidden")
tap_id("save")
time.sleep(3)
shot("one-hidden")
to_map()
open_track()
shot("list-hidden")
check("the list says that it is hidden", find("مخفي", 4) is not None)
tap("مسار ")
time.sleep(5)
shot("seen-again")
sh("cmd overlay enable com.android.internal.display.cutout.emulation.tall")
time.sleep(8)
shot("high-bar")
if not bounds("pp_buttons_layout"):
    to_map()
    open_track()
    tap("مسار ")
    time.sleep(5)
tap("اتبع المسار")
tap("من البداية للنهاية")
time.sleep(5)
shot("followed-high-bar")
bar = re.search(r"STATUS_BAR[^\n]*?frame=\[0,0\]\[\d+,(\d+)\]", sh("dumpsys window"))
card = find("〰", 4)
print("bar", bar and bar.group(1), "card", card)
check("the card of the way is there", card is not None)
if bar and card:
    check("the card of the way is under the bar", card[1] >= int(bar.group(1)))
check("the card of the track went away", bounds("elevation_profile_chart") is None)
sh("cmd overlay disable com.android.internal.display.cutout.emulation.tall")
time.sleep(6)
shot("followed")

log = adb("logcat", "-d", "-v", "brief").decode(errors="replace")
(OUT / "logcat.txt").write_text(log)
crash = [l for l in log.splitlines() if "FATAL EXCEPTION" in l or "Fatal signal" in l or "AndroidRuntime" in l and "E/" in l]
print("\n".join(crash[:40]))
if crash:
    failed.append("crash")
print("alive", sh(f"pidof {PKG}").strip())
print("failed:", failed)
sys.exit(1 if failed else 0)
