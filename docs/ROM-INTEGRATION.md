# Putting Shomer Settings in the image

Shomer Settings (`com.shomer.settings`) goes in the Shomer image as a privileged app signed with
the platform key, in `/system/priv-app/ShomerSettings/ShomerSettings.apk`.

## Why it opens in place of the stock app

Its page activity answers every `android.settings.*` action it has a page for, at intent-filter
priority 10, above the stock app's. Android only honours a priority above 0 for a
privileged app, which this is, so `startActivity(new Intent(Settings.ACTION_WIFI_SETTINGS))` from
any app, the launcher's quick tiles included, opens Shomer Settings with no chooser.

## The stock Settings app

It stays in the image, because Android itself starts some of its dialogs (the Bluetooth pairing
PIN, confirming the screen lock, `FallbackHome` before the first unlock). Shomer Settings hides
its launcher entry when it first runs (`StockSettings.hideLauncherEntry`), and the Shomer launcher
hides `com.android.settings` too. No page here links into it: each of its pages has an Up arrow
into the rest of it, where the pages we leave out on purpose live.

The old `org.shomer.settings` app, if an older image has it, should be dropped: two apps
answering the same actions at the same priority bring back the chooser.

## Privileged permissions

`/system/etc/permissions/privapp-permissions-com.shomer.settings.xml`:

```xml
<?xml version="1.0" encoding="utf-8"?>
<permissions>
    <privapp-permissions package="com.shomer.settings">
        <permission name="android.permission.WRITE_SECURE_SETTINGS"/>
        <permission name="android.permission.CHANGE_CONFIGURATION"/>
        <permission name="android.permission.SET_TIME"/>
        <permission name="android.permission.SET_TIME_ZONE"/>
        <permission name="android.permission.NETWORK_SETTINGS"/>
        <permission name="android.permission.NETWORK_AIRPLANE_MODE"/>
        <permission name="android.permission.BLUETOOTH_PRIVILEGED"/>
        <permission name="android.permission.READ_PRIVILEGED_PHONE_STATE"/>
        <permission name="android.permission.MODIFY_PHONE_STATE"/>
        <permission name="android.permission.ACCESS_KEYGUARD_SECURE_STORAGE"/>
        <permission name="android.permission.MANAGE_NOTIFICATIONS"/>
        <permission name="android.permission.MODIFY_DAY_NIGHT_MODE"/>
        <permission name="android.permission.CONTROL_DISPLAY_COLOR_TRANSFORMS"/>
        <permission name="android.permission.DEVICE_POWER"/>
        <permission name="android.permission.POWER_SAVER"/>
        <permission name="android.permission.FORCE_STOP_PACKAGES"/>
        <permission name="android.permission.CLEAR_APP_USER_DATA"/>
        <permission name="android.permission.DELETE_PACKAGES"/>
        <permission name="android.permission.CHANGE_COMPONENT_ENABLED_STATE"/>
        <permission name="android.permission.GRANT_RUNTIME_PERMISSIONS"/>
        <permission name="android.permission.MASTER_CLEAR"/>
        <permission name="android.permission.TETHER_PRIVILEGED"/>
        <permission name="android.permission.OVERRIDE_WIFI_CONFIG"/>
        <permission name="android.permission.READ_NETWORK_USAGE_HISTORY"/>
    </privapp-permissions>
</permissions>
```

The platform key covers the signature permissions; this file covers the privileged ones. When the
image enforces privapp permissions (`ro.control_privapp_permissions=enforce`), a missing line
stops the phone from booting, so keep it in step with the manifest. `CREATE_USERS` and
`STORAGE_INTERNAL` (the screen lock) are signature permissions only and need no line here.

The image must not list a fingerprint or face reader (`android.hardware.fingerprint`,
`android.hardware.biometrics.face`); the phone's own list has none. With one, Android 11 only lets its
own system user remove a screen lock, so Settings then doesn't set or remove a PIN.

## The Shomer phone app

The Calls page reads and writes the phone app's own options (open the flip to answer, close to
end, record calls, speed dial) through its provider `content://com.shomer.phone.settings/options`,
guarded by `com.shomer.phone.permission.CALL_SETTINGS` (signature|privileged). Both apps signed
with the platform key is enough. Needs the phone app from DumberKit-Phone commit 30f6856 or later.

## The Shomer car launcher

AARE is optional. Install the `com.shomer.aare` variant alongside Settings as same-platform-signed ROM apps.
Settings reads and writes `content://com.shomer.aare.carapps/apps` and reads `content://com.shomer.aare.carapps/state`;
both operations require `com.shomer.aare.permission.CAR_APPS` (signature|privileged).
Settings checks the provider owner, both permission names, its grant, and the shared signing identity.
No other car provider is used. On a fresh image, choose the apps you want in **Car apps**.
