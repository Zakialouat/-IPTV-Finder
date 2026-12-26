# IPTV Finder

Android application for loading user-supplied M3U playlists and playing their streams inside the app.

## Features
- Load an M3U playlist from an HTTP or HTTPS URL.
- Display parsed channel names.
- Play a selected stream using the built-in Media3 player.
- Build a debug APK with GitHub Actions.

## Legal use
Use only playlists and streams that you own or are explicitly authorized to access. This project does not contain IPTV credentials, private server databases, or bundled channel sources.

## Build
Open this repository in Android Studio, or run:

```bash
gradle assembleDebug
```

The APK is generated at `app/build/outputs/apk/debug/app-debug.apk`.

GitHub Actions can build it from the Actions tab using **Build Android APK**.
