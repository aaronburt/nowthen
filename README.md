# NowThen

When this happens, then do that. An open-source Android app that runs automations on your phone, with no account and no server of ours.

- **When:** shake, turn over, movement, steps, light, closeness, charger, battery, Wi-Fi, Bluetooth, time of day, heart rate and steps through Health Connect, or a message over ntfy, MQTT or WebSocket.
- **Only if:** the time, the Wi-Fi network, charging or battery level.
- **Then:** send a webhook, show a notification, open an app, set the volume, change Do Not Disturb or play a loud sound.

It speaks plain HTTP, MQTT, ntfy and WebSocket, so n8n, Home Assistant and anything else that does can work with it. A message can only start a rule you have already made. It can't change one.

## Install

Get the APK from [Releases](https://github.com/aaronburt/nowthen/releases) and open it on your phone. This is an early version, so expect rough edges.

## Build

You need JDK 21 and the Android SDK (platform 36).

    ./gradlew :app:assembleDebug
    ./gradlew :app:testDebugUnitTest

## Release

Raise `versionCode` and `versionName` in `app/build.gradle.kts`, then push a tag that matches, such as `v0.1.0`, or publish a release with that tag on GitHub. GitHub Actions tests it, signs it and publishes the release. It needs two repository secrets: `SIGNING_KEY` (the keystore, base64) and `SIGNING_KEY_PASSWORD`.

Android 12 or later. Licensed under the GPL, version 3.
