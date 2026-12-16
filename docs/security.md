# Security checklist

- [ ] Google sign-in enabled in Firebase Authentication.
- [ ] Firestore rules deny by default and scope every read/write to authenticated owner UID.
- [ ] Pairing invitations are random, single-use, short-lived, and validated server-side.
- [ ] Explicit local approval required on each camera phone.
- [ ] Camera permission requested through Android runtime permission UI.
- [ ] Active capture runs only with a visible foreground-service notification.
- [ ] Android camera/microphone privacy indicators are not suppressed.
- [ ] No background auto-start of camera on account sign-in, app launch, or link open.
- [ ] Session authorization is checked on signaling and media setup.
- [ ] TURN credentials are short-lived; no static credentials in app source.
- [ ] Revoke/unpair terminates active sessions and invalidates tokens.
- [ ] No secrets, Firebase service-account JSON, keystores, or signing keys committed.
