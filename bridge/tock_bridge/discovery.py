"""
discovery.py – UDP broadcast-based device discovery.

The Android client broadcasts to 255.255.255.255:7440.
This server listens and replies with the bridge's IP, HTTP port, and
a SHA-256 fingerprint of the pairing key (so Android can verify identity).

Datagram format (plain-text, newline-separated):
  Request:  "TOCK_DISCOVER\n"
  Response: "TOCK_BRIDGE\n{ip}\n{port}\n{fingerprint}\n{hostname}\n"
"""

import hashlib
import socket
import threading

DISCOVER_PORT = 7440
HTTP_PORT = 7439


def _fingerprint(pairing_key: bytes) -> str:
    return hashlib.sha256(pairing_key).hexdigest()[:16]


def _get_local_ip() -> str:
    """Best-effort: get this machine's LAN IP."""
    try:
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        s.connect(("8.8.8.8", 80))
        return s.getsockname()[0]
    except Exception:
        return "127.0.0.1"
    finally:
        s.close()


def start_discovery_listener(pairing_key: bytes, stop_event: threading.Event):
    """Run in a background thread. Listens for discovery broadcasts and replies."""
    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    sock.settimeout(1.0)
    try:
        sock.bind(("", DISCOVER_PORT))
        fp = _fingerprint(pairing_key)
        local_ip = _get_local_ip()
        hostname = socket.gethostname()

        while not stop_event.is_set():
            try:
                data, addr = sock.recvfrom(256)
                msg = data.decode("utf-8", errors="ignore").strip()
                if msg == "TOCK_DISCOVER":
                    reply = f"TOCK_BRIDGE\n{local_ip}\n{HTTP_PORT}\n{fp}\n{hostname}\n"
                    sock.sendto(reply.encode(), addr)
            except socket.timeout:
                continue
            except Exception:
                continue
    finally:
        sock.close()
