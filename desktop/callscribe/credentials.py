"""Cloud credentials live exclusively in a native OS credential store.

Never accept keyrings with file/plaintext fallbacks. Use explicit native backends
so a user-installed keyrings.alt backend cannot silently put a key on disk.
"""

from __future__ import annotations

import hashlib
import platform
from urllib.parse import urlsplit

SERVICE = "com.callscribe.desktop.openai-compatible"


def validate_base_url(value: str) -> str:
    try:
        url = urlsplit(value.strip())
        if (not url.hostname or url.username or url.password or url.query or url.fragment
                or any(ord(char) < 33 for char in value.strip())
                or (url.scheme != "https" and not (url.scheme == "http" and url.hostname in {"127.0.0.1", "localhost", "::1"}))):
            raise ValueError()
        _ = url.port
    except (ValueError, AttributeError):
        raise ValueError("Enter an HTTPS API base URL without credentials, query or fragment.") from None
    return value.strip().rstrip("/")


def _account(base_url: str) -> str:
    # Scope keys to each server; changing the URL never sends the old server's key.
    return hashlib.sha256(validate_base_url(base_url).encode()).hexdigest()


def _backend():
    try:
        if platform.system() == "Darwin":
            from keyring.backends.macOS import Keyring
        elif platform.system() == "Windows":
            from keyring.backends.Windows import WinVaultKeyring as Keyring
        else:
            raise RuntimeError()
        return Keyring()
    except Exception:
        raise RuntimeError("OS credential store unavailable. Use macOS Keychain or Windows Credential Manager.") from None


def get_key(base_url: str) -> str | None:
    account = _account(base_url)
    try:
        return _backend().get_password(SERVICE, account)
    except Exception:
        raise RuntimeError("Could not read the cloud API key from the OS credential store.") from None


def has_key(base_url: str) -> bool:
    if not base_url:
        return False
    try:
        return bool(get_key(base_url))
    except (RuntimeError, ValueError):
        return False


def save_key(base_url: str, key: str) -> None:
    account = _account(base_url)
    key = validate_key(key)
    try:
        _backend().set_password(SERVICE, account, key)
    except Exception:
        raise RuntimeError("Could not save the API key in the OS credential store. No file fallback was used.") from None


def validate_key(key: str) -> str:
    if not isinstance(key, str) or not key.strip() or len(key) > 4096 or any(ord(char) < 33 or ord(char) > 126 for char in key):
        raise ValueError("Enter a valid API key.")
    return key


def remove_key(base_url: str) -> None:
    account = _account(base_url)
    try:
        backend = _backend()
        if backend.get_password(SERVICE, account):
            backend.delete_password(SERVICE, account)
    except Exception:
        raise RuntimeError("Could not remove the API key from the OS credential store.") from None
