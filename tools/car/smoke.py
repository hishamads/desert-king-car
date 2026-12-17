#!/usr/bin/env python3
"""Installs the car APK on a running emulator, walks through «ملك الصحراء» and takes screenshots.

Usage: smoke.py DesertKingCar.apk OUT_DIR. Exits with 1 if the app crashed or a step did not appear.
"""
import os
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
    r = subprocess.run(["adb", *args], capture_output=True, timeout=120)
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


def tap_id(name, required=True):
    for n in nodes():
        if n.get("resource-id", "").endswith(":id/" + name):
            b = [int(v) for v in re.findall(r"\d+", n.get("bounds"))]
            sh(f"input tap {(b[0] + b[2]) // 2} {(b[1] + b[3]) // 2}")
            time.sleep(1.5)
            return True
    print("NOT FOUND: id", name)
    if required:
        failed.append(name)
        shot("missing")
    return False


def tap_below(text):
    """A row of a long page."""
    for _ in range(6):
        b = find(text, 1)
        if b:
            # Not while it lies under the bar at the bottom: a touch there is lost.
            high = max([int(re.findall(r"\d+", n.get("bounds"))[3]) for n in nodes() if n.get("bounds")] or [1080])
            if b[3] > high - 110:
                sh("input swipe 960 600 960 450 600")
                time.sleep(1.5)
            return tap(text, 4)
        sh("input swipe 960 600 960 250 400")
        time.sleep(1)
    print("NOT ON THE PAGE:", text)
    failed.append(text)
    shot("missing")
    return False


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
    tap_id("menu_button")
    time.sleep(1.5)
    for _ in range(3):
        if tap(item, 3, required=False):
            return
        sh("input swipe 480 650 480 350 300")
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


def fix(lat, lon, knots=45):
    adb("emu", "geo", "fix", str(lon), str(lat), "10", "8", str(knots))  # with a speed (knots), or no track is recorded


adb("install", "-g", "-r", "--abi", os.environ.get("ABI", "arm64-v8a"), APK, check=True)
sh("settings put global window_animation_scale 0; settings put global transition_animation_scale 0")
sh("settings put secure location_mode 3")
sh(f"appops set {PKG} SYSTEM_ALERT_WINDOW allow; appops set {PKG} REQUEST_INSTALL_PACKAGES allow")
adb("logcat", "-c")
fix(26.3942, 50.1528, 0)  # it stands: while it goes the map hides its buttons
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

tap_id("menu_button")
time.sleep(2)
for item in ("المنزل", "العمل", "سجل مسار", "الرجوع على نفس المسار", "حفظ نقطة هنا", "اللاسلكي", "الطقس", "استغاثة"):
    expect(item, 4)
shot("menu")
sh("input keyevent BACK")
time.sleep(1)

# The map hides its buttons while the car goes, and from here on it always goes. car.py tries that by itself.
menu("الإعدادات")
tap("القيادة")
tap_below("إخفاء الأزرار أثناء السير")
for _ in range(2):
    sh("input keyevent BACK")
    time.sleep(1.5)
fix(26.3942, 50.1528)

# Contour lines where the user missed them, with the map of the region not even downloaded.
layers("تضاريس")
for zoom in (8, 10, 11, 12):
    view(25.07, 45.46, zoom)
    time.sleep(5)
    shot(f"contours-marat-z{zoom}")
view(18.27, 42.37, 11)
time.sleep(5)
shot("contours-sawda-z11")

# The second radio: what the iPhone app sends, through the same channel.
import base64, json, math, threading, urllib.error, urllib.parse, urllib.request  # noqa: E402

KEY = base64.b64decode("NENNeFRHOU95b000UlZpMHpZN01JbzlMT01OVVRaMEtPdjVuXzNETmZpQjpRcXFBTFcuQXprcHE5").decode()[::-1]
FREQ = f"9{int(time.time()) % 100000:05d}"
URL = f"https://rest.ably.io/channels/dkr-{FREQ}/messages"


received = []


def listen():
    """The live stream of the channel, as the other devices get it."""
    url = f"https://realtime.ably.io/sse?v=2&key={urllib.parse.quote(KEY)}&clientId=peer0001&channels=dkr-{FREQ}"
    while True:
        try:
            with urllib.request.urlopen(url, timeout=120) as r:
                for line in r:
                    if line.startswith(b"data:"):
                        m = json.loads(line[5:])
                        received.append(m)
                        print("peer:", m.get("name"), str(m.get("data"))[:110])
        except Exception as e:
            print("peer stream:", e)
            time.sleep(2)


threading.Thread(target=listen, daemon=True).start()


def ably(body):
    q = urllib.request.Request(URL, data=json.dumps(body).encode())
    q.add_header("Authorization", "Basic " + base64.b64encode(KEY.encode()).decode())
    q.add_header("Content-Type", "application/json")
    q.add_header("X-Ably-Version", "2")
    q.add_header("X-Ably-ClientId", base64.b64encode(b"peer0001").decode())
    try:
        with urllib.request.urlopen(q, timeout=20) as r:
            return json.load(r)
    except urllib.error.HTTPError as e:
        print("peer could not send:", e, e.read()[:300])
        failed.append("peer send")


def peer(**o):
    o.update(k="dkr2", **{"from": "peer0001"}, n="آيفون التجربة")
    ably({"name": "sig", "data": json.dumps(o)})


def heard(name, test, what):
    for _ in range(12):
        for m in list(received):
            d = m.get("data")
            d = d if isinstance(d, dict) else json.loads(d or "{}")
            if m.get("name") == name and test(d):
                print("OK   peer got", what)
                return
        time.sleep(2)
    print("FAIL peer did not get", what)
    failed.append("peer: " + what)


def ulaw(v):
    s = 0x80 if v < 0 else 0
    v = min(abs(v), 32635) + 0x84
    e = max(0, v.bit_length() - 8)
    return ~(s | e << 4 | (v >> (e + 3)) & 15) & 255


menu("اللاسلكي")
time.sleep(2)
shot("radio-off")
tap("تشغيل اللاسلكي")
# Written before the car came to the frequency: it must be there all the same.
peer(t="chat", txt="رسالة قبل وصولك")
time.sleep(1)
sh(f"input text {FREQ}")
time.sleep(1)
tap("حفظ")
expect("متصل", 25)
shot("radio-on")
heard("sig", lambda d: d.get("t") == "hello", "the car on the channel")
expect("رسالة قبل وصولك", 10)
peer(t="hello", lat=26.45, lon=50.1)
expect("آيفون التجربة", 10)
peer(t="chat", txt="السلام عليكم، وين وصلتوا؟")
expect("وين وصلتوا", 10)
tone = base64.b64encode(bytes(ulaw(int(9000 * math.sin(i * 0.3))) for i in range(40000))).decode()
peer(t="talk", on=1, tx="t1")
ably({"name": "clip", "data": json.dumps({"m": {"k": "dkr1", "n": "آيفون التجربة", "dev": "peer0001", "tx": "t1", "s": 0,
                                              "last": 0, "d": 4}, "r": 10000, "a": tone})})
expect("يتكلم", 8)
shot("radio-hearing")
ably({"name": "clip", "data": json.dumps({"m": {"k": "dkr1", "n": "آيفون التجربة", "dev": "peer0001", "tx": "t1", "s": 1,
                                              "last": 1, "d": 4}, "r": 10000, "a": tone})})
peer(t="talk", on=0, tx="t1")
time.sleep(12)
b = find("الميكروفون")
if b:
    x, y = (b[0] + b[2]) // 2, (b[1] + b[3]) // 2
    holding = subprocess.Popen(["adb", "shell", f"input swipe {x} {y} {x} {y} 6000"])
    time.sleep(3)
    shot("radio-talking")
    holding.wait()
heard("clip", lambda d: d["m"]["dev"] != "peer0001" and d["m"]["s"] == 0, "the voice of the car")
tap("أرسل موقعي")
heard("sig", lambda d: d.get("t") == "chat" and d.get("from") != "peer0001" and d.get("loc"), "the place of the car")
peer(t="chat", txt="", loc={"lat": 26.5, "lon": 50.05, "name": "المخيم"})
expect("أرسل موقعًا", 10)
shot("radio-place-arrived")
tap("على الخريطة")
time.sleep(5)
expect("المخيم")
expect("سطح البحر")
shot("place-card")
tap("°", 45)
time.sleep(5)
expect("اليوم")
shot("weather-of-place")
tap("أغلق")
tap("شارك", 4)
expect("أرسل على التردد", 5)
shot("share-place")
sh("input keyevent BACK")
time.sleep(1)
sh("input keyevent BACK")
time.sleep(1)
peer(t="sos", lat=26.6, lon=50.0, bat=41, at=int(time.time() * 1000))
expect("استغاثة من", 10)
shot("sos-arrived")
tap("إغلاق")
menu("استغاثة")
expect("بث على التردد")
shot("sos-menu")
tap("أغلق")
shot("map-with-microphone")

# A Google link pasted into the search.
tap("بحث", 4, required=False) or tap_id("btn_search")
time.sleep(3)
shot("search")
sh("input text 'https://maps.google.com/?q=26.4000,50.1500'")
time.sleep(5)
expect("سطح البحر")
shot("link-in-search")
sh("input keyevent BACK")
time.sleep(1)

# A route with stops, shared as text.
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

# A walk of 600 m north, then the way back.
fix(26.3942, 50.1528)
menu("الإعدادات")
tap("الواجهة")
sh("input swipe 960 900 960 300 300")
time.sleep(1)
sh("input swipe 960 300 960 900 300")
time.sleep(1)
expect("تلقائي مع الشروق والغروب", 4)
tap("رجوع")
tap("القيادة")
tap_below("تسجيل المسار على الخريطة")
shot("setting-record-on-map")
expect("رجوع", 3)
for _ in range(2):
    sh("input keyevent BACK")
    time.sleep(1.5)
shot("record-button-idle")
tap("سجل مسار")  # the button on the map
time.sleep(3)
for i in range(20):
    fix(26.3942 + i * 0.00027, 50.1528)
    time.sleep(1.2)
expect("كم/س")
expect("سرعة السيارة", 4)
shot("recording")

# Home: asked for once, then one tap in the menu.
menu("المنزل")
expect("لم يُحدَّد", 5)
shot("home-not-set")
tap("ألغ")
sh("am start -a android.intent.action.VIEW -d 'geo:26.4207,50.0888?z=15' -p " + PKG)
time.sleep(8)
expect("سرعة السيارة", 4)
shot("place-card-home")
tap("المنزل / العمل")
time.sleep(1)
shot("home-choose")
tap("المنزل")
time.sleep(1)
sh("input keyevent BACK")
time.sleep(2)
menu("المنزل")
time.sleep(12)
shot("home-route")
for later in ("لاحقًا", "إلغاء"):
    if tap(later, 2, required=False):
        break
for _ in range(2):
    sh("input keyevent BACK")
    time.sleep(1.5)
sh(f"monkey -p {PKG} -c android.intent.category.LAUNCHER 1")
time.sleep(4)

# The map turns with the car, then north is at the top again.
layers("القمر الصناعي")  # something to see turning
tap_id("my_position")
time.sleep(2)
for _ in range(2):  # from afar, or the way of the car between two pictures is too long to compare them
    tap_id("nav_zoom_out")
time.sleep(2)
tap("الشمال للأعلى")
for i in range(14):
    drive(26.3993, 50.1528 + i * 0.0004, 90)
    time.sleep(1.2)
for i in range(6):  # the car goes on while the picture is taken
    drive(26.3993, 50.1584 + i * 0.0002, 90)
    time.sleep(1)
expect("الخريطة تدور مع اتجاه السيارة")
shot("direction-heading")
east = screen()


def go(lat, lon, north, east, course, seconds):
    """Drives from a place; the course 0 is a receiver that does not give it."""
    for i in range(seconds):
        drive(lat + i * north, lon + i * east, course)
        time.sleep(1)


go(26.3990, 50.1594, -0.0002, 0, 180, 12)  # a turn to the south
shot("direction-south")
south = screen()
turned("east to south", east, south, 90)
go(26.3966, 50.1592, 0, -0.0002, 0, 14)  # to the west, and no course from the GPS
shot("direction-west-no-course")
turned("south to west without a course", south, screen(), 90)
sh("input swipe 1000 500 600 700 400")  # moved by hand
go(26.3966, 50.1564, 0, -0.0002, 270, 3)
shot("direction-moved-by-hand")
go(26.3966, 50.1558, 0, -0.0002, 270, 26)
shot("direction-back-by-itself")
sh("input swipe 1000 500 600 700 400")
go(26.3966, 50.1506, 0, 0.0002, 90, 2)
tap("الخريطة تدور مع اتجاه السيارة")  # brings it back, and does not switch it off
go(26.3966, 50.1510, 0, 0.0002, 90, 6)
expect("الخريطة تدور مع اتجاه السيارة")
shot("direction-back-by-button")
tap("الخريطة تدور مع اتجاه السيارة")
time.sleep(8)
expect("الشمال للأعلى")
shot("direction-north")
turned("heading east to north", east, screen(), -90)
drive(26.3993, 50.1594, 90, last=True)
layers("القمر الصناعي")
menu("الرجوع على نفس المسار")
time.sleep(2)
expect("الباقي")
shot("way-back")
menu("إيقاف التوجيه")
menu("حفظ نقطة هنا")
tap("بئر")
tap("حفظ")
shot("point")

# Saved places: the camps that come with the app.
sh(f"am start -n {PKG}/app.organicmaps.bookmarks.BookmarkCategoriesActivity")
time.sleep(3)
if not find("أضف مواقع الكشتات", 4):  # the screen is not open to other apps
    sh(f"monkey -p {PKG} -c android.intent.category.LAUNCHER 1")
    time.sleep(3)
    tap_id("btn_bookmarks")
    time.sleep(3)
tap("أضف مواقع الكشتات")
time.sleep(4)
shot("places-camps")
for _ in range(2):
    sh("input keyevent BACK")
    time.sleep(1)
sh(f"monkey -p {PKG} -c android.intent.category.LAUNCHER 1")
time.sleep(4)

tap("أنماط الخريطة")
for item in ("القمر الصناعي", "تضاريس", "الربيع", "المياه", "الأمطار", "تظليل الجبال"):
    expect(item, 4)
shot("layers-sheet")
sh("input keyevent BACK")
time.sleep(1)
view(18.27, 42.37, 11)
for name in ("تظليل الجبال", "الربيع", "المياه", "الأمطار"):
    layers(name)
    time.sleep(25)
    shot("overlay-" + {"تظليل الجبال": "relief", "الربيع": "plants", "المياه": "water", "الأمطار": "rain"}[name])
    layers(name)
view(18.268, 42.368, 12)
time.sleep(12)
shot("satellite-contours-z12")
# The lines of the map itself, nearer. Its region is downloaded first.
view(18.268, 42.368, 14)
time.sleep(45)
shot("satellite-contours-z14")
layers("القمر الصناعي")
time.sleep(30)
shot("map-contours-z14")

menu("الإعدادات")
time.sleep(2)
expect("اللاسلكي والمشاركة")
shot("settings")
sh("input swipe 960 900 960 300 300")
time.sleep(1)
expect("تحديث التطبيق")
shot("settings-end")
sh("input swipe 960 300 960 900 300")
time.sleep(1)
tap("اللاسلكي والمشاركة")
expect("حساسية الميكروفون")
shot("settings-radio")
sh("input keyevent BACK")
time.sleep(1)
tap("القيادة")
tap_below("الزر العائم")
time.sleep(2)
shot("settings-interface")
sh("input keyevent HOME")
time.sleep(3)
shot("floating-button")

# Navigation settings, then larger letters and signs: the app starts again with them.
sh(f"monkey -p {PKG} -c android.intent.category.LAUNCHER 1")
time.sleep(5)
for _ in range(3):
    if find("أنماط الخريطة", 2):
        break
    sh("input keyevent BACK")
    time.sleep(1.5)
tap("إيقاف تسجيل المسار")
tap("احفظ")
time.sleep(2)
sh("input keyevent BACK")  # the card of the saved track
time.sleep(2)
sh(f"monkey -p {PKG} -c android.intent.category.LAUNCHER 1")
time.sleep(4)
menu("الإعدادات")
tap("القيادة")
time.sleep(1)
for item in ("اتجاه الخريطة", "السرعة على الخريطة", "تنبيه تجاوز سرعة الطريق"):
    if not find(item, 2):
        sh("input swipe 960 900 960 400 300")
        time.sleep(1)
    expect(item, 4)
shot("settings-navigation")
for _ in range(3):
    sh("input swipe 960 300 960 900 300")
time.sleep(1)
tap_below("حجم الأيقونات والأزرار")
time.sleep(1)
tap("كبير (130%)")
time.sleep(14)
shot("large-map")
tap("أنماط الخريطة", 4, required=False)
shot("large-layers")
sh("input keyevent BACK")
time.sleep(1)
sh(f"am start -n {PKG}/app.organicmaps.SplashActivity")
time.sleep(5)
expect("أنماط الخريطة")

# Day and night by themselves: the clock of the device is moved, and the map is opened again.
fix(26.3993, 50.1528)
view(26.3993, 50.1528, 15)
sh("settings put global auto_time 0")
day = time.strftime("%m%d", time.gmtime())
for name, clock in (("noon", "0900"), ("night", "1600"), ("night-start", "1601")):  # UTC: 12:00 and 19:00 in Saudi Arabia
    sh("input keyevent HOME")
    if name == "night-start":  # opened again before the first fix
        sh(f"am force-stop {PKG}")
    print(name, sh(f"su 0 date -u {day}{clock}").strip())
    time.sleep(2)
    sh(f"monkey -p {PKG} -c android.intent.category.LAUNCHER 1")
    time.sleep(12)
    value = light()
    ok = value > 150 if name == "noon" else value < 110
    print("OK  " if ok else "FAIL", "auto theme", name, round(value))
    if not ok:
        failed.append("theme " + name)
    shot("auto-" + name)

log = adb("logcat", "-d", "-v", "brief").decode(errors="replace")
(OUT / "logcat.txt").write_text(log)
crash = [l for l in log.splitlines() if "FATAL EXCEPTION" in l or "Fatal signal" in l or "AndroidRuntime" in l and "E/" in l]
print("\n".join(crash[:40]))
if any("FATAL" in l or "Fatal signal" in l for l in crash):
    failed.append("crash")
print("failed:", failed)
sys.exit(1 if failed else 0)
