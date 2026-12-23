#!/usr/bin/env python3
"""Test read-only Settings UI via its launcher and D-pad on a disposable emulator."""

from pathlib import Path
import re
import subprocess
import time
import xml.etree.ElementTree as ET

PACKAGE = "com.shomer.settings"
DEVICE_XML = "/data/local/tmp/shomer-settings-e2e.xml"


def adb(*args):
    return subprocess.run(
        ["adb", *args], check=True, text=True, stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT, timeout=40,
    ).stdout.strip()


def wait_for_labels(*expected):
    """Wait for labels in our own rendered Android UI."""
    last_state = None
    for _ in range(6):
        try:
            adb("shell", "rm", "-f", DEVICE_XML)
            adb("shell", "uiautomator", "dump", DEVICE_XML)
            root = ET.fromstring(adb("exec-out", "cat", DEVICE_XML))
            last_state = {
                node.get("text", "") for node in root.iter("node")
                if node.get("package") == PACKAGE and node.get("text")
            }
            if set(expected) <= last_state:
                return
        except (subprocess.SubprocessError, ET.ParseError) as error:
            last_state = str(error)
        time.sleep(0.7)
    raise AssertionError(f"Expected labels {expected!r}; observed {last_state!r}")


def key(keycode):
    adb("shell", "input", "keyevent", f"KEYCODE_{keycode}")


def shot(name):
    Path("shots").mkdir(exist_ok=True)
    Path(f"shots/{name}.png").write_bytes(subprocess.run(
        ["adb", "exec-out", "screencap", "-p"], check=True, stdout=subprocess.PIPE, timeout=40).stdout)


def chosen_app():
    return adb("shell", "settings", "get", "secure", "shomer_favorites_app")


def favorites_button():
    """Choose the app the Favorites button opens, with the D-pad only, on a screen the phone's size."""
    adb("shell", "pm", "grant", PACKAGE, "android.permission.WRITE_SECURE_SETTINGS")
    adb("shell", "wm", "size", "240x320")
    adb("shell", "wm", "density", "120")
    adb("shell", "am", "force-stop", PACKAGE)
    adb("shell", "am", "start", "-W", "-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER", "-p", PACKAGE)
    assert chosen_app() == "null", "something was chosen before anyone chose"
    wait_for_labels("Settings")
    for _ in range(7):
        key("DPAD_DOWN")
    key("DPAD_CENTER")
    wait_for_labels("Key sounds")
    for _ in range(5):
        key("DPAD_DOWN")
    wait_for_labels("Favorites button opens", "nothing")
    shot("1-keypad")
    key("DPAD_CENTER")
    wait_for_labels("Favorites button", "Nothing", "Settings")
    shot("2-choices")
    key("DPAD_DOWN")
    key("DPAD_CENTER")
    time.sleep(1)
    shot("3-chosen")
    app = chosen_app()
    assert app not in ("null", "", "com.android.settings"), f"chosen: {app!r}"
    key("BACK")
    wait_for_labels("Favorites button opens")
    shot("4-keypad-after")
    key("DPAD_CENTER")
    wait_for_labels("Nothing")
    key("DPAD_CENTER")
    time.sleep(1)
    assert chosen_app() in ("null", ""), f"Nothing left {chosen_app()!r}"
    print(f"Favorites button: chose {app} and then nothing, with the D-pad.")


def main():
    if adb("shell", "getprop", "ro.kernel.qemu") != "1":
        raise RuntimeError("This test installs onto a disposable Android emulator only.")

    apks = list(Path("app/build/outputs/apk/debug").glob("*.apk"))
    if len(apks) != 1:
        raise AssertionError(f"Expected one Settings debug APK, got {apks!r}")
    if "Success" not in adb("install", str(apks[0])):
        raise AssertionError("Installing the Settings debug APK did not succeed.")

    adb("shell", "wm", "dismiss-keyguard")
    launch = adb(
        "shell", "am", "start", "-W", "-a", "android.intent.action.MAIN",
        "-c", "android.intent.category.LAUNCHER", "-p", PACKAGE,
    )
    if not re.search(r"(?m)^Status: ok$", launch):
        raise AssertionError(f"Could not launch {PACKAGE}: {launch}")
    wait_for_labels("Settings", "Network & internet")
    key("DPAD_CENTER")
    wait_for_labels("Network & internet", "Wi-Fi")
    key("BACK")
    wait_for_labels("Settings", "Network & internet")
    print("Settings launched and opened/returned from Network & internet without writing settings.")
    favorites_button()


if __name__ == "__main__":
    main()
