#!/usr/bin/env python3
"""Turn-by-turn navigation with a track being recorded: the part smoke.py leaves out. Usage as smoke.py."""
import subprocess
from pathlib import Path

# As new: smoke.py may have run before, and leaves the app with settings of its own.
subprocess.run(["adb", "uninstall", "sa.desertking.car"], capture_output=True)
source = (Path(__file__).parent / "smoke.py").read_text(encoding="utf-8")
exec(compile(source[:source.index("# Contour lines where the user")], "smoke.py", "exec"))

tap("أنماط الخريطة", 2, required=False)
sh("input keyevent BACK")
time.sleep(60)  # the map of the region comes down
sh(f"monkey -p {PKG} -c android.intent.category.LAUNCHER 1")
time.sleep(3)
tap("الشمال للأعلى")
menu("سجل مسار")
time.sleep(3)
sh("am start -a android.intent.action.VIEW -d 'geo:26.4207,50.0888?z=15' -p " + PKG)
time.sleep(8)
tap("المسار إلى")
time.sleep(15)
shot("route")
tap("ابدأ")
time.sleep(2)
tap("اقبل", 4, required=False)
time.sleep(6)
shot("navigation")
for i in range(15):
    drive(26.3942 + i * 0.0002, 50.1528, 5)
    time.sleep(1)
shot("navigation-driving")
tap_id("menu_button", required=False)
time.sleep(1)
shot("navigation-menu")
said = [l for l in adb("logcat", "-d", "-v", "brief", "-s", "dk-voice").decode(errors="replace").splitlines()]
print("\n".join(said[-30:]))
if not any("says:" in l for l in said):
    print("FAIL the guidance says nothing")
    failed.append("voice of the guidance")

# The page of the voice and its trial. The sound has to go to the media channel: the car mutes the navigation channel.
sh("am force-stop " + PKG)
sh(f"monkey -p {PKG} -c android.intent.category.LAUNCHER 1")
time.sleep(10)
for _ in range(4):  # stopped in the middle of the way, the app may open on its route
    if any(n.get("resource-id", "").endswith(":id/menu_button") for n in nodes()):
        break
    sh("input keyevent BACK")
    time.sleep(2)
menu("الإعدادات")
tap("القيادة")
tap_below("صوت التوجيه")
time.sleep(2)
shot("voice")
tap("جرّب الصوت")
players = ""
for _ in range(8):
    time.sleep(0.7)
    players += "\n".join(l for l in sh("dumpsys audio").splitlines() if "AudioPlaybackConfiguration" in l and "started" in l) + "\n"
shot("voice-tried")
print("players:", players[:1500])
for source in ("صوت قوقل", "محرك النطق في السيارة", "تلقائي"):
    tap("من يتكلم")
    tap(source)
    time.sleep(1)
    tap("جرّب الصوت")
    time.sleep(8)
    shot("voice-" + source)
said = adb("logcat", "-d", "-v", "brief", "-s", "dk-voice").decode(errors="replace").splitlines()
print("\n".join(said[-30:]))
if "USAGE_ASSISTANCE_NAVIGATION" in players:
    failed.append("the voice is in the muted channel")
print("alive", sh(f"pidof {PKG}").strip())
log = adb("logcat", "-d", "-v", "brief").decode(errors="replace")
(OUT / "logcat.txt").write_text(log)
crash = [l for l in log.splitlines() if "FATAL EXCEPTION" in l or "Fatal signal" in l or "AndroidRuntime" in l and "E/" in l]
print("\n".join(crash[:40]))
if crash:
    failed.append("crash")
print("failed:", failed)
sys.exit(1 if failed else 0)
