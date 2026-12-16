# A-REMOTE

Android camera streaming and device management project.

## Scope

A-REMOTE is a consent-based remote camera application. Each camera device must be explicitly paired by its owner, grant camera permission, and show a persistent foreground-service notification during active streaming. Streaming never starts merely because an account is signed in or a link is opened.

## Planned architecture

- Android app: Kotlin, CameraX, foreground service, explicit user start/stop.
- Identity and pairing: Firebase Authentication (Google), Firestore security rules, short-lived single-use pairing codes.
- Live media: WebRTC with authenticated signaling and TURN support.
- Controller: Android app or authenticated web dashboard.

## Security invariants

1. Google account identity is not sufficient by itself to grant camera access.
2. Pairing requires explicit approval on the camera device.
3. Camera sessions require an explicit local start action and are visibly indicated.
4. Stop, revoke, and unpair actions are always available on the camera device.
5. No hidden camera operation, stealth persistence, or permission bypass.
6. Firestore access is owner-scoped; secrets and service credentials are never committed.

## Status

Initial project specification. Android implementation and cloud configuration are not yet present.
