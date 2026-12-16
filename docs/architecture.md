# Architecture

## Components

- `camera-android`: camera endpoint; CameraX capture; WebRTC peer connection; foreground service for active sessions.
- `controller`: device list, live-view screen, start-session request, stop-session request, revoke controls.
- Firebase Authentication: Google sign-in.
- Cloud Firestore: device records, pairing requests, session signaling metadata.
- STUN/TURN: ICE connectivity; TURN credentials must be short-lived and issued by a trusted service.

## Pairing flow

1. Controller creates a short-lived, random, single-use invitation.
2. Camera phone opens invitation and signs in with Google.
3. Camera phone shows controller identity and requested access, then requires a local approval tap.
4. Backend validates invitation expiry, one-time use, account ownership, and device registration.
5. Camera phone appears in the owner's device list.

Same Google account alone must not silently pair devices.

## Session flow

1. Controller requests a viewing session.
2. Camera device receives a visible request.
3. Camera device owner accepts and taps Start Camera.
4. Android foreground service starts with a persistent notification and camera privacy indicator.
5. WebRTC sends encrypted media; signaling authorizes only the paired controller.
6. Either side can terminate; camera device always has a local stop control.

## Android constraints

Android camera access is permission-gated and subject to platform background-execution restrictions. Do not attempt to hide camera use or bypass operating-system privacy indicators. When supported, a foreground service must declare the appropriate camera service type and permission for the target SDK, and start while the app is in an eligible state.

## Data model (initial)

- `users/{uid}`: profile metadata only.
- `users/{uid}/devices/{deviceId}`: label, platform, createdAt, lastSeenAt, pairedAt, revokedAt.
- `pairingInvites/{inviteId}`: ownerUid, expiresAt, consumedAt, approvedDeviceId.
- `sessions/{sessionId}`: ownerUid, deviceId, controllerUid, state, createdAt, startedAt, endedAt.

Rules must verify authenticated UID, ownership, device pairing and valid session membership. Client must never be allowed to self-assert trusted owner or session fields.
