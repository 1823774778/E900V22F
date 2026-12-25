# Signing files

- `testkey.x509.pem` / `testkey.pk8`: public AOSP-format test key used for the OTA ZIP.
- `otacerts.zip`: the trust store written into the custom system image. It contains both the original
  Skyworth OTA certificate and this project's testkey certificate.
- `signapk.jar`: legacy AOSP `SignApk` compiled for Java 6. It uses `sun.misc.BASE64Encoder`, which was
  removed in Java 9, so the workflow switches to JDK 8 for the signing step. Don't remove that step.
- `SignApk.java`: newer upstream reference source; the workflow runs the checked-in `signapk.jar`.

This is a public test key, not a secret or a production security root.

The stock package's whole-file OTA signature and its recovery `/res/keys` entry both use this same
AOSP testkey (modulus and certificate fingerprint checked against the 20240426 release). No recovery
patch is required for OTA signature checks. `otacerts.zip` is the system trust store and is separate
from the recovery key list.
