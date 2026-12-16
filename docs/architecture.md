# Architecture

## System split

- Controller dashboard: A-REMOTE Floot web project (Google sign-in, device inventory, invitation and session controls).
- Camera endpoint: this Android project, Kotlin + CameraX + an Android foreground service.
- Identity and control plane: Floot Authentication + PostgreSQL; every endpoint checks the authenticated owner and device/session membership.
- Live media: WebRTC peer connection with STUN/TURN; TURN credentials must be short-lived and server-issued.

## Pairing flow

1. The owner creates a single-use, short-lived invitation in the controller.
2. The Android camera app opens the invitation and authenticates the owner account.
3. It displays the requesting account and requires a local approval tap.
4. The backend validates invitation expiry, one-time use, account ownership, and device enrollment.

Sharing a Google account alone is not permission to capture.

## Camera session flow

1. The controller creates a view request for a paired device.
2. The camera device displays a visible request.
3. The owner taps Accept and then Start Camera.
4. Android grants camera access through its runtime permission UI if not already granted.
5. The app starts a foreground service with a persistent notification and visible camera privacy indicator.
6. WebRTC establishes the encrypted media connection; signaling authorizes only the paired controller.
7. Either side may terminate; local stop and revoke are always available.

## Database model (planned)

- `devices`: id, owner_user_id, display_name, model, platform, paired_at, last_seen_at, revoked_at.
- `pairing_invitations`: id, owner_user_id, token_hash, expires_at, consumed_at.
- `camera_sessions`: id, owner_user_id, device_id, controller_user_id, state, created_at, accepted_at, started_at, ended_at.
- `device_events`: id, owner_user_id, device_id, event_type, created_at, safe metadata.

Authorization must be checked in every endpoint; client-supplied owner IDs or session states are never trusted.
