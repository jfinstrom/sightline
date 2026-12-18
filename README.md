<p align="center">
	<img src="docs/sightline-logo.png" alt="Sightline Logo" width="240" />
</p>

# Sightline

A live host-phone viewfinder and camera controller for **Android XR intelligent eyewear** (such as audio-only / displayless smart glasses) paired with a compatible Android host phone, built with Jetpack Compose, Material 3, Jetpack Projected (`androidx.xr.projected`), and CameraX.

It should work with any intelligent eyewear device that supports the Android XR Jetpack Projected and CameraX SDKs.

> [!WARNING]
> **Certified AI Slop Notice (Now Actually Built & Run!)**
>
> Treat this repository as **experimental, vibe-coded AI slop**. It was written and debugged by an AI coding assistant against alpha Android XR APIs (`androidx.xr.projected:projected:1.0.0-alpha16`).
>
> - **What's real:** It compiles cleanly in CI and locally, passes Android Lint, installs via ADB, and has been run on real hardware with live camera streaming from paired glasses.
> - **What's still slop:** Expect rough edges, alpha SDK breaking changes, untested device combinations, and quirky error handling.
> - Do **not** ship this to production, rely on it for anything critical, or treat it as official Android XR / vendor guidance.

## Tested Hardware

- **Host Phone:** Pixel 11 running Android 17
- **Intelligent Eyewear:** Warby Parker Reid glasses

Other Android 16+ (API 36 / `BAKLAVA`) phones and Android XR intelligent eyewear devices supporting Jetpack Projected should work, but have not been tested.

## What It Does

For audio-only or displayless intelligent eyewear, Sightline keeps the entire viewfinder UI on the host phone while streaming the camera feed from the paired glasses over Jetpack Projected:

- **Projected Connection Monitoring** (`ProjectedSessionMonitor.kt`): Observes `ProjectedContext.isProjectedDeviceConnected(...)` with `distinctUntilChanged()` and `collectLatest`. Creates a projected context only while connected, immediately tears down CameraX on disconnect, and acquires a fresh projected context on reconnect.
- **Device-Scoped Permissions & Companion Policy** (`MainActivity.kt`, `ProjectedAnchorActivity.kt`): Requests runtime `CAMERA` / `RECORD_AUDIO` permissions for both the host phone and the glasses' virtual `deviceId`, and declares a non-launcher `XR_PROJECTED` anchor activity required by Android XR Glasses Companion to authorize virtual camera frame delivery.
- **Host-Phone Media & Prefs** (`ProjectedContext.createHostDeviceContext`): Keeps `MediaStore` writes (`Pictures/Sightline`, `Movies/Sightline`), `SharedPreferences`, and UI resources bound to the host phone context rather than `applicationContext`.
- **Per-Device CameraX Binding** (`GlassesCameraController.kt`): Uses `LifecycleCameraProvider.createInstance(projectedContext, config)` instead of the process-wide `ProcessCameraProvider` singleton so reconnects with a new virtual `deviceId` don't get stuck on a stale context, aligns Photo/Video streams to a matching `4:3` aspect ratio for virtual camera compatibility, and surfaces `CameraState` errors in the UI.
- **Phone Viewfinder UI** (`ViewfinderScreen.kt`):
	- Full-screen Compose `PreviewView` with pinch-to-zoom and zoom pill when `zoomState` is supported.
	- Bottom control bar with connection status pill (`Connected` / `Waiting for glasses` / `Reconnecting`), tactile shutter button (haptic feedback + optional brief chime cue), runtime-discovered exposure compensation slider, and Photo / Video mode toggle (behind `FeatureFlags.ENABLE_VIDEO_CAPTURE`, with graceful fallback to Photo mode if `VideoCapture` is unsupported).
	- Runtime permission handling for `CAMERA` and `RECORD_AUDIO`, plus empty/reconnecting/error states.

## Requirements

- **Host Phone**: Android 16 (API 36 / `BAKLAVA`) or higher with the Android XR projected runtime / Glasses Companion installed.
- **Intelligent Eyewear**: Any paired Android XR glasses supporting Jetpack Projected camera access (or the Android XR AI Glasses emulator).
- **Toolchain**: JDK 17+, Gradle 9.3.1+, Android SDK Platform 37 (`compileSdk = 37`).

## Project Layout

```text
sightline/
├── .github/workflows/
│   ├── android-ci.yml                  # Debug APK + Android Lint on push / PR
│   └── release.yml                     # Unsigned release + debug APKs on v* tags
├── app/
│   ├── build.gradle.kts
│   └── src/main/
│       ├── AndroidManifest.xml
│       └── java/dev/sightline/app/
│           ├── FeatureFlags.kt
│           ├── GlassesCameraController.kt
│           ├── MainActivity.kt
│           ├── ProjectedAnchorActivity.kt
│           ├── ProjectedSessionMonitor.kt
│           └── ViewfinderScreen.kt
├── build.gradle.kts
├── settings.gradle.kts
├── LICENSE                             # MIT
└── README.md
```

## Building

### GitHub Actions (Recommended for Zero Local Setup)

Push this repo to GitHub:

- **CI Build (`android-ci.yml`)**: Automatically runs `assembleDebug` and `lintDebug` on every push to `main`, pull request, or manual `workflow_dispatch`, and uploads the debug APK and lint report as workflow artifacts.
- **Tag Release (`release.yml`)**: Pushing a tag like `v0.1.1` (or triggering manually) builds debug and unsigned release APKs and attaches them to a GitHub Release.

### Local Build

Open the `sightline` folder in Android Studio (Gradle 9.3.1 / AGP 9.1.0) or run with Gradle 9.3+:

```bash
gradle assembleDebug lintDebug
```

If you want a local `./gradlew` wrapper script committed to the repo, run `gradle wrapper --gradle-version 9.3.1` once on a machine with Gradle installed.

## License

Licensed under the [MIT License](LICENSE). No warranty of any kind—especially given the AI slop provenance above.
