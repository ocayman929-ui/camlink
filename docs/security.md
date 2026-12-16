# Security checklist

- [ ] Deny-by-default authorization on every backend endpoint.
- [ ] Google sign-in establishes identity but does not automatically pair a camera.
- [ ] Pairing tokens are random, stored hashed, short-lived and single-use.
- [ ] Pairing needs a local confirmation on the camera phone.
- [ ] Android camera permission is requested through Android's runtime permission UI.
- [ ] Every camera session needs an explicit local Start action.
- [ ] Active use has a visible Android foreground-service notification and OS privacy indicator.
- [ ] Never capture in hidden mode or bypass platform safeguards.
- [ ] Revoke/unpair terminates sessions and invalidates device credentials.
- [ ] WebRTC signaling verifies the device, owner and session on each negotiation.
- [ ] TURN credentials are short-lived; no static credentials in source control.
- [ ] Never commit service-account JSON, keystores, signing keys, or API secrets.
