#!/usr/bin/env python3
"""Test the Settings UI with the D-pad and number keys on a disposable emulator."""

from pathlib import Path
import http.server
import os
import re
import subprocess
import threading
import time
import urllib.request
import xml.etree.ElementTree as ET

PACKAGE = "com.shomer.settings"
AUTHENTICATOR = "com.shomer.authenticator"
MESSAGES = "com.shomer.messages"
DEVICE_XML = "/data/local/tmp/shomer-settings-e2e.xml"


agent = None  # the way in without adb, once Android has stopped it (store_is_owner)


def adb(*args):
    if agent:
        return agent.adb(*args).decode(errors="replace").strip()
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
    Path(f"shots/{name}.png").write_bytes(agent.adb("exec-out", "screencap", "-p") if agent else subprocess.run(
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


def labels():
    """The texts of our own page on the screen now."""
    for _ in range(4):
        try:
            adb("shell", "rm", "-f", DEVICE_XML)
            adb("shell", "uiautomator", "dump", DEVICE_XML)
            root = ET.fromstring(adb("exec-out", "cat", DEVICE_XML))
            return {n.get("text") for n in root.iter("node") if n.get("package") == PACKAGE and n.get("text")}
        except (subprocess.SubprocessError, ET.ParseError):
            time.sleep(0.7)
    raise AssertionError("no page to read")


def open_page(action, *more):
    """Open a page and wait until it is drawn. "am start -W" can sit for ever on a phone that is still starting up."""
    adb("shell", "am", "force-stop", PACKAGE)
    began = time.monotonic()
    said = adb("shell", "am", "start", "-a", action, *more, "-p", PACKAGE)
    assert "Error" not in said, said
    while time.monotonic() - began < 90:
        focus = adb("shell", "dumpsys", "window", "|", "grep", "-E", "mCurrentFocus", "||", "true")
        if PACKAGE + "/" in focus and labels():
            took = time.monotonic() - began
            if took > 10:
                print(f"{action} took {took:.0f} s to open")
            time.sleep(1)
            return
        time.sleep(1)
    raise AssertionError(f"{action} didn't open in 90 s; in front: {focus}")


def type_time(row, digits, half):
    """Row number, OK, the digits, OK, then 1 (AM) or 2 (PM): number keys and OK only."""
    key(row)
    key("DPAD_CENTER")
    time.sleep(1)
    adb("shell", "input", "text", digits)
    key("DPAD_CENTER")
    time.sleep(1)
    if half:
        shot(f"time-{digits}-am-pm")
        key(half)
    time.sleep(1)


def test_apk():
    apks = list(Path("app/build/outputs/apk/androidTest/debug").glob("*.apk"))
    assert len(apks) == 1, apks
    return str(apks[0])


def copies(dump):
    """Every page of Settings Android holds, in whatever task: (its id, its name, its task)."""
    return sorted(set(re.findall(r"Hist +#\d+: ActivityRecord\{(\w+) u0 com\.shomer\.settings/(\S+) t(\d+)", dump)))


def in_front(dump):
    found = re.search(r"mResumedActivity: ActivityRecord\{\w+ u0 ([\w.]+)/", dump)
    return found.group(1) if found else ""


def expect(step, front, pages):
    """Wait until [front] is the app in front and Android holds just [pages] pages of Settings."""
    for _ in range(20):
        dump = adb("shell", "dumpsys", "activity", "activities")
        now = (in_front(dump), copies(dump))
        if (now[0] == front or front == "launcher" and "launcher" in now[0]) and len(now[1]) == pages:
            print(f"one copy: {step}: in front {now[0]}, pages of Settings {len(now[1])}")
            return
        time.sleep(0.7)
    print("\n".join(line for line in dump.splitlines() if re.search(r"Hist|Task\{|mResumed", line)))
    raise AssertionError(f"{step}: wanted {front} in front and {pages} pages of Settings, got {now}")


def one_copy():
    """Only one Settings at a time, whatever way in, and Back goes to where the person came from."""
    assert "Success" in adb("install", test_apk())
    caller = f"{PACKAGE}.test"
    names = {"WIFI_SETTINGS": "Wi-Fi", "BLUETOOTH_SETTINGS": "Bluetooth", "SOUND_SETTINGS": "Sound & vibration"}

    def icon():
        # As a launcher starts an app: a new task, reset if needed.
        adb("shell", "am", "start", "-f", "0x10200000", "-a", "android.intent.action.MAIN",
            "-c", "android.intent.category.LAUNCHER", "-n", f"{PACKAGE}/.ScreenActivity")

    def shade(action, *more):
        adb("shell", "am", "start", "-f", "0x10000000", "-a", f"android.settings.{action}", *more, "-p", PACKAGE)

    def other_app(action, how):
        # 0x10008000: the caller itself starts afresh.
        adb("shell", "am", "start", "-f", "0x10008000", "-n", f"{caller}/{PACKAGE}.caller.CallerActivity",
            "--es", "open", f"android.settings.{action}", "--es", "how", how)

    def main_and_a_page():
        icon()
        expect("the icon", PACKAGE, 1)
        wait_for_labels("Settings", "Network & internet")
        key("DPAD_CENTER")
        wait_for_labels("Network & internet", "Wi-Fi")
        expect("a page opened from the main list", PACKAGE, 2)

    # One after another, the older one always left open behind.
    main_and_a_page()
    for action, label in names.items():
        shade(action)
        wait_for_labels(label)
        expect(f"then {label} from the shade", PACKAGE, 1)
    shade("APPLICATION_DETAILS_SETTINGS", "-d", f"package:{caller}")
    wait_for_labels("Caller app", "Notifications")
    expect("then an app's page", PACKAGE, 1)
    shade("APPLICATION_DETAILS_SETTINGS", "-d", f"package:{PACKAGE}")
    wait_for_labels("Settings", "Notifications")
    expect("then another app's page", PACKAGE, 1)
    key("HOME")
    icon()
    wait_for_labels("Settings", "Network & internet")
    expect("then the icon", PACKAGE, 1)
    shade("BLUETOOTH_SETTINGS")
    wait_for_labels("Bluetooth")
    shot("14-one-copy-bluetooth")
    key("BACK")
    expect("Back from a page opened from the home screen's shade", "launcher", 0)

    # The main list: Back leaves at once, also when it was opened from a page's menu.
    main_and_a_page()
    key("BACK")
    expect("Back from the page to the main list", PACKAGE, 1)
    key("BACK")
    expect("Back from the main list", "launcher", 0)
    main_and_a_page()
    key("STAR")
    wait_for_labels("Options", "1  All settings")
    key("DPAD_CENTER")
    wait_for_labels("Settings", "Network & internet")
    expect("All settings in the menu", PACKAGE, 1)
    key("BACK")
    expect("Back from that main list", "launcher", 0)

    # Another app opens a page, each way an app can, with Settings already open somewhere.
    def caller_says(words):
        for _ in range(10):
            said = [n.get("text") for n in screen() if n.get("package") == caller and n.get("text", "").startswith("caller")]
            if said == [words]:
                return
            time.sleep(0.7)
        raise AssertionError(f"the other app says {said}, wanted {words!r}")

    for how in ("plain", "task", "result"):
        main_and_a_page()
        key("HOME")
        other_app("WIFI_SETTINGS", how)
        wait_for_labels("Wi-Fi")
        expect(f"another app opens Wi-Fi ({how})", PACKAGE, 1)
        key("BACK")
        expect(f"Back to that app ({how})", caller, 0)
        caller_says("caller result 0 for 7, times 1" if how == "result" else "caller waiting")
    shot("15-one-copy-back-in-the-other-app")

    # A page that starts itself afresh (after a typed time) still belongs to the one who asked.
    adb("shell", "settings", "put", "secure", "show_ime_with_hard_keyboard", "0")
    adb("shell", "settings", "put", "secure", "night_display_auto_mode", "1")
    other_app("NIGHT_DISPLAY_SETTINGS", "result")
    wait_for_labels("From", "Until")
    type_time(4, "915", 2)
    wait_for_labels("From", "9:15 PM")
    expect("a time typed in a page another app opened for a result", PACKAGE, 1)
    key("BACK")
    expect("Back to that app after typing", caller, 0)
    caller_says("caller result 0 for 7, times 1")
    adb("shell", "settings", "delete", "secure", "night_display_custom_start_time")

    # Android closed Settings meanwhile: the older copy it still knows never comes up.
    def closed_by_android():
        key("HOME")
        expect("home", "launcher", len(copies(adb("shell", "dumpsys", "activity", "activities"))))
        for _ in range(10):
            adb("shell", "am", "kill", PACKAGE)
            if not subprocess.run(["adb", "shell", "pidof", PACKAGE], text=True, capture_output=True).stdout.strip():
                return
            time.sleep(1)
        raise AssertionError("Settings' process didn't end")

    main_and_a_page()
    closed_by_android()
    shade("WIFI_SETTINGS")
    wait_for_labels("Wi-Fi")
    expect("Wi-Fi after Android had closed Settings", PACKAGE, 1)
    key("BACK")
    expect("Back from it", "launcher", 0)
    other_app("WIFI_SETTINGS", "result")
    wait_for_labels("Wi-Fi")
    closed_by_android()
    icon()
    wait_for_labels("Settings", "Network & internet")
    key("BACK")
    expect("Back from the main list, the older page still waiting in the other app", "launcher", 1)
    adb("shell", "am", "start", "-f", "0x10000000", "-n", f"{caller}/{PACKAGE}.caller.CallerActivity")
    expect("the other app again: its older page of Settings is gone", caller, 0)
    adb("uninstall", caller)
    key("HOME")
    print("One Settings at a time: the icon, the shade, app pages and another app in turn; Back always left to where it came from.")


def times():
    """12-hour until 24-hour is chosen, and a time typed on the number keys."""
    adb("shell", "settings", "delete", "system", "time_12_24")
    adb("shell", "settings", "put", "secure", "show_ime_with_hard_keyboard", "0")
    adb("shell", "settings", "put", "secure", "night_display_auto_mode", "1")
    night = "android.settings.NIGHT_DISPLAY_SETTINGS"
    open_page(night)
    wait_for_labels("From", "10:00 PM", "Until", "6:00 AM")
    shot("5-night-light")
    type_time(4, "930", 2)
    wait_for_labels("From", "9:30 PM")
    shot("6-night-light-typed")
    start = adb("shell", "settings", "get", "secure", "night_display_custom_start_time")
    assert start == str((21 * 60 + 30) * 60000), f"start is {start}"
    key("DPAD_RIGHT")
    wait_for_labels("From", "10:00 PM")
    adb("shell", "settings", "put", "system", "time_12_24", "24")
    open_page(night)
    wait_for_labels("From", "22:00", "Until", "06:00")
    adb("shell", "settings", "delete", "system", "time_12_24")

    if os.environ.get("RETAINED_OPTIMIZED") != "1":
        schedules()
    adb("shell", "settings", "put", "global", "auto_time", "0")
    open_page("android.settings.DATE_SETTINGS")
    wait_for_labels("24-hour clock", "OFF")
    for _ in range(7):
        key("DPAD_DOWN")
    seen = labels()
    assert any(re.fullmatch(r"\d{1,2} [AP]M", x) for x in seen), f"no AM/PM hour: {seen}"
    shot("8-date-time")
    adb("shell", "settings", "put", "global", "auto_time", "1")
    print("Times: 12-hour by default, 24-hour when chosen, typed on the number keys.")


def schedules():
    """Do not disturb schedules, with the permission the platform signature gives Settings on the phone.

    The debug APK can't hold it, so the check runs inside the app (ScheduleCheck) and borrows it from
    the emulator's shell. It presses the keys, reads the page, and waits for Android to turn it on.
    """
    assert "Success" in adb("install", test_apk())
    out = subprocess.run(["adb", "shell", "am", "instrument", "-w", f"{PACKAGE}.test/{PACKAGE}.ScheduleCheck"],
                         text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=420).stdout
    print(out)
    Path("shots").mkdir(exist_ok=True)
    for name in ("7-dnd-schedule", "7-dnd-list", "7-dnd-added"):
        subprocess.run(["adb", "pull", f"/sdcard/{name}.png", f"shots/{name}.png"], timeout=40)
    assert "SCHEDULES-OK" in out, "the schedule check failed"
    adb("uninstall", f"{PACKAGE}.test")


def app_page(package):
    open_page("android.settings.APPLICATION_DETAILS_SETTINGS", "-d", f"package:{package}")
    seen = labels()
    for _ in range(9):
        key("DPAD_DOWN")
        seen |= labels()
    return seen


def install_published():
    """The real Authenticator and Messages, from the public releases."""
    for tag, name in (("com.shomer.authenticator-0.1.1", "shomer-authenticator-0.1.1.apk"),
                      ("com.shomer.messages-0.1.4", "shomer-messages-0.1.4.apk")):
        urllib.request.urlretrieve(f"https://github.com/Shomer-TCL/releases/releases/download/{tag}/{name}", name)
        assert "Success" in adb("install", name), name


def apps():
    install_published()
    seen = app_page(AUTHENTICATOR)
    shot("9-authenticator")
    assert {"Force stop", "Disable", "Uninstall", "Permissions"} <= seen and "Protected" not in seen, seen
    seen = app_page(MESSAGES)
    shot("10-messages")
    assert "Protected" in seen and not {"Force stop", "Disable", "Uninstall", "Clear data"} & seen, seen
    print("Authenticator can be managed; Messages stays protected.")


def app_shortcut_confirmations():
    """Intent alone is a safe no-op; Cancel and protected cases never mutate packages."""
    for action, title in (("disable", "Disable app"), ("uninstall", "Uninstall app")):
        open_page("android.settings.APPLICATION_DETAILS_SETTINGS", "-d", f"package:{AUTHENTICATOR}",
                  "--es", "com.shomer.settings.extra.APP_ACTION", action)
        wait_for_labels(title, "Cancel")
        key("DPAD_CENTER")  # Cancel is the initial focus, not the app-changing action.
        assert AUTHENTICATOR in adb("shell", "pm", "list", "packages", "-e")
        open_page("android.settings.APPLICATION_DETAILS_SETTINGS", "-d", f"package:{MESSAGES}",
                  "--es", "com.shomer.settings.extra.APP_ACTION", action)
        wait_for_labels(title, "Not available", "Close")
        key("BACK")
        assert MESSAGES in adb("shell", "pm", "list", "packages", "-e")
    print("Launcher app actions: explicit Cancel-first confirmation, protected app rejection, no package mutation passed.")


def boot_wait():
    subprocess.run(["adb", "wait-for-device"], check=True, timeout=300)
    for _ in range(100):
        r = subprocess.run(["adb", "shell", "getprop", "sys.boot_completed"], text=True, capture_output=True)
        if r.stdout.strip() == "1":
            time.sleep(8)
            return
        time.sleep(3)
    raise AssertionError("the emulator didn't start again")


def settled():
    """The first minute after a start is busy: go on when the home screen is in front and the load has come down."""
    for _ in range(40):
        focus = adb("shell", "dumpsys", "window", "|", "grep", "-E", "mCurrentFocus", "||", "true")
        load = float(adb("shell", "cat", "/proc/loadavg").split()[0])
        if "auncher" in focus and load < 6:
            break
        time.sleep(3)
    print("after the start: load", load, "in front:", focus)


def root():
    subprocess.run(["adb", "root"], timeout=60)
    time.sleep(3)
    subprocess.run(["adb", "wait-for-device"], check=True, timeout=120)


def screen():
    """Everything on the screen now, whichever app draws it."""
    for _ in range(4):
        try:
            adb("shell", "rm", "-f", DEVICE_XML)
            adb("shell", "uiautomator", "dump", DEVICE_XML)
            return [n.attrib for n in ET.fromstring(adb("exec-out", "cat", DEVICE_XML)).iter("node")]
        except (subprocess.SubprocessError, ET.ParseError):
            time.sleep(0.7)
    raise AssertionError("no screen to read")


def evidence(name):
    """A picture, the page's text and the log of what just failed."""
    for what in (
        lambda: shot(name),
        lambda: print("on the screen:", [(n.get("package"), n.get("text"), n.get("focused")) for n in screen()
                                         if n.get("text") or n.get("focused") == "true"]),
        lambda: Path(f"shots/{name}-log.txt").write_text(adb("logcat", "-d", "-t", "3000")),
        lambda: print("\n".join([line for line in adb("logcat", "-d", "-t", "3000").splitlines() if re.search(
            r"ninstall|PackageInstaller|START u0|AndroidRuntime|ANR in|com\.shomer\.settings| Settings|LockSettings|SyntheticPassword|atekeeper|^\s+at |Caused by", line)][-60:])),
    ):
        try:
            what()
        except Exception as error:
            print("evidence missing:", type(error).__name__, error)


def installed(package):
    return f"package:{package}" in adb("shell", "pm", "list", "packages").split()


def uninstall_with_the_keys(press_row):
    """Row 7, then Android's own question: Back leaves the app there, its OK removes it."""
    def question():
        for _ in range(20):
            nodes = screen()
            if any("packageinstaller" in n.get("package", "") and "uninstall this app" in n.get("text", "").lower() for n in nodes):
                return
            time.sleep(0.7)
        raise AssertionError("Android's uninstall question didn't open")

    press_row(7)
    question()
    shot("12-uninstall-question")
    key("BACK")
    wait_for_labels("Uninstall")
    assert installed(AUTHENTICATOR), "removed although Back was pressed"
    press_row(7)
    question()
    for move in (None, "DPAD_RIGHT", "DPAD_RIGHT", "DPAD_DOWN", "DPAD_LEFT"):
        if move:
            key(move)
            time.sleep(0.4)
        if any(n.get("focused") == "true" and n.get("text", "").upper() == "OK" for n in screen()):
            break
    else:
        raise AssertionError("the keys don't reach OK in Android's question")
    key("DPAD_CENTER")
    for _ in range(30):
        if not installed(AUTHENTICATOR):
            break
        time.sleep(1)
    assert not installed(AUTHENTICATOR), "still installed after Uninstall"
    wait_for_labels("Not installed", "Uninstalled.")
    shot("13-uninstalled")


def may(*permissions):
    held = adb("shell", "dumpsys", "package", PACKAGE)
    for p in permissions:
        assert f"android.permission.{p}: granted=true" in held, f"Settings didn't get {p}"


def into_the_system(apk, reader=False):
    """Put the APK where the ROM has it, with the ROM's permissions and Android's own signature."""
    adb("uninstall", PACKAGE)
    root()
    for cmd in (["shell", "avbctl", "disable-verification"], ["disable-verity"]):
        print(subprocess.run(["adb", *cmd], text=True, capture_output=True, timeout=60).stdout)
    adb("reboot")
    boot_wait()
    root()
    print(adb("remount"))
    # The privileged permissions the ROM gives this app (its privapp-permissions-shomer.xml).
    names = ("BLUETOOTH_PRIVILEGED CHANGE_COMPONENT_ENABLED_STATE CHANGE_CONFIGURATION CONTROL_DISPLAY_COLOR_TRANSFORMS "
             "DELETE_PACKAGES FORCE_STOP_PACKAGES MASTER_CLEAR MODIFY_DAY_NIGHT_MODE MODIFY_PHONE_STATE OVERRIDE_WIFI_CONFIG "
             "POWER_SAVER READ_NETWORK_USAGE_HISTORY READ_PRIVILEGED_PHONE_STATE SET_TIME SET_TIME_ZONE TETHER_PRIVILEGED "
             "WRITE_SECURE_SETTINGS").split()
    Path("priv.xml").write_text("<permissions><privapp-permissions package=\"" + PACKAGE + "\">" + "".join(
        f"<permission name=\"android.permission.{n}\"/>" for n in names) + "</privapp-permissions></permissions>")
    adb("shell", "mkdir", "-p", "/system/priv-app/ShomerSettings")
    adb("push", str(apk), "/system/priv-app/ShomerSettings/ShomerSettings.apk")
    adb("push", "priv.xml", "/system/etc/permissions/privapp-permissions-shomer.xml")
    adb("shell", "chmod", "644", "/system/priv-app/ShomerSettings/ShomerSettings.apk", "/system/etc/permissions/privapp-permissions-shomer.xml")
    # Start Android again over the running system, not the whole emulator. On a quick later start of this
    # emulator Android looks for installd before it is up, tries again only after a second, and by then has
    # skipped making the data folders, so an app new in the system image can't be opened ("installd not
    # found; trying again" in run 51611382826). "stop" leaves installd running.
    if not reader:
        # The phone's own list of its parts has no fingerprint or face reader; the emulator's has one.
        adb("shell", "for f in $(grep -lE 'android.hardware.(fingerprint|biometrics)' /*/etc/permissions/*.xml); do "
            "sed -i -E '/android.hardware.(fingerprint|biometrics)/d' $f; echo $f; done")
    adb("shell", "stop")
    adb("shell", "setprop", "sys.boot_completed", "0")
    adb("shell", "start")
    boot_wait()
    root()
    features = adb("shell", "pm", "list", "features")
    assert ("android.hardware.fingerprint" in features) == reader and "biometrics.face" not in features, features
    adb("shell", "wm", "dismiss-keyguard")
    settled()
    assert "/system/priv-app" in adb("shell", "pm", "path", PACKAGE)
    # Made by Android itself, never by this test.
    for folder in ("/data/user_de/0/", "/data/user/0/"):
        print(adb("shell", "ls", "-ld", folder + PACKAGE).strip())
    print("privileged permissions here:", adb("shell", "getprop", "ro.control_privapp_permissions"))
    may("ACCESS_KEYGUARD_SECURE_STORAGE")


def independent_brightness_preferences():
    """Real D-pad UI writes only its respective saved preference; no diagnostic.
    This one-panel Android fixture cannot establish physical cover luminance.
    """
    assert adb("shell", "getprop", "ro.kernel.qemu") == "1"
    adb("shell", "wm", "size", "240x320")
    adb("shell", "wm", "density", "120")
    watched = (
        ("system", "screen_brightness_mode"), ("system", "screen_brightness"),
        ("system", "screen_brightness_float"), ("secure", "shomer_outer_brightness"),
        ("secure", "shomer_outer_shown"),
    )
    def stored():
        return {k: adb("shell", "settings", "get", *k) for k in watched}
    def check_level(inner, outer):
        for _ in range(8):
            values=stored()
            if values[("system", "screen_brightness")]==str(inner) and values[("secure","shomer_outer_brightness")]==str(outer):
                return values
            time.sleep(.5)
        raise AssertionError(f"unexpected brightness preferences: {values}")
    def no_diagnostic():
        seen=labels()
        assert not any("Outer brightness check" in s or "Panel not confirmed" in s or "OK to check" in s for s in seen),seen
    saved=stored()
    try:
        adb("shell","settings","put","system","screen_brightness_mode","0")
        adb("shell","settings","put","system","screen_brightness","3")
        adb("shell","settings","put","secure","shomer_outer_brightness","80")
        # Honor the actual SystemUI support handshake without impersonating a
        # firmware brightness capability; this is a disposable preference fixture.
        adb("shell","settings","put","secure","shomer_outer_shown","shomer")
        time.sleep(3)
        check_level(3,80)
        open_page("android.settings.DISPLAY_SETTINGS")
        wait_for_labels("Display","Brightness")
        key("DPAD_RIGHT")
        check_level(16,80)
        for _ in range(5 if "Adaptive brightness" in labels() else 4):key("DPAD_DOWN")
        wait_for_labels("Wallpapers")
        key("DPAD_CENTER")
        wait_for_labels("Wallpapers")
        for _ in range(2):key("DPAD_DOWN")
        wait_for_labels("Outer screen brightness")
        no_diagnostic()
        key("DPAD_RIGHT")
        check_level(16,90)
        for _ in range(2):key("DPAD_DOWN")
        wait_for_labels("All three screens")
        no_diagnostic()
        key("DPAD_DOWN")
        no_diagnostic()
        open_page("android.settings.DISPLAY_SETTINGS")
        wait_for_labels("Display","Brightness")
        key("DPAD_LEFT")
        check_level(3,90)
        print("PASS: real Settings inner and outer slider preferences are independent; no diagnostic row.")
    finally:
        for (ns,name),value in saved.items():
            if value in ("null",""):adb("shell","settings","delete",ns,name)
            else:adb("shell","settings","put",ns,name,value)


def manage_an_app():
    """The rows of an app's page, for real."""
    def press_row(row, times=1):
        key(row)
        for _ in range(times):
            key("DPAD_CENTER")
            time.sleep(1)

    def running():
        return subprocess.run(["adb", "shell", "pidof", AUTHENTICATOR], text=True, capture_output=True).stdout.strip()

    page = ("android.settings.APPLICATION_DETAILS_SETTINGS", "-d", f"package:{AUTHENTICATOR}")
    adb("shell", "monkey", "-p", AUTHENTICATOR, "-c", "android.intent.category.LAUNCHER", "1")
    time.sleep(3)
    assert running(), "Authenticator didn't start"
    open_page(*page)
    press_row(5, 2)
    wait_for_labels("Stopped.")
    assert not running(), "still running after Force stop"
    open_page(*page)
    press_row(6, 2)
    wait_for_labels("Enable")
    shot("11-disabled")
    assert AUTHENTICATOR in adb("shell", "pm", "list", "packages", "-d")
    press_row(5)
    wait_for_labels("Disable")
    assert AUTHENTICATOR not in adb("shell", "pm", "list", "packages", "-d")
    open_page(*page)
    uninstall_with_the_keys(press_row)
    assert MESSAGES in adb("shell", "pm", "list", "packages")
    print("As the ROM's system app: Force stop, Disable, Enable and Uninstall each did it.")


PIN_4 = "7305"
PIN_16 = "9184736250718264"
WRONG = "6611"


def digits(text):
    adb("shell", "input", "keyevent", *[f"KEYCODE_{d}" for d in text])


def answer(prompt, text):
    """Types into the field that asks for [prompt], and OK."""
    wait_for_labels(prompt)
    digits(text)
    key("DPAD_CENTER")
    time.sleep(1.5)


def is_the_pin(pin):
    """Asks Android itself, not our page."""
    return "verified successfully" in adb("shell", "locksettings", "verify", "--old", pin, "2>&1", "||", "true")


def has_a_lock():
    """Asks Android's lock service: without a PIN given, "verify" is only right where there is no lock."""
    return "verified successfully" not in adb("shell", "locksettings", "verify", "2>&1", "||", "true")


def keyguard():
    """(on the screen, asks for a PIN). The second one is only what the window manager last heard: from a start on it says
    true until somebody asks it again. Whether there is a lock now: has_a_lock."""
    text = adb("shell", "dumpsys", "window", "policy")
    part = text[text.index("KeyguardServiceDelegate"):]
    return tuple(re.search(rf"\b{what}=(true|false)", part).group(1) == "true" for what in ("showing", "secure"))


def unlock(pin):
    """The lock screen: a wrong PIN leaves it closed, the right one opens it."""
    assert keyguard() == (True, True), keyguard()
    for typed, stays in ((WRONG, True), (pin, False)):
        adb("shell", "wm", "dismiss-keyguard")
        time.sleep(3)
        digits(typed)
        key("ENTER")
        for _ in range(10):
            time.sleep(1)
            if keyguard()[0] == stays:
                break
        if stays:
            time.sleep(2)
            shot("21-lock-screen")
        assert keyguard()[0] == stays, f"lock screen there: {keyguard()[0]}, expected {stays}"


def lock_and_wake():
    key("SLEEP")
    time.sleep(3)
    key("WAKEUP")
    time.sleep(2)


SECURITY = "android.settings.LOCK_SCREEN_SETTINGS"
NEW, AGAIN, CURRENT = "New PIN, 4 to 16 digits", "The same PIN again", "The current PIN"


def press(row):
    key(row)
    key("DPAD_CENTER")
    time.sleep(1)


def first_pin(pin):
    open_page(SECURITY)
    wait_for_labels("Set a PIN")
    press(1)
    answer(NEW, pin)
    answer(AGAIN, pin)


def change(old, pin):
    press(1)
    answer(CURRENT, old)
    answer(NEW, pin)
    answer(AGAIN, pin)


def update_over(apk):
    """The road of a phone that is in use: the ROM's Settings is in the system, the new one comes as an update."""
    first_pin(PIN_4)
    shot("19-old-version")
    print("the ROM's version:", labels(), "Android has the PIN:", is_the_pin(PIN_4))
    wait_for_labels("Set a PIN")
    assert not is_the_pin(PIN_4)
    assert "Success" in adb("install", "-r", str(apk))
    assert "/data/app/" in adb("shell", "pm", "path", PACKAGE)
    print("Updated over the ROM's version.")


class Agent:
    """Hands commands to Agent.java inside the emulator: the Store, as the phone's owner, has Android stop adb."""
    def __init__(self):
        self.lock, self.last, self.waiting, self.answers = threading.Condition(), 0, None, {}
        me = self

        class Talk(http.server.BaseHTTPRequestHandler):
            def reply(self, data=b"", job=None):
                self.send_response(200)
                if job is not None:
                    self.send_header("X-Id", str(job))
                self.send_header("Content-Length", str(len(data)))
                self.end_headers()
                self.wfile.write(data)

            def do_GET(self):
                with me.lock:
                    me.lock.wait_for(lambda: me.waiting, 20)
                    job = me.waiting
                self.reply(job[1], job[0]) if job else self.reply()

            def do_POST(self):
                data = self.rfile.read(int(self.headers["Content-Length"]))
                m = re.search(r"id=(\d+)&rc=(\d+)", self.path)
                with me.lock:
                    me.answers[int(m[1])] = (int(m[2]), data)
                    if me.waiting and me.waiting[0] == int(m[1]):
                        me.waiting = None
                    me.lock.notify_all()
                self.reply()

            def log_message(self, *args):
                pass

        threading.Thread(target=http.server.ThreadingHTTPServer(("0.0.0.0", 5701), Talk).serve_forever, daemon=True).start()

    def adb(self, what, *rest):
        assert what in ("shell", "exec-out", "logcat"), what
        line = " ".join(rest) if what != "logcat" else "logcat " + " ".join(f"'{a}'" for a in rest)
        with self.lock:
            self.last += 1
            n = self.last
            self.waiting = (n, line.encode())
            self.lock.notify_all()
            if not self.lock.wait_for(lambda: n in self.answers, 60):
                self.waiting = None
                raise subprocess.TimeoutExpired(line, 60)
            rc, out = self.answers.pop(n)
        if rc:
            raise subprocess.CalledProcessError(rc, line, out)
        return out


def remove(pin):
    open_page(SECURITY)
    press(2)
    answer(CURRENT, pin)


def no_lock_now():
    assert not has_a_lock(), "Android still has a lock"
    lock_and_wake()
    print("no lock: after waking:", keyguard())
    adb("shell", "wm", "dismiss-keyguard")
    for _ in range(10):
        time.sleep(1)
        if not keyguard()[0]:
            return
    shot("23-still-locked")
    raise AssertionError(f"the screen doesn't open without a PIN: {keyguard()}")


def storage_open():
    for _ in range(40):
        if "RUNNING_UNLOCKED" in adb("shell", "dumpsys", "user"):
            return
        time.sleep(2)
    raise AssertionError("the phone's storage stayed closed")


def stopped_halfway():
    """On an Android with a fingerprint reader: Settings doesn't begin what can't end, and what a removal that stops halfway leaves."""
    adb("push", "agent.jar", "/data/local/tmp/agent.jar")
    adb("shell", "chmod", "644", "/data/local/tmp/agent.jar")
    uid = re.search(r"userId=(\d+)", adb("shell", "dumpsys", "package", PACKAGE)).group(1)

    def ask(new, old):
        said = adb("shell", f"su {uid} sh -c 'CLASSPATH=/data/local/tmp/agent.jar app_process /system/bin com.shomer.test.LockCall {new} {old}'").strip()
        print("asked directly:", said)
        return said

    print("before anything:", keyguard(), "a lock:", has_a_lock())
    first_pin(PIN_4)
    shot("40-reader-set")
    wait_for_labels("Set a PIN", "Android didn't take the PIN: it lists a fingerprint reader")
    print("after the refused PIN:", keyguard(), "a lock:", has_a_lock())
    no_lock_now()
    assert "answer: true" in ask(PIN_4, "none")
    assert has_a_lock() and is_the_pin(PIN_4)
    remove(PIN_4)
    shot("41-reader-remove")
    wait_for_labels("Remove the PIN", "Android didn't remove the PIN: it lists a fingerprint reader")
    assert is_the_pin(PIN_4)
    lock_and_wake()
    unlock(PIN_4)
    print("With a fingerprint reader Settings leaves the lock as it is.")

    assert "USE_BIOMETRIC" in ask("none", PIN_4)
    print("halfway:", "a lock:", has_a_lock(), "Android has it:", is_the_pin(PIN_4))
    assert "answer: true" in ask(PIN_4, PIN_4)
    assert is_the_pin(PIN_4)
    lock_and_wake()
    unlock(PIN_4)
    print("Halfway, then the same PIN set again: the lock screen opens with it.")

    assert "USE_BIOMETRIC" in ask("none", PIN_4)
    adb("logcat", "-c")
    lock_and_wake()
    adb("shell", "wm", "dismiss-keyguard")
    time.sleep(3)
    digits(PIN_4)
    key("ENTER")
    time.sleep(10)
    shot("42-halfway-lock-screen")
    print("halfway, the right PIN on the lock screen: still locked:", keyguard()[0])
    print(adb("logcat", "-d", "-s", "AndroidRuntime:E", "LockSettingsService:*", "SyntheticPasswordManager:*")[:4000])
    assert "answer: true" in ask(PIN_4, PIN_4)
    time.sleep(5)
    lock_and_wake()
    unlock(PIN_4)
    print("After the same PIN was set again the lock screen opens.")


def store_is_owner():
    """The published Store as device owner, as on the phone, and then the PIN."""
    global agent
    apk = "shomer-store-0.1.3.apk"
    urllib.request.urlretrieve(f"https://github.com/Shomer-TCL/releases/releases/download/com.shomer.store-0.1.3/{apk}", apk)
    assert "Success" in adb("install", apk)
    root()
    adb("push", "agent.jar", "/data/local/tmp/agent.jar")
    new = Agent()
    adb("shell", "setsid nohup sh -c 'echo $$ > /acct/cgroup.procs; CLASSPATH=/data/local/tmp/agent.jar exec app_process "
        "/system/bin com.shomer.test.Agent' >/data/local/tmp/agent.log 2>&1 </dev/null &")
    assert new.adb("shell", "id", "-u").strip() == b"0"
    agent = new
    print(adb("shell", "dpm", "set-device-owner", "com.shomer.store/.core.AdminReceiver"))
    for _ in range(20):
        if "no_install_apps" in adb("shell", "dumpsys", "user"):
            break
        time.sleep(2)
    else:
        raise AssertionError("the Store didn't lock installs")
    owner = adb("shell", "dumpsys", "device_policy")
    assert "com.shomer.store" in owner[owner.index("Device Owner"):][:300]
    first_pin(PIN_4)
    shot("30-owner-pin-set")
    wait_for_labels("PIN set", "Change the PIN")
    assert is_the_pin(PIN_4)
    change(PIN_4, PIN_16)
    wait_for_labels("PIN set")
    assert is_the_pin(PIN_16)
    lock_and_wake()
    unlock(PIN_16)
    remove(PIN_16)
    wait_for_labels("no screen lock now", "Set a PIN")
    no_lock_now()
    # Android starts again; the helper isn't part of it and stays. (A whole restart is in screen_lock.)
    adb("shell", "setprop sys.boot_completed 0; stop; sleep 2; start")
    for _ in range(80):
        time.sleep(3)
        if adb("shell", "getprop", "sys.boot_completed").strip() == "1":
            break
    else:
        raise AssertionError("Android didn't start again")
    time.sleep(15)
    settled()
    storage_open()
    no_lock_now()
    first_pin(PIN_4)
    wait_for_labels("PIN set", "Change the PIN")
    lock_and_wake()
    unlock(PIN_4)
    remove(PIN_4)
    wait_for_labels("no screen lock now", "Set a PIN")
    print("PIN with the Store as device owner: set, changed, unlocked with, removed; no lock after Android started again; set and removed again.")


def screen_lock():
    """Security > Set a PIN, with the keys, as on the phone: set, change, lock, restart, remove, and why it failed."""
    may("CREATE_USERS", "STORAGE_INTERNAL")
    first_pin(PIN_4)
    shot("20-pin-set")
    print("after the first PIN:", labels(), "Android has it:", is_the_pin(PIN_4))
    wait_for_labels("PIN set", "Change the PIN", "Remove the PIN")
    assert is_the_pin(PIN_4) and not is_the_pin(WRONG)
    change(WRONG, PIN_16)
    wait_for_labels("wrong current PIN")
    assert is_the_pin(PIN_4), "changed with a wrong current PIN"
    change(PIN_4, PIN_16)
    wait_for_labels("PIN set")
    assert is_the_pin(PIN_16)
    lock_and_wake()
    unlock(PIN_16)
    print("PIN: set with 4 digits, changed to 16, a wrong one refused, the lock screen opens with it.")

    adb("reboot")
    boot_wait()
    time.sleep(15)
    key("WAKEUP")
    unlock(PIN_16)
    storage_open()
    settled()
    open_page(SECURITY)
    press(2)
    answer(CURRENT, WRONG)
    wait_for_labels("wrong PIN", "Remove the PIN")
    assert is_the_pin(PIN_16)
    press(2)
    answer(CURRENT, PIN_16)
    wait_for_labels("no screen lock now", "Set a PIN")
    shot("22-pin-removed")
    no_lock_now()
    print("PIN: opens the phone after a restart; a wrong one doesn't remove it, the right one does.")
    adb("reboot")
    boot_wait()
    time.sleep(15)
    storage_open()
    settled()
    no_lock_now()
    first_pin(PIN_4)
    wait_for_labels("PIN set", "Change the PIN")
    assert is_the_pin(PIN_4)
    lock_and_wake()
    unlock(PIN_4)
    remove(PIN_4)
    wait_for_labels("no screen lock now", "Set a PIN")
    no_lock_now()
    print("PIN: after the removal no lock at wake or after a restart; a new one can be set, opens the phone, and goes again.")

    # Two real refusals: the page must say why, and no PIN may be set by them.
    root()

    def refused(name, *words):
        first_pin(PIN_4)
        time.sleep(3)
        shot(name)
        seen = labels()
        print(name, seen)
        said = " ".join(t for t in seen if "didn't take the PIN" in t)
        assert said and "Set a PIN" in seen and all(w in said for w in words), seen
        assert PIN_4 not in said

    adb("shell", "settings", "put", "secure", "user_setup_complete", "0")
    adb("shell", "settings", "put", "secure", "secure_frp_mode", "1")
    refused("23-refused-setup", "the phone isn't set up yet")
    adb("shell", "settings", "put", "secure", "user_setup_complete", "1")
    adb("shell", "settings", "put", "secure", "secure_frp_mode", "0")
    adb("shell", "stop", "gatekeeperd")
    time.sleep(2)
    refused("24-refused-lock-chip", ":")
    adb("shell", "start", "gatekeeperd")
    log = adb("logcat", "-d", "-s", "Settings:*", "AndroidRuntime:*")
    assert PIN_4 not in log and PIN_16 not in log, "a PIN is in the log"
    assert "SecurityException: " in log and "factory reset" in log, "Android's own words aren't in the log"
    assert "Process: " + PACKAGE not in log, log[-3000:]
    print("PIN: when Android refuses, the page and the log say why, without the PIN.")


def wallpaper_isolation_probes():
    assert "Success" in adb("install", test_apk())
    output = adb("shell", "am", "instrument", "-w", "-e", "outerIsolation", "true", f"{PACKAGE}.test/{PACKAGE}.ScheduleCheck")
    print(output)
    assert "OUTER-ISOLATION-OK" in output, output
    adb("uninstall", f"{PACKAGE}.test")
    assert "Success" in adb("install", "wallpaper-probe.apk")
    report = adb("shell", "am", "instrument", "-w", "com.shomer.wallpaperprobe/.Probe")
    print(report)
    assert "NATIVE-WALLPAPER-OK" in report, report
    adb("uninstall", "com.shomer.wallpaperprobe")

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
    part = os.environ.get("PART")
    if part == "wallpaper":
        wallpaper_isolation_probes()
        return
    if part in ("lock", "owner", "half"):
        adb("shell", "wm", "size", "240x320")
        adb("shell", "wm", "density", "120")
    else:
        if os.environ.get("RETAINED_OPTIMIZED") != "1":
            wallpaper_isolation_probes()
        favorites_button()
        one_copy()
        times()
        apps()
        app_shortcut_confirmations()
    new = Path("platform-signed.apk")
    if part == "lock":
        into_the_system(Path("old-platform-signed.apk"))
        update_over(new)
        screen_lock()
        return
    into_the_system(new, reader=part == "half")
    if part == "half":
        stopped_halfway()
        return
    if part == "owner":
        store_is_owner()
        return
    if os.environ.get("RETAINED_OPTIMIZED") == "1":
        open_page("android.settings.ZEN_MODE_SETTINGS")
        wait_for_labels("Do not disturb")
        for _ in range(40):
            key("DPAD_DOWN")
        wait_for_labels("Add a schedule")
        key("DPAD_CENTER")
        wait_for_labels("Night")
        key("DPAD_CENTER")
        wait_for_labels("Starts", "10:00 PM", "Ends", "7:00 AM next day")
        shot("optimized-dnd-schedule")
    independent_brightness_preferences()
    manage_an_app()
    screen_lock()


if __name__ == "__main__":
    try:
        main()
    except BaseException:
        evidence("99-failed")
        raise
