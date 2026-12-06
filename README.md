# Shomer Settings

The phone's settings for Shomer on the TCL Flip 2 (Android 11, 240x320, keypad and D-pad).
Package `com.shomer.settings`, a platform-signed priv-app in the Shomer image; it answers the
standard `android.settings.*` intents in place of the stock app.

Kosher by design: no browser or web links, no accounts or sign-in, no developer options or USB
debugging, no unknown sources, no VPN, and no page that can see, stop or change the device
admin / MDM or the filter, store and launcher apps.

## Build

    ./build.sh :app:assembleDebug

(JDK 17, Android SDK in `local.properties`, Gradle 8.14.)

## Credits and licence

A fork of [settings9](https://github.com/NineTailsFlip/settings9) and
[nine-core](https://github.com/NineTailsFlip/nine-core) by NineTailsFlip, with their history
kept. GPL-3.0; see [LICENSE](LICENSE) and [NOTICE](NOTICE).
