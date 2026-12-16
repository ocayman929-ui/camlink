# A-REMOTE

Consent-first remote camera system for Android devices. This repository contains the Kotlin Android companion app; the A-REMOTE controller dashboard is hosted separately.

## Privacy rules

- A camera phone must be paired through a short-lived invitation and explicit local approval.
- Every camera session requires a separate Accept and Start action on the camera phone.
- Android camera permission, privacy indicators, and a persistent foreground-service notification remain visible.
- No stealth capture, permission bypass, hidden persistence, or auto-start on login/link opening.
- The device owner can stop a session locally at any time.

## Android project

The Android Studio project is at the repository root. The application module is `app/`. Open the repository root in Android Studio. See `docs/android-setup.md` and `docs/architecture.md`.
