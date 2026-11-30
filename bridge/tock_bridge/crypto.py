"""
crypto.py – AES-256-GCM encryption helpers for Tock Bridge.

Every HTTP body (request & response) is encrypted. The 12-byte nonce is
prepended to the ciphertext, so the wire format is:

    [12-byte nonce][n-byte ciphertext+16-byte GCM tag]

The session key is a 32-byte secret derived during the pairing handshake.
"""

import os
import hmac
import hashlib
import base64
from cryptography.hazmat.primitives.ciphers.aead import AESGCM


def generate_key() -> bytes:
    """Generate a fresh random 256-bit AES key."""
    return os.urandom(32)


def encrypt(key: bytes, plaintext: bytes) -> bytes:
    """Return nonce + ciphertext (GCM tag is appended by AESGCM)."""
    nonce = os.urandom(12)
    ciphertext = AESGCM(key).encrypt(nonce, plaintext, None)
    return nonce + ciphertext


def decrypt(key: bytes, data: bytes) -> bytes:
    """Split nonce and ciphertext, then decrypt."""
    if len(data) < 29:  # 12 nonce + 1 data + 16 tag minimum
        raise ValueError("Payload too short")
    nonce, ct = data[:12], data[12:]
    return AESGCM(key).decrypt(nonce, ct, None)


def encrypt_b64(key: bytes, plaintext: str) -> str:
    """Convenience: encrypt a string and return base64."""
    return base64.b64encode(encrypt(key, plaintext.encode())).decode()


def decrypt_b64(key: bytes, b64: str) -> str:
    """Convenience: base64-decode then decrypt, return string."""
    return decrypt(key, base64.b64decode(b64)).decode()


def hmac_sign(key: bytes, body: bytes) -> str:
    """HMAC-SHA256 of the raw encrypted body, returned as hex."""
    return hmac.new(key, body, hashlib.sha256).hexdigest()


def hmac_verify(key: bytes, body: bytes, sig: str) -> bool:
    """Constant-time HMAC verification."""
    expected = hmac_sign(key, body)
    return hmac.compare_digest(expected, sig)
