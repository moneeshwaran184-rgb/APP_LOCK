# Verification results

Updated 24 December 2026.

The debug APK builds successfully. Eight relock policy unit tests passed. Android instrumentation covers PIN confirmation and automatic submission, PIN verification and stored cooldown, saved selections, optional fingerprint controls, and the full app-lock navigation flow on the Android 17 levi_test emulator.

The navigation test checks the actual resumed activity. It opens Chrome, verifies authentication is on top, turns the display off and back on, leaves using the system Home button, reopens Chrome, leaves using Back, reopens again, enters the correct PIN without an extra tap, verifies Chrome resumes, and checks screen-off/wake relocking after successful authentication.

Fixed issues include stale authentication completion after leaving or screen-off, a startup transition where a browser first-run activity could cover the authentication screen, and automatic PIN submission. Fingerprint is disabled by default and enabled through Settings. Existing installations retain their previously saved fingerprint preference. Existing PINs learn their length after the first successful manual unlock.

PIN verification measured about 470 ms in one emulator run. This is verification time, not a physical-phone benchmark or complete unlock-transition measurement. No artificial authentication delay was added. Secure verification remains off the interface thread.

Android lint reports zero errors and nine warnings. Six concern newer available dependencies, one concerns the target Android API version, one concerns an attribute ignored on older Android versions, and one concerns intentional synchronous persistence of security data on a worker thread. Removed 140 unused XML colour entries while preserving the full active Compose light/dark theme palettes.

The APK remains a development build. Physical fingerprint hardware, low-end-phone frame timing, manufacturer-specific power management, full reboot recovery and multi-window behavior have not been comprehensively verified. Android force-stop, safe mode, permission revocation, uninstall and storage clearing disable third-party protection. No zero-bug, instantaneous or zero-lag guarantee is made.

The monitoring test temporarily changes the dedicated emulator's Accessibility settings and restores prior values. Tests clear QuietLock settings. Run only on a dedicated test device.

## Latest session and transition fixes

Nine unit tests and six emulator instrumentation tests passed after the session fixes. Tests exercise repeated same-package events, a keyboard window, a system dialog event and accessibility onInterrupt while preserving an authenticated session. Home, Back, correct PIN entry, screen-off/wake and relocking still pass. Both debug and optimized builds compile. The optimized APK installs and launches on the Android 17 emulator.

The phone was disconnected during this revision. Instagram Reels and Stories were not tested directly. The changes address transient-window classification and feedback interruptions that could invalidate a same-app session. Real-device timing for this revision is unmeasured. No-animation entry/dismissal and optimized packaging remove avoidable transition overhead without reducing PIN verification strength.

Deliverable QuietLock-performance.apk is the optimized development-signed build for updating the existing installation. QuietLock-debug.apk remains available for diagnostics.

## Latest keypad and verification update

Ten emulator instrumentation tests passed using the native verification implementation. It matched the legacy PBKDF2-HMAC-SHA256 output for 4-, 5- and 6-digit PINs with the same 210000 iterations. Native derivation measured 18 ms and full PIN verification 29 ms in the emulator. This is not a physical-phone or full transition timing guarantee. Custom keypad is immediately visible. Lock activity uses a dark starting background. Optimized APK packaging passed. Final lint was not completed after the interrupted run; packaging skipped lint. No phone was used for this update.
