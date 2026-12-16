#!/usr/bin/env python3
"""The screen of the car: Android 9, few rows high, with a bar at the bottom. Long lists with large letters, the places
of the buttons, and the start with the car.

Usage: car.py APK OUT_DIR, with ABI=x86_64 on Android 9. The beginning is the one of smoke.py.
"""
import os
import subprocess
import threading
import time
from pathlib import Path


def wait_boot():
    for _ in range(90):
        r = subprocess.run(["adb", "shell", "getprop sys.boot_completed; pidof com.android.systemui"],
                           capture_output=True, text=True)
        if r.stdout.split()[:1] == ["1"] and len(r.stdout.split()) > 1:
            return
        time.sleep(2)


def watch():
    """The emulator of Android 9 dies at times while it draws. Nothing is proved then: the whole try begins anew."""
    lost = 0
    while True:
        time.sleep(15)
        try:
            r = subprocess.run(["adb", "shell", "echo here"], capture_output=True, text=True, timeout=25)
            lost = 0 if "here" in r.stdout else lost + 1
        except subprocess.TimeoutExpired:
            lost += 1
        if lost == 3:
            print("THE EMULATOR DIED", flush=True)
            Path("emulator-died").touch()
            os._exit(9)


Path("emulator-died").unlink(missing_ok=True)
threading.Thread(target=watch, daemon=True).start()
subprocess.run(["adb", "root"])
time.sleep(4)
subprocess.run(["adb", "wait-for-device"])
# The bar at the bottom, which the emulator leaves out.
subprocess.run(["adb", "shell", "setprop sys.boot_completed 0; setprop qemu.hw.mainkeys 0; stop; start"])
time.sleep(10)
wait_boot()
subprocess.run(["adb", "shell", "wm size 1920x760; wm density 160"])
time.sleep(5)
source = (Path(__file__).parent / "smoke.py").read_text(encoding="utf-8")
exec(compile(source[:source.index("# Contour lines where the user")], "smoke.py", "exec"))


def rows():
    return [n.get("text") for n in nodes() if n.get("text") and n.get("package") == PKG]


def side(name):
    for n in nodes():
        if n.get("resource-id", "").endswith(":id/" + name):
            b = [int(v) for v in re.findall(r"\d+", n.get("bounds"))]
            return ("left" if b[0] + b[2] < 1920 else "right", "top" if b[1] + b[3] < 760 else "bottom")
    return None


def to_map():
    sh(f"monkey -p {PKG} -c android.intent.category.LAUNCHER 1")
    time.sleep(3)
    for _ in range(4):
        if side("layers_button") and side("menu_button"):
            return
        sh("input keyevent BACK")
        time.sleep(1.5)


def whole(text, name):
    """The row is on the screen, and not under the bar."""
    b = find(text, 3)
    ok = b is not None and b[3] - b[1] > 12 and b[3] <= 760 - 48
    print("OK  " if ok else "FAIL", "end of the list", name, b)
    if not ok:
        failed.append("end " + name)


def lists(tag):
    to_map()
    tap_id("menu_button")
    shot(tag + "-menu")
    for _ in range(4):
        sh("input swipe 320 560 320 260 300")
        time.sleep(0.8)
    shot(tag + "-menu-end")
    whole("استغاثة", tag + " menu")
    sh("input keyevent BACK")
    time.sleep(1)
    tap("أنماط الخريطة")
    for _ in range(3):
        sh("input swipe 320 560 320 260 300")
        time.sleep(0.8)
    shot(tag + "-layers-end")
    whole("الأمطار", tag + " layers")
    to_map()
    menu("الإعدادات")
    time.sleep(1)
    for _ in range(6):
        sh("input swipe 960 600 960 200 300")
        time.sleep(0.6)
    shot(tag + "-settings-end")
    whole("تحديث التطبيق", tag + " settings")
    to_map()
    menu("الإعدادات")
    tap_below("القيادة")
    for _ in range(6):
        sh("input swipe 960 600 960 200 300")
        time.sleep(0.6)
    shot(tag + "-interface-end")
    whole("الزر العائم", tag + " interface")
    to_map()


def choose(row, value, page="القيادة"):
    to_map()
    menu("الإعدادات")
    tap_below(page)
    time.sleep(1)
    tap_below(row)
    time.sleep(1)
    tap(value)
    time.sleep(1)


def corner(name, *where):
    got = side(name)
    print("OK  " if got == where else "FAIL", name, got)
    if got != where:
        failed.append("corner " + name)




def near(name):
    """The streets around the car, and not the world with its seas."""
    import io
    from PIL import Image
    im = Image.open(io.BytesIO(screen())).convert("RGB").crop((700, 400, 1500, 700)).resize((80, 30))
    sea = sum(b > 180 and b - r > 40 for r, g, b in im.getdata()) / 2400
    print("OK  " if sea < 0.2 else "FAIL", "streets, not the world", name, round(sea, 2))
    if sea >= 0.2:
        failed.append("world " + name)
    shot("start-" + name)


sh("settings put system screen_off_timeout 1800000")
PART = os.environ.get("PART", "lists places")

if "lists" in PART:  # two parts: the emulator of Android 9 dies after some ten minutes
    lists("first")

    # The button beside the search for the settings: the row of the menu stays, and the button survives a new start.
    choose("إعداد الزر الأيسر", "عن و المساعدة", "الواجهة")
    to_map()
    menu("الإعدادات")
    to_map()

    choose("حجم خط الإعدادات والقوائم", "كبير (130%)")
    time.sleep(16)
    lists("text130")
    choose("حجم خط الإعدادات والقوائم", "الأكبر (200%)")
    time.sleep(16)
    lists("text200")
    shot("text200-map")
    choose("حجم الأيقونات والأزرار", "الأكبر (200%)")
    time.sleep(16)
    to_map()
    near("after the size")
    shot("both200-map")
    lists("both200")

if "places" in PART:
    to_map()
    # While the car goes the buttons leave the map, and one touch brings them back without doing anything else.
    def quiet_off():
        menu("الإعدادات")
        tap("القيادة")
        tap_below("إخفاء الأزرار أثناء السير")
        to_map()

    quiet_off()  # on again: smoke.py's beginning switched it off
    sh("input tap 1000 500")
    time.sleep(1)
    shot("quiet-before")
    time.sleep(14)
    shot("quiet")
    hidden = screen()
    sh("input tap 1000 500")
    time.sleep(1)
    shot("quiet-touched")
    import io
    from PIL import Image, ImageChops, ImageStat
    before, after = (Image.open(io.BytesIO(x)).convert("L").crop((10, 780, 320, 870)) for x in (hidden, screen()))
    change = ImageStat.Stat(ImageChops.difference(before, after)).mean[0]
    print("OK  " if change > 3 else "FAIL", "the buttons come back with a touch", round(change, 1))
    if change <= 3:
        failed.append("quiet map")
    quiet_off()
    corner("menu_button", "left", "bottom")
    corner("left_button", "left", "bottom")
    corner("my_position", "right", "top")
    corner("layers_button", "left", "top")
    corner("nav_zoom_in", "left", "bottom")
    shot("places")

    # Switched on, the sign of the recording is there, and nothing is recorded.
    menu("الإعدادات")
    tap("القيادة")
    tap_below("تسجيل المسار على الخريطة")
    to_map()
    corner("track_recording_status", "left", "top")
    expect("سجل مسار", 3)
    shot("record-sign")
    choose("حجم الأيقونات والأزرار", "الأكبر (200%)")
    time.sleep(16)
    to_map()
    near("after the size")
    tap("سجل مسار")
    for i in range(10):
        fix(26.3942 + i * 0.00027, 50.1528)
        time.sleep(1.2)
    shot("both200-recording")
    sh("am start -a android.intent.action.VIEW -d 'geo:26.4207,50.0888?z=15' -p " + PKG)
    time.sleep(8)
    shot("both200-card")
    tap("المنزل / العمل")
    b = find("العمل", 3)
    print("the question of the place", b)
    if not b or b[2] > 1920:
        failed.append("question outside the screen")
    shot("both200-question")
    sh("input keyevent BACK")
    time.sleep(1)
    to_map()
    tap("إيقاف تسجيل المسار")
    tap("احفظ")
    time.sleep(2)
    sh("input keyevent BACK")
    # The other side, chosen in the settings.
    to_map()
    choose("أماكن الأزرار على الخريطة", "القائمة والمفضلة والبحث، وما يفتح منها")
    tap("يمين")
    tap("السرعة وزر الذهاب إلى موقعي")
    tap("يسار")
    tap("أيقونة تسجيل المسار")
    tap("يمين")
    shot("sides")
    to_map()
    time.sleep(2)
    corner("menu_button", "right", "bottom")
    corner("my_position", "left", "top")
    corner("track_recording_status", "right", "top")
    shot("places-other")
    tap_id("menu_button")
    shot("menu-right")
    sh("input keyevent BACK")


    def top():
        return PKG in sh("dumpsys activity activities | grep -E 'mResumedActivity|ResumedActivity'")


    # The car starts: the app opens by itself, then only its button.
    for value, opened in (("افتح التطبيق تلقائيا", True), ("أظهر الأيقونة العائمة فقط", False)):
        choose("عند تشغيل السيارة", value)
        shot("at-start")
        sh("input keyevent HOME")
        time.sleep(2)
        sh(f"kill -9 $(pidof {PKG})")
        time.sleep(3)
        print(sh(f"am broadcast -a android.intent.action.BOOT_COMPLETED -p {PKG}").strip())
        time.sleep(22)
        got = top()
        print("OK  " if got == opened else "FAIL", "at the start:", value, got)
        if got != opened:
            failed.append("start " + value)
        if opened:
            near("with the car")
        else:
            expect("افتح ملك الصحراء", 4)
        shot("started")

if "places" in PART:
    # Inside the large card of قمر قنبر: the window has the place and the size that it was given.
    choose("عند تشغيل السيارة", "لا تفعل شيئًا")
    sh("input keyevent HOME")
    sh(f"am start -a sa.desertking.car.OPEN_IN_QAMAR -p {PKG} --es qq_mode card"
       " --ei qq_x 500 --ei qq_y 60 --ei qq_w 1300 --ei qq_h 600")
    time.sleep(12)
    shot("qamar-card")
    box = [[int(v) for v in re.findall(r"\d+", n.get("bounds"))] for n in nodes()
           if n.get("resource-id", "").split("/")[-1] in ("my_position", "layers_button", "menu_button", "nav_zoom_in")]
    ok = len(box) == 4 and all(b[0] >= 500 and b[2] <= 1800 and b[1] >= 60 and b[3] <= 660 for b in box)
    print("OK  " if ok else "FAIL", "the buttons inside the card", box)
    if not ok:
        failed.append("card of qamar")
    tap_id("menu_button")
    shot("qamar-card-menu")
    sh("input keyevent BACK")
    time.sleep(1)
    tap("كامل الشاشة")
    time.sleep(3)
    shot("qamar-full")

log = adb("logcat", "-d", "-v", "brief").decode(errors="replace")
(OUT / "logcat.txt").write_text(log)
crash = [l for l in log.splitlines() if "FATAL EXCEPTION" in l or "Fatal signal" in l or "AndroidRuntime" in l and "E/" in l]
print("\n".join(crash[:40]))
if any("FATAL" in l or "Fatal signal" in l for l in crash):
    failed.append("crash")
print("failed:", failed)
sys.exit(1 if failed else 0)
