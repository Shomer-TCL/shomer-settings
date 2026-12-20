# Shomer Settings

The phone's settings for Shomer on the TCL Flip 2 (Android 11, 240x320, keypad and D-pad).
Package `com.shomer.settings`, a platform-signed priv-app in the Shomer image; it answers the
standard `android.settings.*` intents in place of the stock app.

Kosher by design: no browser or web links, no accounts or sign-in, no developer options or USB
debugging, no unknown sources, no VPN, and no page that can see, stop or change the device
admin / MDM or the filter, store and launcher apps.

## ROM integration

- **Package:** `com.shomer.settings`. Install as a platform-signed privileged system app in
  `/system/priv-app/ShomerSettings/`; the fully privileged controls are not supported by a normal sideload.
- Put `privapp-permissions-com.shomer.settings.xml` on the same system partition as the APK. See
  [ROM integration](docs/ROM-INTEGRATION.md) for the permission list and the stock Settings activities that
  Android still needs. Do not remove stock Settings or make Settings assume a new package identity.
- Calls require the Shomer Phone settings provider. Car apps require the same-signed wired AARE provider.
  Settings only accesses `com.shomer.aare` through its protected IPC contract. A provider that fails identity,
  signer or permission validation is not used.

## Build and test

Use JDK 17 and Android SDK 34. The checked-in Gradle wrapper is the source of truth:

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

The Settings tests workflow builds a debug APK, runs JVM/host UI tests, and opens the debug app on a disposable
Android 11 emulator to navigate a read-only settings page. That stock test does not validate privileged ROM
controls or the installed Phone/AARE services. Keep release builds, platform signing, and distribution manual.

## Credits and licence

A fork of [settings9](https://github.com/NineTailsFlip/settings9) and
[nine-core](https://github.com/NineTailsFlip/nine-core) by NineTailsFlip, with their history
kept. GPL-3.0; see [LICENSE](LICENSE) and [NOTICE](NOTICE).
