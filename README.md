# Sightline

A live host-phone viewfinder and camera controller for **Warby Parker Reid** audio-only Android XR glasses paired with a **Pixel 11 Pro**, built with Jetpack Compose, Material 3, Jetpack Projected (`androidx.xr.projected`), and CameraX.

> [!CAUTION]
> **Certified AI Slop Warning**
>
> Treat this repository as **unverified, vibe-coded AI slop**. It was generated end-to-end by an AI coding assistant against alpha Android XR APIs (`androidx.xr.projected:projected:1.0.0-alpha16`) without being compiled or field-tested on physical Warby Parker Reid + Pixel 11 Pro hardware.
>
> - Expect broken imports, alpha API churn, emulator quirks, and subtle hardware bugs.
> - Do **not** ship this to production, rely on it for anything important, or assume it represents Google/Warby Parker best practices.
> - If it compiles and actually streams your glasses' camera to your phone, consider that a pleasant surprise.

## What It Tries to Do

Because Warby Parker Reid glasses are audio-only (no display), Sightline runs its UI on the host Pixel 11 Pro and pulls the camera stream from the paired glasses over Jetpack Projected:

- **Projected Connection Monitoring** (`ProjectedSessionMonitor.kt`): Observes `ProjectedContext.isProjectedDeviceConnected(...)` with `distinctUntilChanged()` and `collectLatest`. Creates a projected context only while connected, immediately tears down CameraX on disconnect, and acquires a fresh projected context on reconnect.
- **Host-Phone Media & Prefs** (`ProjectedContext.createHostDeviceContext`): Keeps `MediaStore` writes (`Pictures/Sightline`, `Movies/Sightline`), `SharedPreferences`, and UI resources bound to the host phone context rather than `applicationContext`.
- **Per-Device CameraX Binding** (`GlassesCameraController.kt`): Uses `LifecycleCameraProvider.createInstance(projectedContext, config)` instead of the process-wide `ProcessCameraProvider` singleton so reconnects with a new virtual `deviceId` don't get stuck on a stale context.
- **Phone Viewfinder UI** (`ViewfinderScreen.kt`):
	- Full-screen Compose `PreviewView` with pinch-to-zoom and zoom pill when `zoomState` is supported.
	- Bottom control bar with connection status pill (`Connected` / `Waiting for glasses` / `Reconnecting`), tactile shutter button (haptic feedback + optional brief chime cue), runtime-discovered exposure compensation slider, and Photo / Video mode toggle (behind `FeatureFlags.ENABLE_VIDEO_CAPTURE`, with graceful fallback to Photo mode if `VideoCapture` is unsupported).
	- Runtime permission handling for `CAMERA` and `RECORD_AUDIO`, plus empty/reconnecting/error states.

## Requirements

- **Host Phone**: Android 16 (API 36 / `BAKLAVA`) or higher (e.g., Pixel 11 Pro) with Android XR projected runtime.
- **Glasses**: Paired Warby Parker Reid Android XR glasses (or Android XR AI Glasses emulator).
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
- **Tag Release (`release.yml`)**: Pushing a tag like `v0.1.0` (or triggering manually) builds debug and unsigned release APKs and attaches them to a GitHub Release.

### Local Build

Open the `sightline` folder in Android Studio (Gradle 9.3.1 / AGP 9.1.0) or run with Gradle 9.3+:

```bash
gradle assembleDebug lintDebug
```

If you want a local `./gradlew` wrapper script committed to the repo, run `gradle wrapper --gradle-version 9.3.1` once on a machine with Gradle installed.

## License

Licensed under the [MIT License](LICENSE). No warranty of any kind—especially given the AI slop provenance above.
