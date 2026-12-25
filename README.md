# QuietLock

Native Kotlin and Jetpack Compose app locker for Android 8.0 and newer. Uses the supplied Material Theme Builder palette from D:/material-theme in both light and dark modes. Branding is QuietLock.

## Build and install

Open this folder in Android Studio with JDK 17. Install Android SDK 35 if requested. Android Studio can generate local.properties for your SDK location.

Windows command line builds use `./gradlew.bat assembleDebug testDebugUnitTest`. The installable debug APK is at `app/build/outputs/apk/debug/app-debug.apk`. Transfer it to your phone and open it, granting installation permission to your file manager if requested. Alternatively use `adb install -r app/build/outputs/apk/debug/app-debug.apk` on your own connected test device.

Create a PIN, read the monitoring disclosure, enable QuietLock in Accessibility settings, and select apps. Some Android versions restrict accessibility for sideloaded apps. Review the system's app-information settings if Android displays this restriction. Never disable device security to make the app work.

## Functionality

PIN setup and confirmation, per-app selection with real icons, search, alphabetical or locked-first sorting, lock all search results, immediate/30-second/one-minute relocking, screen-off reset and wake recheck, optional biometric authentication (off by default), current-PIN verification before changing PIN, appearance settings, permission guidance and connection status.

PIN verification uses salted PBKDF2-HMAC-SHA256 with 210,000 iterations, with the verifier encrypted using an Android Keystore AES-GCM key. Verification runs on a worker thread. Five failed attempts trigger a persisted cooldown that grows up to ten minutes. Device wall-clock changes can affect this local cooldown. PIN entry automatically submits at the configured PIN length, with no artificial waiting period. Existing installations record that length after the first successful manual unlock. Cryptographic verification still takes measurable time and runs off the interface thread. Biometrics use Android's strong-biometric prompt and remain available during PIN cooldown. Any strong biometric enrolled on the phone can unlock the app.

Recovery uses an enrolled biometric to regain access. PIN changes still require the current PIN. If the PIN is lost, clear QuietLock storage in Android app settings and set up again. This deliberately removes all app selections and protection. There is no hidden recovery bypass or remote recovery service.

Monitoring uses window-state accessibility events, with no screen-content retrieval, continuous polling, ads or analytics. Small app icons load on a background thread. Lazy lists limit screen rendering work. Optional HTTPS update checks run only after unlocking QuietLock in the background at most once every 24 hours (configurable in Settings via "Check for updates automatically" and "Check for updates"). Configure the hosted `version.json` URL via `-PquietlockUpdateUrl=https://your-domain/version.json` when building releases. When offline or when a user chooses Later, QuietLock continues functioning indefinitely with its installed version. No performance numbers are claimed without measurements on hardware.

## Boundaries

This is a supplemental privacy gate, not OS-enforced app isolation. Apps may appear briefly before authentication opens. Notifications, recent-app previews, widgets, split screen and picture-in-picture are not protected. Force stop, safe mode, clearing storage, uninstalling or revoking Accessibility disables protection. A connected service does not guarantee every launch is intercepted. Manufacturer restrictions may prevent unlock-screen launch. Reboot grants are intentionally lost; Android manages reconnecting the enabled Accessibility service after device unlock.

Settings, launchers, this app and the default dialer are excluded from selection. The app does not interfere with system uninstall or permission settings. Google Play distribution requires review of current Accessibility declaration and disclosure requirements. This project has not received store approval.

## Verification

Run `./gradlew.bat testDebugUnitTest` for the relock policy tests. Run `./gradlew.bat connectedDebugAndroidTest` on a dedicated emulator or test device for PIN persistence, throttling, automatic submission, optional fingerprint controls, screen-off/wake and Home/Back navigation tests. These tests clear QuietLock settings on that test device.

Before release, test rapid app switching, Home and Back navigation, notification launches, fingerprint cancellation, rotation, process death, reboot, permission revocation, battery restrictions and accessibility interruption on each supported device. Measure scrolling and authentication latency on an actual low-end phone. Check split-screen and recent-app exposure and keep the limitations visible. Release distribution requires your own signing key. Never distribute the debug signing key as a production credential.

## Platform references

- https://developer.android.com/guide/components/activities/background-starts
- https://developer.android.com/guide/topics/ui/accessibility/service
- https://support.google.com/googleplay/android-developer/answer/10964491

## Optimized test build

Run `./gradlew.bat assemblePerformance` for the optimized, non-debuggable test build. It is signed with the development key so it can update the existing test installation without clearing its settings. This is not a production signing configuration. The packaged copy is `deliverables/QuietLock-performance.apk`.

App sessions remain unlocked through internal activity changes, dialog windows and keyboard events. Accessibility feedback interruptions no longer erase authentication. Real app switches and screen-off still relock according to settings. Lock activity entry and successful dismissal animations are disabled. Android can still briefly display target content before delivering its window event.

Destructive instrumentation setup is guarded to run only on an emulator. Set `ANDROID_SERIAL=emulator-5554` when running connected tests. Never run these tests against a personal phone.
