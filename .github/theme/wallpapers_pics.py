#!/usr/bin/env python3
"""The Wallpapers page with Shomer Gallery, by the keys, each change read back from Android's own wallpaper files.
Shomer's System UI isn't on this emulator: what it notes in the secure settings is put there by hand."""
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from pathlib import Path

GALLERY_APK, OUT = sys.argv[1], Path(sys.argv[2]); OUT.mkdir(exist_ok=True)
PKG, GAL, W = "com.shomer.settings", "com.shomer.gallery", "/data/system/users/0/"
PAGE = "com.shomer.settings.SET_WALLPAPER"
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


def texts():
    for _ in range(5):
        sh("rm -f /sdcard/w.xml; uiautomator dump /sdcard/w.xml")
        try:
            return [n.get("text") for n in ET.fromstring(adb("exec-out", "cat", "/sdcard/w.xml")).iter("node") if n.get("text")]
        except ET.ParseError:
            time.sleep(1)
    return []


def has(word): return any(word in t for t in texts())


def keys(*k):
    for x in k:
        sh("input keyevent KEYCODE_" + x); time.sleep(0.7)
    time.sleep(1)


def secure(key, value=None):
    return sh(f"settings get secure {key}" if value is None else f"settings put secure {key} {value}")


def files():
    """The sums of the stored outer and lock pictures; "" for none."""
    return tuple(sh(f"md5sum {W}{f} 2>/dev/null").split(" ")[0] for f in ("wallpaper_orig", "wallpaper_lock_orig"))


def gallery_wallpaper(photo):
    """Gallery's own menu on the [photo]th picture, down to "Set as wallpaper…"."""
    sh(f"am force-stop {GAL}; am start -W -n {GAL}/.BrowseActivity --activity-clear-task"); time.sleep(4)
    keys(*["DPAD_RIGHT"] * photo, "DPAD_CENTER"); time.sleep(2); keys("MENU")
    for _ in range(14):
        if has("Set as wallpaper"):
            break
        keys("DPAD_DOWN")
    pic(f"gallery-menu-{photo}")
    dump = ET.fromstring(adb("exec-out", "cat", "/sdcard/w.xml"))
    b = next((n.get("bounds") for n in dump.iter("node") if "Set as wallpaper" in (n.get("text") or "")), None)
    if not b:
        return check("Gallery's menu has Set as wallpaper", False, texts())
    x1, y1, x2, y2 = map(int, b.replace("][", ",").strip("[]").split(","))
    sh(f"input tap {(x1 + x2) // 2} {(y1 + y2) // 2}"); time.sleep(4)


adb("root"); time.sleep(3); adb("wait-for-device")
sh("wm size 240x320; wm density 120; wm dismiss-keyguard; logcat -c")
check("Gallery is installed", "Success" in adb("install", "-r", "-g", GALLERY_APK, t=240))
check("Gallery can't set a wallpaper itself", "SET_WALLPAPER" not in sh(f"dumpsys package {GAL} | grep permission"))
subprocess.run(["python3", "gallery/.github/theme/fixtures.py"], check=True); time.sleep(6)

# Under today's System UI, which notes nothing: photos only.
sh(f"am start -W -a android.settings.DISPLAY_SETTINGS -p {PKG}"); time.sleep(2); pic("00-display")
sh(f"am start -W -a {PAGE} -d content://media/none/1 -t image/jpeg -p {PKG}"); time.sleep(3); pic("01-bad-photo")
check("an unreadable photo says so", has("Couldn't read that photo"), texts())
check("before the new System UI, brightness says when it comes", has("next phone software"), texts())
keys("3", "DPAD_RIGHT"); check("and stays unwritten", secure("shomer_outer_brightness") == "null", secure("shomer_outer_brightness"))

for key, value in (("shomer_outer_shown", "shomer"), ("shomer_lock_shown", "shomer"), ("shomer_lock_split", "1")):
    secure(key, value)
start = files(); print("stored at the start:", start)

# The page from Display, in both looks.
sh(f"am force-stop {PKG}")
for look, yn in (("light", "no"), ("dark", "yes")):
    sh("cmd uimode night " + yn); time.sleep(2)
    sh(f"am start -W -a android.settings.DISPLAY_SETTINGS -p {PKG}"); time.sleep(2)
    keys("6" if "Adaptive brightness" in texts() else "5"); seen = texts()
    check("Display has Wallpapers", "Wallpapers" in seen, seen)
    if look == "light":
        pic("02-display-focus")
    keys("DPAD_CENTER"); time.sleep(2); pic(f"03-page-{look}")
    seen = texts(); check(f"the page opens from Display, {look}", "Lock screen picture" in seen and seen.count("Shomer picture") == 2, seen)
    keys("1", "DPAD_CENTER"); pic(f"04-question-{look}"); check("the two choices", has("Choose photo") and has("Use Shomer picture"), texts()); keys("BACK")
    keys("3"); pic(f"05-brightness-{look}")
    sh("cmd uimode night " + ("yes" if yn == "no" else "no")); time.sleep(3); pic(f"06-switched-from-{look}"); check("still the page after a switch", has("Outer screen picture"), texts())

# Brightness, in tenths, between 10 and 100.
sh("cmd uimode night no"); time.sleep(2)
inner = sh("settings get system screen_brightness"); keys("3")
keys("DPAD_RIGHT"); check("one step up is 90", secure("shomer_outer_brightness") == "90" and has("90 %"), secure("shomer_outer_brightness"))
keys(*["DPAD_RIGHT"] * 3); check("no more than 100", secure("shomer_outer_brightness") == "100", secure("shomer_outer_brightness"))
keys(*["DPAD_LEFT"] * 11); check("no less than 10", secure("shomer_outer_brightness") == "10", secure("shomer_outer_brightness"))
keys(*["DPAD_RIGHT"] * 7); check("back to 80", secure("shomer_outer_brightness") == "80", secure("shomer_outer_brightness"))
check("the inner brightness is as it was", sh("settings get system screen_brightness") == inner)

# From Gallery to the outer screen.
gallery_wallpaper(1); pic("07-gallery-asks"); check("Settings asks where", has("Use this photo for") and has("Outer screen"), texts())
keys("2"); time.sleep(4); pic("08-outer-set"); one = files()
check("the outer picture is set, the lock one isn't", one[0] and one[0] != start[0] and one[1] == start[1], (start, one, texts()))
check("it says so", has("Outer screen picture set"), texts())
check("System UI is told", secure("shomer_pictures_changed") != "null")
# A second outer photo: Android would hand the first to the lock screen.
gallery_wallpaper(3); keys("2"); time.sleep(4); two = files(); pic("09-outer-again")
check("a second outer photo leaves the lock screen alone", two[0] != one[0] and two[1] == start[1], (one, two))
# From Gallery to the lock screen.
gallery_wallpaper(2); keys("1"); time.sleep(4); pic("10-lock-set"); three = files()
check("the lock picture is set, the outer one stays", three[1] and three[0] == two[0], (two, three))

# Choosing on the page, with Gallery's picker; Settings gone from memory meanwhile.
keys("2", "DPAD_CENTER"); keys("1"); time.sleep(4); pic("11-picker")
check("the picker is Shomer Gallery", GAL in sh("dumpsys window | grep mCurrentFocus"), sh("dumpsys window | grep mCurrentFocus"))
sh(f"am kill {PKG}"); print("Settings while the picker is open:", sh(f"pidof {PKG}") or "gone")
keys("DPAD_RIGHT", "DPAD_CENTER"); time.sleep(5); pic("12-picked"); four = files()
if four == three:
    print("after one OK:", texts()); keys("DPAD_CENTER"); time.sleep(4); pic("12-picked-2"); four = files()
check("the picked photo is on the outer screen only", four[0] != three[0] and four[1] == three[1], (three, four, texts()))
sh("cmd uimode night yes"); time.sleep(3); pic("13-two-photos-dark"); sh("cmd uimode night no"); time.sleep(3); pic("13-two-photos-light")

# Back to the Shomer picture, one at a time.
keys("2", "DPAD_CENTER"); keys("2"); time.sleep(3); pic("14-outer-shomer"); five = files()
check("the outer photo is gone, the lock one stays", not five[0] and five[1] == four[1], (four, five, texts()))
keys("1", "DPAD_CENTER"); keys("2"); time.sleep(3); pic("15-both-shomer"); six = files()
check("both are gone", six == ("", ""), (six, texts()))

# A Settings too old to answer (here: none at all).
adb("uninstall", PKG); gallery_wallpaper(1); pic("16-old-settings")
check("Gallery says so plainly", has("Update the phone's Settings"), texts())

crash = sh("logcat -d -b crash")
check("no crash", PKG not in crash and GAL not in crash, crash[-3000:])
print(sh("logcat -d -s Wallpapers Settings:W G9:W | tail -30"))
print("PROBLEMS:" if bad else "ALL AS WANTED", *bad, sep="\n")
sys.exit(bool(bad))
