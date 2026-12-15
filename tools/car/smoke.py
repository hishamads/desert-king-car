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


def find(text, wait=12):
    end = time.time() + wait
    while time.time() < end:
        seen = nodes()
        same = [n for n in seen if text in (n.get("text"), n.get("content-desc"))]
        part = [n for n in seen if text in n.get("text", "") or text in n.get("content-desc", "")]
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


def fix(lat, lon):
    adb("emu", "geo", "fix", str(lon), str(lat), "10", "8", "45")  # with a speed (knots), or no track is recorded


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

tap("ملك الصحراء")
expect("الرجوع على نفس المسار")
shot("menu")
sh("input keyevent BACK")
time.sleep(1)

# The user's own kind of link, shared as text.
link = ("https://www.google.com/maps?saddr=26.3938322,50.1527682&daddr=26.3942963,50.1529131+to:26.48891,50.02822"
        "+to:26.55702,50.03799")
sh(f"am start -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT '{link}' -p {PKG}")
time.sleep(8)
shot("google-route")
for later in ("إلغاء", "لاحقًا", "Cancel"):
    if tap(later, 2, required=False):
        break
for _ in range(3):
    sh("input keyevent BACK")
    time.sleep(1)
sh(f"monkey -p {PKG} -c android.intent.category.LAUNCHER 1")
time.sleep(6)

sh("am start -a android.intent.action.VIEW -d 'https://maps.google.com/?q=26.4000,50.1500' -p " + PKG)
time.sleep(5)
expect("سطح البحر")
shot("google-place")
sh("input keyevent BACK")
time.sleep(1)

# A walk of 600 m north, then the way back.
tap("ملك الصحراء")
tap("تسجيل المسار")
time.sleep(3)
for i in range(20):
    fix(26.3942 + i * 0.00027, 50.1528)
    time.sleep(1.2)
shot("recording")
tap("ملك الصحراء")
tap("الرجوع على نفس المسار")
time.sleep(2)
expect("الباقي")
shot("way-back")
fix(26.3960, 50.1550)
time.sleep(2)
for i in range(4):
    fix(26.3960, 50.1550 + i * 0.00001)
    time.sleep(1.2)
expect("بعيد عن المسار")
shot("off-track")

tap("ملك الصحراء")
tap("إيقاف تسجيل المسار")
shot("save-track")
tap("احفظ")
tap("ملك الصحراء")
tap("حفظ نقطة هنا")
tap("بئر")
tap("حفظ")
shot("point")
tap("إيقاف", 3, required=False)

# Night theme: the screen is rebuilt, and the card must still be there.
tap("ملك الصحراء")
tap("وضع الهايكنج")
tap("لا", 4, required=False)  # no new recording
time.sleep(3)
shot("hiking")

layers("القمر الصناعي")
time.sleep(25)
shot("satellite-contours")
# Jabal Sawda, for contour lines. The map of this part of the country is on the device by now.
sh("am start -a android.intent.action.VIEW -d 'https://maps.google.com/?q=18.2680,42.3680' -p " + PKG)
time.sleep(6)
for _ in range(2):
    sh("input tap 60 875")
    time.sleep(1)
time.sleep(25)
shot("mountain-satellite-contours")
layers("القمر الصناعي")
time.sleep(8)
shot("mountain-map-contours")
layers("القمر الصناعي")

tap("ملك الصحراء")
tap("اللاسلكي")
time.sleep(25)
shot("web-pane")
tap("إغلاق", required=False)

sh(f"am start -n {PKG}/app.organicmaps.settings.SettingsActivity")
time.sleep(3)
shot("settings-from-shell")
sh(f"monkey -p {PKG} -c android.intent.category.LAUNCHER 1")
time.sleep(4)
tap("القائمة", 3, required=False) or sh("input tap 1530 1020")
if tap("الإعدادات", 4, required=False):
    time.sleep(2)
    shot("settings")
    tap("ملك الصحراء")
    expect("الزر العائم")
    tap("الزر العائم")
    time.sleep(2)
    shot("settings-desert-king")
    sh("input keyevent HOME")
    time.sleep(3)
    shot("floating-button")

log = adb("logcat", "-d", "-v", "brief").decode(errors="replace")
(OUT / "logcat.txt").write_text(log)
crash = [l for l in log.splitlines() if "FATAL EXCEPTION" in l or "Fatal signal" in l or "AndroidRuntime" in l and "E/" in l]
print("\n".join(crash[:40]))
if any("FATAL" in l or "Fatal signal" in l for l in crash):
    failed.append("crash")
print("failed:", failed)
sys.exit(1 if failed else 0)
