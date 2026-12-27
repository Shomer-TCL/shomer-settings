#!/usr/bin/env python3
"""Android's own Settings out of the app lists, and rows that failed on the phone, each pressed with the keys and
read back from Android itself. A stock emulator has no Bluetooth, no Shomer Files and no TCL alerts page."""
import os
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from pathlib import Path

OUT = Path(sys.argv[1]); OUT.mkdir(exist_ok=True)
PKG, STOCK, SMALL = "com.shomer.settings", "com.android.settings", "com.example.small"
bad = []


def adb(*a, t=120):
    return subprocess.run(["adb", *a], capture_output=True, text=True, timeout=t).stdout


def sh(c): return adb("shell", c).strip()


def pic(name):
    (OUT / f"{name}.png").write_bytes(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True, timeout=60).stdout)


def check(what, ok, got=""):
    print("ok  " if ok else "BAD ", what, "" if ok else got, flush=True)
    if not ok:
        bad.append(f"{what} {got}")


def nodes():
    for _ in range(5):
        sh("rm -f /sdcard/w.xml; uiautomator dump /sdcard/w.xml")
        try:
            return [(n.get("text"), n.get("package"), n.get("bounds")) for n in ET.fromstring(adb("exec-out", "cat", "/sdcard/w.xml")).iter("node") if n.get("text")]
        except ET.ParseError:
            time.sleep(1)
    return []


def texts(): return [t for t, _, _ in nodes()]


def keys(*k):
    sh("input keyevent " + " ".join("KEYCODE_" + x for x in k)); time.sleep(1.5)


def page(action, *more):
    sh(" ".join(["am start -W -a", action, *more, "-p", PKG])); time.sleep(2)


def app(name): page("android.settings.APPLICATION_DETAILS_SETTINGS", "-d", "package:" + name)


def every_text():
    """The whole list, from the top to where Down brings nothing new (it goes round)."""
    seen, quiet = [], 0
    while quiet < 3 and len(seen) < 900:
        new = [t for t in texts() if t not in seen]
        quiet = 0 if new else quiet + 1
        seen += new
        keys(*["DPAD_DOWN"] * 3)
    return seen


def small_app():
    """An ordinary app with an icon and nothing in it, to uninstall."""
    work = Path(os.environ["RUNNER_TEMP"]); sdk = Path(os.environ["ANDROID_HOME"]); tools = sdk / "build-tools/35.0.0"
    (work / "AndroidManifest.xml").write_text(f'''<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="{SMALL}">
<uses-sdk android:minSdkVersion="30" android:targetSdkVersion="30"/>
<application android:label="Small app" android:hasCode="false"><activity android:name="android.app.Activity" android:exported="true"><intent-filter>
<action android:name="android.intent.action.MAIN"/><category android:name="android.intent.category.LAUNCHER"/></intent-filter></activity></application></manifest>''')
    subprocess.run([tools / "aapt2", "link", "-o", work / "s.apk", "--manifest", work / "AndroidManifest.xml", "-I", sdk / "platforms/android-34/android.jar"], check=True)
    subprocess.run([tools / "apksigner", "sign", "--key", work / "platform.pk8", "--cert", work / "platform.x509.pem", "--out", work / "small.apk", work / "s.apk"], check=True)
    check("the small app is installed", "Success" in adb("install", str(work / "small.apk")))


sh("wm size 240x320; wm density 120; wm dismiss-keyguard; settings put secure show_ime_with_hard_keyboard 0")
small_app()

# Android's own Settings, in no list. Its icon is put on again first, as it was on the phone.
page("android.settings.APPLICATION_SETTINGS"); time.sleep(4)
print("its icon after Settings started:", sh(f"dumpsys package {STOCK} | grep -A4 disabledComponents"))
sh(f"pm enable {STOCK}/.Settings")
print("launcher entry:", sh(f"cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER | grep {STOCK}"))
app(STOCK); seen = texts(); pic("1-android-settings-page")
check("its page has no Open", "Open" not in seen and "Notifications" in seen and STOCK in seen, seen)
sh(f"am force-stop {PKG}; pm enable {STOCK}/.Settings")
page("android.settings.APPLICATION_SETTINGS"); time.sleep(4); pic("2-apps-top")
seen = every_text(); pic("2-apps-end")
check("not in Apps", STOCK not in seen and SMALL in " ".join(seen) and "com.android.deskclock" in " ".join(seen), seen)
page("android.settings.APPLICATION_SETTINGS"); time.sleep(4)
keys("STAR"); pic("3-apps-menu"); keys("1"); time.sleep(5); pic("3-apps-with-system-apps")
seen = texts()
if not any("system apps included" in t for t in seen):
    print("after the menu:", seen)
seen = every_text()
check("not in Apps with system apps", STOCK not in seen and any("system apps included" in t for t in seen) and "com.android.systemui" in " ".join(seen), seen)
page("android.settings.APPLICATION_SETTINGS"); time.sleep(3)

# An ordinary app keeps Open; its notifications go off and on; its cache clears; it can be uninstalled.
app(SMALL); seen = texts(); pic("4-small-app")
check("an ordinary app has Open", "Open" in seen, seen)
allowed = lambda: sh(f"dumpsys notification | grep -c 'AppSettings: {SMALL}.*importance=NONE'")
keys("3", "DPAD_RIGHT"); seen = texts(); pic("4-notifications-off")
check("notifications off", allowed() == "1" and "OFF" in seen, (allowed(), seen))
keys("DPAD_RIGHT"); seen = texts()
check("notifications on again", allowed() == "0" and "ON" in seen, (allowed(), seen))
keys("8", "DPAD_CENTER"); time.sleep(2); seen = texts(); pic("4-clear-cache")
check("Clear cache clears", any("Cache cleared" in t for t in seen), seen)
app(SMALL); keys("7", "DPAD_CENTER"); time.sleep(3); seen = nodes(); pic("5-uninstall-question")
check("Android asks", any("packageinstaller" in p for _, p, _ in seen), seen)
ok = next((b for t, _, b in seen if t.upper() == "OK"), None)
if ok:
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", ok)); sh(f"input tap {(x1 + x2) // 2} {(y1 + y2) // 2}"); time.sleep(5)
pic("5-uninstalled")
check("the small app is gone", SMALL not in sh("pm list packages"), texts())

# Do not disturb.
zen = lambda: sh("settings get global zen_mode")
page("android.settings.ALL_APPS_NOTIFICATION_SETTINGS"); keys("1", "DPAD_RIGHT"); pic("6-dnd-on")
check("the row says so", "ON" in texts(), texts())
check("Do not disturb on", zen() != "0", zen()); keys("DPAD_RIGHT"); check("and off", zen() == "0", zen()); pic("6-dnd-off")

# Data saver.
saver = lambda: sh("cmd netpolicy get restrict-background")
page("android.settings.DATA_USAGE_SETTINGS"); time.sleep(2); keys("3", "DPAD_RIGHT"); pic("7-data-saver-on")
check("Data saver on", "enabled" in saver(), saver()); keys("DPAD_RIGHT"); check("Data saver off", "disabled" in saver(), saver())

# The three sounds: a list of our own.
playing = lambda: "state:started" in sh("dumpsys audio | grep -A40 'PlaybackActivityMonitor' | grep '" + sh(f"pidof {PKG}") + "'")
for row, setting in (("7", "ringtone"), ("8", "notification_sound"), ("9", "alarm_alert")):
    now = lambda: sh("settings get system " + setting)
    page("android.settings.SOUND_SETTINGS"); before = now(); keys(row, "DPAD_CENTER"); seen = texts(); pic(f"8-{setting}-list")
    check(setting + ": a list, the one in use ticked", "✓" in seen and len(seen) > 6, seen)
    keys("1"); check(setting + ": None is first", "None" in texts(), texts())
    keys("3"); sh("input keyevent KEYCODE_DPAD_CENTER; sleep 0.4"); on = playing(); third = now(); pic(f"8-{setting}-third")
    keys("4", "DPAD_CENTER"); fourth = now()
    check(setting + ": chosen", "content://media" in third and "content://media" in fourth and third != fourth, (before, third, fourth))
    check(setting + ": heard when chosen", on, sh("dumpsys audio | grep -A25 PlaybackActivityMonitor"))
    keys("BACK"); check(setting + ": quiet after leaving", not playing())
    keys("DPAD_CENTER"); keys("1"); keys("DPAD_CENTER"); check(setting + ": none", now() in ("null", ""), now()); pic(f"8-{setting}-none")

# The SIM's name.
name = lambda: sh("dumpsys isub | grep -o 'displayName=[^ ]* *[a-zA-Z]*=[^ ]*' | head -3")
page("android.settings.SIM_SETTINGS"); before = name(); keys("1", "DPAD_CENTER"); sh("input text Work"); time.sleep(1); pic("9-sim-name")
keys("DPAD_CENTER"); time.sleep(2); pic("9-sim-renamed"); check("the SIM is renamed", "Work" in name(), (before, name(), texts()))

page("android.settings.DISPLAY_SETTINGS"); pic("10-display"); print("Display:", texts())
page("android.settings.SOUND_SETTINGS"); keys("7"); pic("11-sound")
crash = sh("logcat -d -b crash")
check("no crash", PKG not in crash, crash[-2000:])
print(sh("logcat -d -s Settings:W | tail -40"))
print("PROBLEMS:" if bad else "ALL AS WANTED", *bad, sep="\n")
sys.exit(bool(bad))
