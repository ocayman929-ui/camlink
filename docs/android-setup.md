# Android companion setup

## Current implementation

- Kotlin Android companion app in the root `app/` module.
- One-time device handoff code exchange with a short expiry.
- Device credential storage encrypted with Android Keystore.
- Camera requests can be accepted or declined on the camera phone.
- CameraX frames are published over a WebRTC peer connection.
- A camera foreground service starts only after the user taps Start and keeps a persistent notification with a Stop action.
- WebRTC signaling is authenticated with a device-specific bearer credential.

The native build has not yet been validated on two physical phones. Direct STUN connectivity is configured; some carrier and corporate networks will need a TURN relay before connections are reliable across all networks.

## Build

The repository's GitHub Actions workflow builds a debug APK on each push and pull request. Download the artifact named `aremote-camera-debug` from a successful Android CI run.

To build locally, open the repository root in Android Studio and sync the `app` module. The project targets Java 17 and Android API 36, with a minimum API of 26.

## Pairing

1. Sign in to the A-REMOTE controller dashboard and create an invitation.
2. Open the invitation on the camera phone and sign in with the same Google account.
3. Review the account identity shown on the phone and press Approve pairing.
4. Enter the one-time setup code in the Android app and press Finish secure pairing.
5. The Android app exchanges the code once for a device-specific secret and stores it encrypted with Android Keystore.

The device secret must never be copied into a message, screenshot, issue, or source file. Only the short-lived setup code is transferred during pairing.

## Camera permission and session flow

The camera stays off after pairing. When a viewing request arrives, accept or decline it on the camera phone. Accepting does not start capture. Press Start Camera, grant Android camera permission, and allow notification permission so the persistent foreground-service notice can be displayed. Stop is available in the app service notification.
