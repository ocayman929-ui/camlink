# Android companion build

## What this milestone does

- Builds a Kotlin Android application with a CameraX local preview.
- Requests Android camera permission before any camera use.
- Starts camera access only from the visible Start button.
- Uses a camera foreground service and a persistent notification with a Stop action.
- Stores copied device-pairing JSON encrypted with a key held by Android Keystore.

Remote WebRTC streaming and session signaling are not included in this first native milestone yet. The app must not be described as a working remote viewer until that integration is completed and tested between two physical phones.

## Build

The repository's GitHub Actions workflow builds a debug APK on each push and pull request. Download the artifact named `aremote-camera-debug` from the successful workflow run.

To build locally, open the `android/` directory in Android Studio, allow Gradle sync, then run the `app` configuration on an Android device.

## Pairing credentials

1. Sign in to the A-REMOTE controller and create a one-time invitation.
2. Open the invite on the camera phone, sign in with the same account, and approve pairing.
3. Copy the credentials from the one-time result screen.
4. Open A-REMOTE Camera and paste the JSON into the pairing field.
5. Save the credentials; the app encrypts the JSON with Android Keystore.

Never paste the device secret into a message, issue, screenshot, or source file.

## Permission behavior

Camera permission is requested when the user taps Start. On Android 13 and later, notification permission is requested as well so the foreground-service notice can appear in the notification drawer. Camera capture stays off when permission is declined.
