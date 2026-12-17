#!/usr/bin/env python3
"""The update from the version that is in the car: what was recorded there has to survive it.

Usage: OLD=old.apk update.py DesertKingCar.apk OUT_DIR. When the new version is already the latest release, the update
goes by «تحديث التطبيق» as in the car; before that, over the old one in the same way as Android does it.
"""
import json
import math
import os
import subprocess
import sys
import urllib.request
from pathlib import Path

NEW = sys.argv[1]
sys.argv[1] = os.environ["OLD"]
source = (Path(__file__).parent / "smoke.py").read_text(encoding="utf-8")
exec(compile(source[:source.index("# Contour lines where the user")], "smoke.py", "exec"))


def version():
    return sorted(set(re.findall(r"versionCode=(\d+)|versionName=(\S+)", sh(f"dumpsys package {PKG}"))))


def check(what, ok):
    print("OK  " if ok else "FAIL", what)
    if not ok:
        failed.append(what)


def leave_card():
    for _ in range(4):
        if not any(n.get("resource-id", "").endswith(":id/pp_buttons_layout") for n in nodes()):
            return
        sh("input keyevent BACK")
        time.sleep(2)


def tracks(name):
    """The line under «أماكني» that counts the tracks."""
    leave_card()
    tap_id("btn_bookmarks")
    time.sleep(3)
    shot(name)
    texts = [n.get("text") for n in nodes() if n.get("text")]
    print(name, texts)
    for _ in range(2):
        sh("input keyevent BACK")
        time.sleep(1.5)
        if any(n.get("resource-id", "").endswith(":id/btn_bookmarks") for n in nodes()):
            break
    return [t for t in texts if "مسار" in t]


old = version()
time.sleep(40)
menu("سجل مسار")
time.sleep(3)
for i in range(50):
    fix(26.3942 + i * 0.00018, 50.1528 + math.sin(i / 25) * 0.002)
    time.sleep(1)
tap_id("track_recording_status", required=False) or (menu("إيقاف تسجيل المسار"))
tap("احفظ")
time.sleep(4)
shot("saved-in-the-old")
before = tracks("old-places")

latest = 0
try:
    request = urllib.request.Request("https://api.github.com/repos/hishamads/desert-king-car/releases/latest")
    latest = int(re.sub(r"\D", "", json.load(urllib.request.urlopen(request, timeout=30))["tag_name"]))
except Exception as e:
    print("latest:", e)
by_app = latest > int(os.environ.get("OLD_BUILD", "47"))
print("latest release", latest, "by the app itself:", by_app)
if by_app:
    menu("الإعدادات")
    for _ in range(6):
        if find("تحديث التطبيق", 1):
            break
        sh("input swipe 960 800 960 300 300")
        time.sleep(1)
    sh("input swipe 960 800 960 300 300")
    time.sleep(1)
    tap("تحديث التطبيق")
    time.sleep(6)
    shot("update-offered")
    check("the update is offered", find("تحديث جديد", 10) is not None)
    tap("تنزيل")
    for i in range(60):
        time.sleep(5)
        if i == 2:
            shot("update-downloading")
        if "com.google.android.packageinstaller" in sh("dumpsys activity activities | grep -i ResumedActivity") \
                or find("INSTALL", 0.5) or find("Install", 0.5) or find("UPDATE", 0.5) or find("Update", 0.5):
            break
    time.sleep(3)
    shot("update-installer")
    tap("INSTALL", 3, required=False) or tap("Install", 3, required=False) or tap("UPDATE", 3, required=False) \
        or tap("Update", 3)
    for _ in range(40):
        time.sleep(4)
        if version() != old:
            break
    shot("update-installed")
else:
    print(adb("install", "-r", "--abi", "arm64-v8a", NEW).decode())
new = version()
print("old", old, "new", new)
check("the version changed", new != old)
sh(f"monkey -p {PKG} -c android.intent.category.LAUNCHER 1")
time.sleep(25)
shot("new-started")
check("it runs", bool(sh(f"pidof {PKG}").strip()))
after = tracks("new-places")
print("before", before, "after", after)
check("the track is still there", bool(before) and before == after)
fatal = [l for l in adb("logcat", "-d", "-v", "brief").decode(errors="replace").splitlines() if "Fatal signal" in l or "FATAL EXC" in l]
print("\n".join(fatal[:10]))
if fatal:
    failed.append("crash")
print("failed:", failed)
sys.exit(1 if failed else 0)
