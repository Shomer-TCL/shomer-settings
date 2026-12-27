# What Shomer Settings covers

Every page, what it does, and what is left out on purpose. Shomer Settings replaces the stock
Settings app on the TCL Flip 2 (Android 11): it answers the `android.settings.*` intents
(docs/ROM-INTEGRATION.md), so apps, the launcher's quick tiles and the phone app all land here.

Every switch that a phone-management restriction (`UserManager.DISALLOW_*`, set by the filter or
an MDM) covers asks first and says "locked on this phone" instead of changing it.

## Pages

| Page | What it has |
|---|---|
| Network & internet | Wi-Fi, mobile network, hotspot & tethering, data usage, airplane mode |
| Wi-Fi | on/off, networks, join with a password, saved networks, forget |
| Mobile network | mobile data, roaming, data usage, SIM cards |
| SIM cards | each SIM's name (rename), carrier and number; with two SIMs, which one for data, calls and texts |
| Hotspot & tethering | Wi-Fi hotspot on/off, connected devices, name, security (WPA2, WPA2/WPA3, WPA3, open), password, show password, share with a QR code, band, hide the name, turn off when nobody's on, devices allowed; USB tethering; Bluetooth tethering; data used |
| Data usage | this month's mobile and Wi-Fi totals, Data saver, the day the month starts, the apps that used most |
| Bluetooth | on/off, the phone's name, paired devices (connect, forget), pair a new device |
| Calls | the Shomer phone app's options (open the flip to answer, close it to end, answer with, record calls, speed dial, tone length), ringtone and vibrate, SIM for calls, the carrier's caller ID, call waiting, forwarding, voicemail, fixed dialing numbers |
| Apps | every app (system apps from the menu); an app's page: open, notifications, permissions, force stop, disable, uninstall, clear data (the Store does that one). The core apps (the Store's protected list) and Android's own show "Protected" and nothing else |
| Notifications | Do not disturb, the lock screen and its contents, per-app (on the app's page) |
| Do not disturb | on/off, what it silences, for how long, who can still reach you (calls, repeat callers, messages, conversations, starred contacts), sounds that still play, how silenced notifications show, schedules (name, times, days, an alarm ends it, delete) |
| Sound & vibration | ring / vibrate / silent, five volumes, ringtone, notification and alarm sounds, vibrate when ringing, keypad tones |
| Keypad & flip | key sounds, key vibration, dial pad tones, lock and unlock sound, power key ends a call, which app the Favorites button opens, typing, the flip's call options, charging sound |
| Display | brightness, adaptive brightness, screen timeout, theme (light or dark), Night Light, auto-rotate, text size, stay on while charging |
| Battery | charge, Battery saver, percentage in the status bar |
| Storage | used and free, apps, files |
| Security | set, change or remove the screen-lock PIN; show passwords |
| Location | use location |
| Emergency | the network's emergency numbers, emergency information, wireless emergency alerts |
| Accessibility | high-contrast text, color inversion, remove animations, accessibility services |
| System | languages, keyboard and K9 layouts, date and time (automatic, zone, by hand, 12-hour unless 24-hour is chosen), reset |
| About phone | name, model, versions, phone number, IMEI, IP address, uptime |
| Search settings | find a page by any word (`*` on any page) |

## Left out on purpose

These could switch the filter or the phone's management off, or reach the internet around them:

- Device admin, device owner and profile owner pages; work profile; accounts
- Unknown sources, developer options, USB debugging and ADB
- VPN and a private DNS editor; access point names (APN)
- Android's own permission manager (per-permission lists, location app access): an app's own
  permissions are on its page, and only for apps that aren't part of the phone
- Stopping, disabling or clearing the filter, the management, the store, the launcher or any
  system app
- The default-app picker; a browser or any web link
- The SIM-PIN page and any other page in the stock app (its Up arrow leads to the rest of it);
  the stock app stays installed but hidden, for the dialogs Android starts itself
- Reset when the phone is managed (it would wipe the management off)
- WPS push-button for the hotspot: Android 11 has none; a QR code does the same job
