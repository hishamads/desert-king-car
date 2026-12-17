#!/usr/bin/env python3
"""The tracks: recorded, saved, their line changed, named on the map, hidden and shown. Usage as smoke.py."""
import io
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


def record(lat, lon, turn):
    menu("سجل مسار")
    time.sleep(3)
    for i in range(22):
        fix(lat + i * 0.00025, lon + turn * math.sin(i / 4) * 0.0015)
        time.sleep(1.1)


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
tap("حرر", 5, required=False) or tap("تعديل", 3, required=False) or tap("عدّل", 3, required=False)
time.sleep(3)
shot("edit")
tap("منقط")
tap("عريض جدًا")
time.sleep(1)
shot("edit-dots")
tap_id("save")
time.sleep(4)
shot("track-dots")
for _ in range(2):
    sh("input keyevent BACK")
    time.sleep(2)
sh(f"monkey -p {PKG} -c android.intent.category.LAUNCHER 1")
time.sleep(4)
view(26.3969, 50.1528, 16)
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
view(26.3969, 50.1528, 13)
time.sleep(4)
shot("map-z13")

# In the search, with the restaurants and the hotels.
tap_id("btn_search")
time.sleep(3)
shot("search")
check("the switch in the search", find("مساراتي", 4) is not None)

log = adb("logcat", "-d", "-v", "brief").decode(errors="replace")
(OUT / "logcat.txt").write_text(log)
crash = [l for l in log.splitlines() if "FATAL EXCEPTION" in l or "Fatal signal" in l or "AndroidRuntime" in l and "E/" in l]
print("\n".join(crash[:40]))
if crash:
    failed.append("crash")
print("alive", sh(f"pidof {PKG}").strip())
print("failed:", failed)
sys.exit(1 if failed else 0)
