#!/usr/bin/env python3
"""Battery saver dark and back, from Settings' own switch, through an update and a restart in the middle.
A stock emulator doesn't have TCL's own switch before it: here only that Settings sets it can be seen."""
import subprocess
import sys
import time
from pathlib import Path

APK, OUT = sys.argv[1], Path(sys.argv[2]); OUT.mkdir(exist_ok=True)
KEY = "NightModeOnInPowerSaveSettings"
PKG = "com.shomer.settings"
bad = []


def adb(*a, t=120):
    return subprocess.run(["adb", *a], capture_output=True, text=True, timeout=t).stdout


def sh(c): return adb("shell", c)


def pic(name):
    time.sleep(1)
    (OUT / f"{name}.png").write_bytes(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True, timeout=60).stdout)


def check(what, ok, got=""):
    print("ok  " if ok else "BAD ", what, got, flush=True)
    if not ok:
        bad.append(f"{what} {got}")


def key(): return sh(f"settings get secure {KEY}").strip()
def night(): return "-night-" in sh("am get-config").replace("-notnight-", "-light-")
def saver(): return sh("settings get global low_power").strip() == "1"


def wait_key():
    for _ in range(20):
        if key() == "0":
            return True
        time.sleep(2)
    return False


def page(action):
    sh(f"am start -W -a {action} -p {PKG}"); time.sleep(2)


def screen():
    sh("wm size 240x320; wm density 120; wm dismiss-keyguard; cmd battery unplug; cmd battery set level 50"); time.sleep(3)


check("a stock phone doesn't have the setting", key() == "null", key())
page("android.settings.DISPLAY_SETTINGS"); check("set when Settings starts", wait_key(), key())
sh(f"settings delete secure {KEY}")
print(adb("install", "-r", "-g", APK)); check("set by an update, Settings not opened", wait_key(), key())
screen()
for mode, yn in (("light", "no"), ("dark", "yes")):
    sh("cmd uimode night " + yn); time.sleep(2)
    page("android.intent.action.POWER_USAGE_SUMMARY"); sh("input keyevent DPAD_DOWN")
    check(mode + " chosen", night() == (mode == "dark")); pic(f"{mode}-1-before")
    sh("input keyevent DPAD_CENTER"); time.sleep(3)
    check(mode + ": saver on from Settings is dark", saver() and night(), sh("am get-config")[:90]); pic(f"{mode}-2-saver-on")
    page("android.settings.DISPLAY_SETTINGS"); sh("input keyevent DPAD_DOWN DPAD_DOWN DPAD_DOWN"); pic(f"{mode}-3-theme-row")
    page("android.intent.action.POWER_USAGE_SUMMARY"); sh("input keyevent DPAD_DOWN")
    sh("input keyevent DPAD_CENTER"); time.sleep(3)
    check(mode + ": saver off is " + mode, not saver() and night() == (mode == "dark")); pic(f"{mode}-4-saver-off")

sh("cmd uimode night no"); time.sleep(1); sh("cmd power set-mode 1"); time.sleep(3)
check("light, saver on before the restart", saver() and night())
sh(f"settings delete secure {KEY}; sync")
adb("reboot"); time.sleep(15); adb("wait-for-device", t=300)
for _ in range(90):
    if sh("getprop sys.boot_completed").strip() == "1":
        break
    time.sleep(3)
check("set after a restart, Settings not opened", wait_key(), key())
screen()
print("after the restart: saver", saver(), "night", night(), "chosen", sh("cmd uimode night").strip())
check("after the restart dark only while the saver is on", saver() == night())
sh("cmd power set-mode 1"); time.sleep(3); check("saver on again is dark", night())
sh("cmd power set-mode 0"); time.sleep(3)
page("android.settings.DISPLAY_SETTINGS")
check("saver off after the restart is light", not night()); pic("light-5-after-restart-saver-off")
crash = sh("logcat -d -b crash")
check("no crash", PKG not in crash, crash[-2000:] if PKG in crash else "")
print("PROBLEMS:" if bad else "ALL AS WANTED", *bad, sep="\n")
sys.exit(bool(bad))
