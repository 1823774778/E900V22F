#!/usr/bin/env python3
"""Verify the whole-file PKCS#7 signature used by Android 9 recovery OTAs.

The Android recovery verifier does not use the APK/JAR v1 signature.  It hashes
the ZIP up to the EOCD comment-length field and checks the PKCS#7 block stored
in the EOCD comment.  A normal jarsigner signature therefore looks valid to
Java but is rejected by recovery.  This check mirrors the footer parsing in
AOSP 9 bootable/recovery/verifier.cpp.
"""

import argparse
import os
from pathlib import Path
import shutil
import subprocess
import tempfile


FOOTER_SIZE = 6
EOCD_HEADER_SIZE = 22


def verify(ota: Path, cert: Path, openssl: str) -> None:
    size = ota.stat().st_size
    if size < FOOTER_SIZE + EOCD_HEADER_SIZE:
        raise ValueError("OTA ZIP is too small")

    with ota.open("rb") as stream:
        stream.seek(-FOOTER_SIZE, os.SEEK_END)
        footer = stream.read(FOOTER_SIZE)
        if footer[2:4] != b"\xff\xff":
            raise ValueError("missing whole-file signature footer (ff ff)")

        signature_start = int.from_bytes(footer[0:2], "little")
        comment_size = int.from_bytes(footer[4:6], "little")
        if signature_start <= FOOTER_SIZE or signature_start > comment_size:
            raise ValueError("invalid whole-file signature bounds")

        eocd_offset = size - (comment_size + EOCD_HEADER_SIZE)
        if eocd_offset < 0:
            raise ValueError("invalid EOCD comment length")
        stream.seek(eocd_offset)
        eocd = stream.read(EOCD_HEADER_SIZE)
        if eocd[:4] != b"PK\x05\x06" or int.from_bytes(eocd[20:], 'little') != comment_size:
            raise ValueError("EOCD magic does not match the signed footer")

        # This is signed_len from verifier.cpp: the ZIP excluding the comment
        # size field and everything after it (PKCS#7 block and footer).
        if b"PK\x05\x06" in stream.read(comment_size):
            raise ValueError('ambiguous EOCD in ZIP comment')
        signed_len = size - comment_size - 2
        stream.seek(size - signature_start)
        signature = stream.read(signature_start - FOOTER_SIZE)

    with tempfile.TemporaryDirectory(prefix="ota-signature-") as tmp:
        tmp_path = Path(tmp)
        payload = tmp_path / "signed-payload.bin"
        with ota.open("rb") as src, payload.open("wb") as dst:
            remaining = signed_len
            while remaining:
                chunk = src.read(min(remaining, 1024 * 1024))
                if not chunk:
                    raise ValueError("unexpected end of OTA ZIP")
                dst.write(chunk)
                remaining -= len(chunk)

        signature_path = tmp_path / "signature.der"
        signature_path.write_bytes(signature)
        signer_path = tmp_path / "signer.pem"
        command = [
            openssl, "cms", "-verify", "-binary", "-inform", "DER",
            "-in", str(signature_path), "-content", str(payload),
            "-noverify", "-signer", str(signer_path),
        ]
        result = subprocess.run(command, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE, text=True)
        if result.returncode != 0:
            raise ValueError(
                "OpenSSL rejected the whole-file signature: "
                + result.stderr.strip()
            )

        def cert_der(path: Path) -> bytes:
            return subprocess.check_output(
                [openssl, "x509", "-in", str(path), "-outform", "DER"]
            )

        if cert_der(cert) != cert_der(signer_path):
            raise ValueError(
                "OTA signer does not match the configured release certificate"
            )

    print(
        f"whole-file signature verified: {ota.name} "
        f"({size} bytes, signature {signature_start} bytes from end)"
    )


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("ota", type=Path)
    parser.add_argument("cert", type=Path)
    parser.add_argument("--openssl", default=None)
    args = parser.parse_args()
    openssl = args.openssl or shutil.which("openssl")
    if not openssl:
        parser.error("openssl was not found; pass --openssl /path/to/openssl")
    verify(args.ota, args.cert, openssl)


if __name__ == "__main__":
    main()
