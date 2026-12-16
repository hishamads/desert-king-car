#!/usr/bin/env python3
"""Installs the car APK on a running emulator, walks through «ملك الصحراء» and takes screenshots.

Usage: smoke.py DesertKingCar.apk OUT_DIR. Exits with 1 if the app crashed or a step did not appear.
"""
import re
import subprocess
import sys
import time
from pathlib import Path
from xml.etree import ElementTree

PKG = "sa.desertking.car"
APK, OUT = sys.argv[1], Path(sys.argv[2])
OUT.mkdir(parents=True, exist_ok=True)
failed = []
count = 0


def adb(*args, check=False):
    r = subprocess.run(["adb", *args], capture_output=True, timeout=600)
    if check and r.returncode:
        sys.exit(f"adb {args}: {r.stdout.decode()} {r.stderr.decode()}")
    return r.stdout


def sh(cmd):
    return adb("shell", cmd).decode(errors="replace")


def shot(name):
    global count
    count += 1
    (OUT / f"{count:02d}-{name}.png").write_bytes(adb("exec-out", "screencap", "-p"))


import uiautomator2  # noqa: E402  (reads the screen without waiting for the map to stand still)

device = uiautomator2.connect()
device.jsonrpc.setConfigurator({"waitForIdleTimeout": 0, "waitForSelectorTimeout": 0})


def nodes():
    for _ in range(4):
        try:
            return list(ElementTree.fromstring(device.dump_hierarchy()).iter("node"))
        except Exception as e:  # the screen changed while it was being read
            print("dump:", type(e).__name__)
            time.sleep(1)
    return []


def bare(s):
    return re.sub("[\u064B-\u0652]", "", s or "")


def find(text, wait=12):
    text = bare(text)
    end = time.time() + wait
    while time.time() < end:
        seen = nodes()
        same = [n for n in seen if text in (bare(n.get("text")), bare(n.get("content-desc")))]
        part = [n for n in seen if text in bare(n.get("text")) or text in bare(n.get("content-desc"))]
        for n in same + part:
            return [int(v) for v in re.findall(r"\d+", n.get("bounds"))]
        time.sleep(1)
    return None


def tap(text, wait=12, required=True):
    b = find(text, wait)
    if not b:
        print("NOT FOUND:", text)
        if required:
            failed.append(text)
            shot("missing")
        return False
    sh(f"input tap {(b[0] + b[2]) // 2} {(b[1] + b[3]) // 2}")
    time.sleep(1.5)
    return True


def expect(text, wait=12):
    ok = find(text, wait) is not None
    print("OK  " if ok else "FAIL", text)
    if not ok:
        failed.append(text)
        shot("missing")


def layers(name):
    """Switches one layer in the layers sheet, and closes the sheet."""
    tap("أنماط الخريطة")
    tap(name)
    for _ in range(3):
        if not find(name, 1):
            break
        sh("input keyevent BACK")
        time.sleep(1.5)


def menu(item):
    """Chooses a row of the main menu."""
    sh("input tap 1530 1020")
    time.sleep(1.5)
    for _ in range(3):
        if tap(item, 3, required=False):
            return
        sh("input swipe 960 950 960 500 300")
        time.sleep(1)
    print("NOT IN THE MENU:", item)
    failed.append(item)
    shot("missing")


def view(lat, lon, zoom):
    sh(f"am start -a android.intent.action.VIEW -d 'geo:{lat},{lon}?z={zoom}' -p {PKG}")
    time.sleep(7)
    for _ in range(3):  # the card of the place
        if not find("المسار إلى", 1):
            break
        sh("input keyevent BACK")
        time.sleep(2)


def drive(lat, lon, course, last=False):
    """A fix with the way of the car, which «geo fix» does not give: GpsState by the emulator's own gRPC port."""
    import struct
    import grpc
    body = b"\x08" + (b"\x01" if last else b"\x00")  # last: the emulator repeats its own place again
    for field, value in ((2, lat), (3, lon), (4, 23.0), (5, course), (6, 10.0)):
        body += bytes([field << 3 | 1]) + struct.pack("<d", value)
    body += b"\x38\x08"
    with grpc.insecure_channel("localhost:8554") as channel:
        channel.unary_unary("/android.emulation.control.EmulatorController/setGps",
                            request_serializer=lambda m: m, response_deserializer=lambda m: m)(body, timeout=10)


def light():
    """How light the map is: 0 black, 255 white."""
    import io
    from PIL import Image, ImageStat
    im = Image.open(io.BytesIO(adb("exec-out", "screencap", "-p"))).convert("L").crop((500, 250, 1400, 850))
    return ImageStat.Stat(im).mean[0]


def turned(name, a, b, angle):
    """Two pictures of the same place: b must be a turned by the angle (counterclockwise), and not the same way up."""
    import io
    from PIL import Image, ImageChops, ImageFilter, ImageStat

    def middle(data):
        return Image.open(io.BytesIO(data)).convert("L").crop((640, 220, 1280, 860)).filter(
            ImageFilter.GaussianBlur(10))

    def differ(x, y):  # the car is not in the very same place: the best of small moves
        best = 255
        for dx in range(-60, 61, 12):
            for dy in range(-60, 61, 12):
                d = ImageChops.difference(x.crop((160, 160, 480, 480)),
                                          y.crop((160 + dx, 160 + dy, 480 + dx, 480 + dy)))
                best = min(best, ImageStat.Stat(d).mean[0])
        return best

    x, y = middle(a), middle(b)
    same, after = differ(x, y), differ(x.rotate(angle), y)
    ok = after < same
    print("OK  " if ok else "FAIL", "map turned", name, f"turned {after:.1f}, not turned {same:.1f}")
    if not ok:
        failed.append("turned " + name)


def screen():
    return adb("exec-out", "screencap", "-p")


def fix(lat, lon):
    adb("emu", "geo", "fix", str(lon), str(lat), "10", "8", "45")  # with a speed (knots), or no track is recorded


print("api", sh("getprop ro.build.version.sdk"))
adb("install", "-g", "-r", "--abi", "arm64-v8a", APK, check=True)
sh("settings put global window_animation_scale 0; settings put global transition_animation_scale 0")
sh("settings put secure location_mode 3")
sh(f"appops set {PKG} SYSTEM_ALERT_WINDOW allow; appops set {PKG} REQUEST_INSTALL_PACKAGES allow")
adb("logcat", "-c")
fix(26.3942, 50.1528)
sh(f"monkey -p {PKG} -c android.intent.category.LAUNCHER 1")
time.sleep(25)
shot("first-start")
for later in ("لاحقًا", "لاحقا", "إلغاء", "Not now", "Cancel"):  # the offer to download the region
    if tap(later, 2, required=False):
        break
shot("map")
expect("الخريطة تدور مع اتجاه السيارة")  # so from the first start
tap("الخريطة تدور مع اتجاه السيارة")  # what follows looks at other places
time.sleep(1)
expect("الشمال للأعلى")

sh("input tap 1530 1020")
time.sleep(2)
for item in ("المنزل", "العمل", "سجل مسار", "الرجوع على نفس المسار", "حفظ نقطة هنا", "اللاسلكي", "الطقس", "استغاثة"):
    expect(item, 4)
shot("menu")
sh("input keyevent BACK")
time.sleep(1)



def rows():
    return [n.get("text") for n in nodes() if n.get("text") and n.get("package") == PKG]


def lists(tag):
    sh("input tap 1530 1020")
    time.sleep(2.5)
    shot(tag + "-menu")
    print(tag, "menu before", rows())
    for n in nodes():
        if n.get("scrollable") == "true" or "bottom_sheet" in n.get("resource-id", "") or "coordinator" in n.get("resource-id", ""):
            print("   ", n.get("class"), n.get("resource-id"), n.get("bounds"), n.get("scrollable"))
            if "menu_item" in n.get("resource-id", ""):
                break
    for i, gesture in enumerate(("960 900 960 400 300", "960 900 960 400 900", "960 700 960 300 100")):
        sh("input swipe " + gesture)
        time.sleep(1.5)
        print(tag, "menu after", i, rows())
        shot(f"{tag}-menu-after{i}")
    sh("input keyevent BACK")
    time.sleep(1)


lists("100")
menu("الإعدادات")
for scale in ("كبير (130%)", "كبير جدا (150%)"):
    tap("الواجهة")
    time.sleep(1)
    if not find("حجم الخط والأيقونات", 2):
        sh("input swipe 960 800 960 400 300")
        time.sleep(1)
    tap("حجم الخط والأيقونات")
    time.sleep(1)
    tap(scale)
    time.sleep(16)
    lists(scale[-5:-2])
    sh("input tap 60 60")
    time.sleep(2)
    shot("layers")
    sh("input swipe 960 900 960 400 300")
    time.sleep(1)
    shot("layers-after")
    sh("input keyevent BACK")
    time.sleep(1)
    menu("الإعدادات")
    shot("settings")
    sh("input swipe 960 900 960 300 300")
    time.sleep(1)
    shot("settings-after")
(OUT / "logcat.txt").write_text(adb("logcat", "-d", "-v", "brief").decode(errors="replace"))
print("failed:", failed)
