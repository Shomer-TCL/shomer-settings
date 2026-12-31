#!/usr/bin/env python3
"""Exact primary APKs, fresh Android11 emulator; no production data or signing keys.

Native Settings wallpaper writes are exercised against Android's real WallpaperManager.
The emulator is not TCL SystemUI: synthetic support markers permit those paths, not
proof of the physical outer screen or the SystemUI v2 auto-reconcile callback.
"""
import collections
import hashlib
import json
from pathlib import Path
import re
import struct
import subprocess
import time
import xml.etree.ElementTree as ET

ROOT = Path("wallpaper-joint-input")
SHOTS = Path("wallpaper-joint-shots")
HOME = "com.shomer.launcher"
SETTINGS = "com.shomer.settings"
ENTRY = HOME + "/.HomeActivity"
AUTHORITY = "content://com.shomer.settings.wallpaper.v2"
PLAN = f"/data/user_de/0/{SETTINGS}/files/wallpapers-v2/plan.json"


def adb(*args, raw=False):
    p = subprocess.run(["adb", *args], stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                       check=True, timeout=45)
    return p.stdout if raw else p.stdout.decode(errors="replace").strip()


def key(code, hold=False):
    adb("shell", "input", "keyevent", *(["--longpress"] if hold else []), "KEYCODE_" + str(code))


def until(label, sample, predicate, seconds=35):
    deadline = time.monotonic() + seconds
    last = None
    while time.monotonic() < deadline:
        try:
            last = sample()
            if predicate(last):
                return last
        except (subprocess.SubprocessError, ET.ParseError, ValueError, OSError) as exc:
            last = str(exc)
        time.sleep(0.4)
    raise AssertionError(f"{label} not observed; last={str(last)[:1000]}")


def tree():
    adb("shell", "uiautomator", "dump", "/data/local/tmp/wallpaper-joint.xml")
    return ET.fromstring(adb("exec-out", "cat", "/data/local/tmp/wallpaper-joint.xml"))


def labels(pkg):
    return [n.get("text") or n.get("content-desc") or "" for n in tree().iter("node") if n.get("package") == pkg]


def visible(pkg, text):
    return text in labels(pkg)


def wait_text(pkg, text):
    until(f"{pkg}: {text}", lambda: labels(pkg), lambda texts: text in texts)


def active(pkg):
    until(f"active {pkg}", lambda: adb("shell", "dumpsys", "activity", "activities"),
          lambda s: any(pkg + "/" in line and "ResumedActivity" in line for line in s.splitlines()))


def shot(name):
    SHOTS.mkdir(exist_ok=True)
    (SHOTS / f"{name}.png").write_bytes(adb("exec-out", "screencap", "-p", raw=True))


def start_home():
    result = adb("shell", "am", "start", "-W", "-a", "android.intent.action.MAIN",
                 "-c", "android.intent.category.HOME", "-n", ENTRY)
    assert re.search(r"(?m)^Status:\s+ok\s*$", result), result
    active(HOME)
    wait_text(HOME, "Alerts")


def open_home_settings(pkg=SETTINGS):
    start_home()
    key("SOFT_RIGHT", hold=True)
    active(pkg)
    wait_text(pkg, "Home settings")
    wait_text(pkg, "Clock style")


def row(number, label):
    # Settings documents number keys as selecting the nth nonheader row; verify the
    # exact expected title is in the viewport before allowing the OK press.
    key(number)
    wait_text(SETTINGS, label)
    key("DPAD_CENTER")


def option(number, label):
    target = f"{number}  {label}"
    # The numbered sheet uses these exact labels; move only to make a long sheet's
    # target visible, then use that documented number key, never guess a row.
    for _ in range(10):
        if visible(SETTINGS, target):
            key(number)
            return
        key("DPAD_DOWN")
    raise AssertionError(f"Refusing to select missing {target}")


def plan():
    text = adb("shell", "cat", PLAN)
    return json.loads(text)


def slots(expected, applied=None):
    p = until("saved exact wallpaper slots", plan,
              lambda p: p.get("version") == 2 and p.get("slots") == expected
              and (applied is None or all(p.get("applied", {}).get(k, {}).get("ref") == v for k, v in applied.items())))
    return p


def prefs():
    return ET.fromstring(adb("shell", "cat", f"/data/user/0/{HOME}/shared_prefs/home.xml"))


def pref_int(name, default=0):
    return next((int(n.get("value")) for n in prefs().iter("int") if n.get("name") == name), default)


def assert_disposable():
    devices = [line.split() for line in adb("devices").splitlines()[1:] if line.strip()]
    assert len(devices) == 1 and len(devices[0]) >= 2 and re.fullmatch(r"emulator-\d+", devices[0][0]) and devices[0][1] == "device", devices
    assert adb("shell", "getprop", "ro.kernel.qemu") == "1"
    assert adb("shell", "getprop", "ro.build.version.sdk") == "30"
    assert adb("shell", "pm", "list", "packages", "-3") == "", "Refusing nonempty user-app partition"
    evidence = json.loads((ROOT / "proof.json").read_text())
    assert set(evidence) == {"settings", "launcher"}
    for role in evidence:
        original = (ROOT / f"{role}-debug.apk").read_bytes()
        assert hashlib.sha256(original).hexdigest() == evidence[role]["sha256"], "Primary APK changed"
        assert (ROOT / f"{role}-platform.apk").is_file()


def install(role, platform=True, replace=False):
    path = ROOT / f"{role}-{'platform' if platform else 'debug'}.apk"
    assert "Success" in adb("install", "-t", *(["-r"] if replace else []), str(path))


def actual_wallpapers():
    # This test runs only after adb root on a guarded disposable emulator. Read
    # system wallpaper identities and hashes, not image contents.
    text = adb("shell", "if [ -f /data/system/users/0/wallpaper_info.xml ]; then cat /data/system/users/0/wallpaper_info.xml; fi")
    root = ET.fromstring("<walls>" + re.sub(r"<\?xml[^?]*\?>", "", text) + "</walls>")
    ids = {n.tag: int(n.get("id")) for n in root.iter() if n.tag in ("wp", "kwp") and n.get("id") is not None}
    hashes = adb("shell", "for f in /data/system/users/0/wallpaper /data/system/users/0/wallpaper_orig /data/system/users/0/wallpaper_lock /data/system/users/0/wallpaper_lock_orig; do if [ -f \"$f\" ]; then sha256sum \"$f\"; fi; done")
    return ids, hashes


def unchanged_native(old):
    assert actual_wallpapers() == old, "Unmanaged native wallpaper unexpectedly changed"


def assert_native(p):
    ids, _ = until("real Android wallpaper IDs equal selected applied IDs", actual_wallpapers,
                   lambda data: all(data[0].get("kwp" if place == "lock" else "wp") == applied["id"]
                                    for place, applied in p["applied"].items()))
    assert "wp" in ids and "kwp" in ids and ids["wp"] != ids["kwp"], ids


def select_color(row_number, row_label, color_number, color, theme=None, replacement=False):
    row(row_number, row_label)
    if theme:
        option(4, "Different for light / dark")
        option(1 if theme == "light" else 2, "Light only" if theme == "light" else "Dark only")
    option(3, "Solid colors")
    option(color_number, color)
    if replacement:
        # An earlier unmanaged native picture must demand explicit confirmation.
        option(1, "Replace")


def home_color(expected):
    """Assert a broad synthetic RGB background, not just a preference or preview."""
    active(HOME)
    def coverage():
        raw = adb("exec-out", "screencap", raw=True)
        w, h, fmt = struct.unpack_from("<III", raw)
        assert (w, h) == (240, 320) and fmt in (1, 2), (w, h, fmt)
        header = len(raw) - w * h * 4
        assert header in (12, 16), header
        # The presets deliberately already have theme-appropriate contrast; permit
        # tiny compositor quantization variation but not a different preset.
        pixels = collections.Counter(raw[i:i+3] for i in range(header, len(raw), 4))
        return sum(count for rgb, count in pixels.items()
                   if all(abs(rgb[i] - expected[i]) <= 3 for i in range(3))) / (w * h)
    until(f"Home background RGB {expected}", coverage, lambda ratio: ratio >= 0.12)
    shot("home-" + "".join(f"{x:02x}" for x in expected))


def denied(uri, method, arg=None):
    # shell is not either authenticated package, even with both installed.
    cmd = ["adb", "shell", "content", "call", "--uri", uri, "--method", method]
    if arg:
        cmd += ["--arg", arg]
    p = subprocess.run(cmd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, timeout=30)
    assert "SecurityException" in p.stdout or "Permission Denial" in p.stdout, p.stdout[:500]


def main():
    assert_disposable()
    adb("shell", "wm", "size", "240x320")
    adb("shell", "wm", "density", "160")
    adb("shell", "wm", "dismiss-keyguard")
    adb("shell", "cmd", "uimode", "night", "no")
    try:
        install("launcher")
        open_home_settings(HOME)
        shot("missing-settings-fallback")
        key("BACK")
        install("settings", platform=False)
        open_home_settings(HOME)
        shot("wrong-signer-fallback")
        key("BACK")
        assert "Success" in adb("uninstall", SETTINGS)
        # Signature permissions are cross-defined by the two APKs: install/reinstall
        # their identical platform-signed copies after both authorities exist.
        install("settings")
        install("launcher", replace=True)
        install("settings", replace=True)
        for uri, method, arg in [(AUTHORITY, "home", "light"), (AUTHORITY, "reconcile", None),
                                  ("content://com.shomer.launcher.home.v2", "snapshot", None)]:
            denied(uri, method, arg)

        # Record old native IDs/hashes on the emulator before any selection.
        adb("root")
        adb("wait-for-device")
        assert adb("shell", "id", "-u") == "0"
        old = actual_wallpapers()
        start_home()
        until("original Home's Calendar card", lambda: labels(HOME),
              lambda texts: any("Calendar app is not installed" in t for t in texts))
        open_home_settings()
        wait_text(SETTINGS, "Thin")
        # All six styles use the authenticated Settings-to-Home scalar bridge, not a parallel local setting.
        wait_text(SETTINGS, "Zmanim style")
        styles = ("Classic balanced", "Classic split", "Classic minimal", "Sunset outline", "Large time", "Minimal accent")
        def choose_preview(index, label):
            key(index + 1)
            wait_text(SETTINGS, "Example of " + label + ": Mincha Ketana, 3:24 PM, in 1h 45m, Brooklyn, NY")
        row(3, "Zmanim style")
        wait_text(SETTINGS, "Example · OK to apply")
        choose_preview(5, styles[5])
        assert pref_int("zmanimCardStyle", 2) == 2, "Browsing wrote a preference"
        key("BACK")
        wait_text(SETTINGS, "Home settings")
        assert pref_int("zmanimCardStyle", 2) == 2, "Cancel wrote a preference"
        for index, label in enumerate(styles):
            row(3, "Zmanim style")
            wait_text(SETTINGS, "Example · OK to apply")
            previous = pref_int("zmanimCardStyle", 2)
            choose_preview(index, label)
            assert all(s in labels(SETTINGS) for s in styles), "Six styles must fit on screen"
            assert pref_int("zmanimCardStyle", 2) == previous
            if index < 5:
                key("DPAD_RIGHT")
                wait_text(SETTINGS, "Example of " + styles[index+1] + ": Mincha Ketana, 3:24 PM, in 1h 45m, Brooklyn, NY")
                key("DPAD_LEFT")
                choose_preview(index, label)
            shot("zmanim-light-" + str(index))
            key("DPAD_CENTER")
            until("Home-owned Zmanim card style persisted", lambda: pref_int("zmanimCardStyle", 2), lambda x: x == index)
            wait_text(SETTINGS, "Home settings")
            wait_text(SETTINGS, label)
            assert pref_int("homeCard") == 0
        adb("shell", "cmd", "uimode", "night", "yes")
        row(3, "Zmanim style")
        wait_text(SETTINGS, "Example · OK to apply")
        for index, label in enumerate(styles):
            choose_preview(index, label)
            shot("zmanim-dark-" + str(index))
        key("BACK")
        wait_text(SETTINGS, "Home settings")
        assert pref_int("zmanimCardStyle", 2) == 5
        adb("shell", "cmd", "uimode", "night", "no")
        shot("zmanim-styles")
        # Exact Home preference mutation through Settings; return to Home and see
        # actual rendered Home card disappear, rather than testing only provider values.
        row(2, "Home card")
        option(2, "Off")
        until("Home-owned preference saved", lambda: pref_int("homeCard"), lambda x: x == 1)
        key("BACK")
        active(HOME)
        until("disabled card no longer shown", lambda: labels(HOME),
              lambda texts: not any("Calendar app is not installed" in t for t in texts))
        shot("home-card-off")
        unchanged_native(old)

        # Home only: two independent theme slots and no native wallpaper mutations.
        open_home_settings()
        row(5, "Wallpaper")
        wait_text(SETTINGS, "Wallpapers")
        unchanged_native(old)
        select_color(4, "Home picture", 1, "Mist blue")
        expected = {"home_light": "color:Mist blue", "home_dark": "color:Mist blue"}
        slots(expected)
        unchanged_native(old)
        select_color(4, "Home picture", 5, "Midnight blue", theme="dark")
        expected["home_dark"] = "color:Midnight blue"
        slots(expected)
        unchanged_native(old)
        start_home()
        home_color((220, 232, 245))
        adb("shell", "cmd", "uimode", "night", "yes")
        home_color((22, 38, 59))
        unchanged_native(old)

        # Stock emulator does not have JoySystemUI. Set only its documented support
        # markers in this disposable fixture so Settings will call real WallpaperManager.
        adb("shell", "settings", "put", "secure", "shomer_outer_shown", "photo")
        adb("shell", "settings", "put", "secure", "shomer_lock_shown", "photo")
        adb("shell", "cmd", "uimode", "night", "no")
        open_home_settings()
        row(5, "Wallpaper")
        wait_text(SETTINGS, "Wallpapers")
        select_color(5, "All three screens", 2, "Soft green", replacement=True)
        expected = {f"{place}_{mode}": "color:Soft green" for place in ("home", "lock", "outer")
                    for mode in ("light", "dark")}
        applied = {"lock": "color:Soft green", "outer": "color:Soft green"}
        p = slots(expected, applied)
        assert_native(p)
        all_ids = actual_wallpapers()[0]
        shot("all-three")

        # Independent lock (active light) and outer (active dark): real Android
        # wallpaper IDs and saved theme slots must remain isolated.
        select_color(1, "Lock screen picture", 3, "Warm sand", theme="light")
        expected["lock_light"] = applied["lock"] = "color:Warm sand"
        p = slots(expected, applied)
        assert_native(p)
        ids = actual_wallpapers()[0]
        assert ids["wp"] == all_ids["wp"] and ids["kwp"] != all_ids["kwp"], ids
        adb("shell", "cmd", "uimode", "night", "yes")
        wait_text(SETTINGS, "Wallpapers")
        key(1)
        # The active dark slot differs from the light native image actually applied.
        # This label proves Settings received its new global resource configuration,
        # rather than accidentally testing a dark-only write while it was still light.
        until("Settings has switched to the dark resource mode", lambda: labels(SETTINGS),
              lambda texts: any("Light: Warm sand" in t and "Dark: Soft green" in t and "not applied" in t for t in texts))
        # No real SystemUI signal exists in this emulator; the saved native light
        # selection must NOT be implicitly rewritten by merely visiting Settings.
        assert actual_wallpapers()[0] == ids
        select_color(2, "Outer screen picture", 5, "Midnight blue", theme="dark")
        expected["outer_dark"] = applied["outer"] = "color:Midnight blue"
        p = slots(expected, applied)
        assert_native(p)
        final_ids = actual_wallpapers()[0]
        assert final_ids["kwp"] == ids["kwp"] and final_ids["wp"] != ids["wp"], final_ids
        shot("independent-native-slots")
        assert set(adb("shell", "pm", "list", "packages", "-3").splitlines()) == {f"package:{HOME}", f"package:{SETTINGS}"}
        crash = adb("logcat", "-b", "crash", "-d")
        assert not re.search(r"Process:\s+(?:com\.shomer\.launcher|com\.shomer\.settings)(?:[^\w.]|$)", crash), crash[:1000]
        print("PASS joint native: missing/wrong signer fallback, authenticated Home shortcut/preferences, shell denial, original native unchanged, Home independent light/dark render, all/preset/independent native Android writes. Physical TCL SystemUI auto-reconcile not tested.", flush=True)
    except BaseException:
        SHOTS.mkdir(exist_ok=True)
        try:
            shot("failure")
            (SHOTS / "failure.xml").write_text(ET.tostring(tree(), encoding="unicode"))
            (SHOTS / "activity.txt").write_text(adb("shell", "dumpsys", "activity", "activities"))
        except Exception:
            pass
        raise
    finally:
        adb("shell", "wm", "size", "reset")
        adb("shell", "wm", "density", "reset")
        adb("shell", "cmd", "uimode", "night", "no")
        adb("shell", "settings", "delete", "secure", "shomer_outer_shown")
        adb("shell", "settings", "delete", "secure", "shomer_lock_shown")


if __name__ == "__main__":
    main()
