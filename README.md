# A-REMOTE

Consent-first remote camera system for Android devices. This repository contains the native Android companion app; the A-REMOTE controller dashboard is hosted separately.

## Non-negotiable privacy rules

- Pairing requires a short-lived invitation and an explicit approval tap on the camera phone.
- The camera owner must grant Android runtime permission and tap Start for every camera session.
- Active camera use must remain visible through Android's camera privacy indicator and a persistent foreground-service notification.
- No stealth capture, permission bypass, silent background activation, or automatic start on login/link opening.
- The device owner can stop a session and revoke pairing locally at any time.

## Native app

Android project: `android/` (Kotlin, CameraX). See `docs/architecture.md` for the staged implementation plan.
