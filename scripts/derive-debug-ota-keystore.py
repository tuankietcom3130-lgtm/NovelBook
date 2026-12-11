"""Produce the same dedicated OTA debug signer on each trusted CI runner."""

import base64
import hmac
import os
from datetime import datetime, timezone
from pathlib import Path
import sys

from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.hazmat.primitives.serialization import pkcs12
from cryptography.x509.oid import NameOID


# The NIST P-256 group order.
P256_ORDER = 0xFFFFFFFF00000000FFFFFFFFFFFFFFFFBCE6FAADA7179E84F3B9CAC2FC632551


def build_keystore(seed: bytes) -> bytes:
    # Derive a separate key. The repository signing secret is used only as HMAC input.
    digest = hmac.digest(seed, b"NovelBook GitHub debug OTA signing key v1", "sha256")
    scalar = int.from_bytes(digest, "big") % (P256_ORDER - 1) + 1
    private_key = ec.derive_private_key(scalar, ec.SECP256R1())
    name = x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, "NovelBook GitHub Debug OTA")])
    certificate = (
        x509.CertificateBuilder()
        .subject_name(name)
        .issuer_name(name)
        .public_key(private_key.public_key())
        .serial_number(1)
        .not_valid_before(datetime(2020, 1, 1, tzinfo=timezone.utc))
        .not_valid_after(datetime(2100, 1, 1, tzinfo=timezone.utc))
        .sign(private_key, hashes.SHA256(), ecdsa_deterministic=True)
    )
    return pkcs12.serialize_key_and_certificates(
        b"androiddebugkey",
        private_key,
        certificate,
        None,
        serialization.BestAvailableEncryption(b"android"),
    )


if __name__ == "__main__":
    seed = base64.b64decode(os.environ["DEBUG_OTA_SIGNING_SEED"])
    if not seed:
        raise ValueError("The signing seed is missing")
    output = Path(sys.argv[1])
    with open(output, "xb", opener=lambda path, flags: os.open(path, flags, 0o600)) as keystore:
        keystore.write(build_keystore(seed))
