"""Persistent self-signed identity for certificate-pinned phone pairing."""

from dataclasses import dataclass
from datetime import datetime, timedelta, timezone
import ipaddress
from pathlib import Path
import ssl
import threading

from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import rsa
from cryptography.x509.oid import ExtendedKeyUsageOID, NameOID

from .privacy import private_dir, private_file

_lock = threading.Lock()


@dataclass(frozen=True)
class TLSIdentity:
    certificate: Path
    key: Path
    sha256: str

    def context(self) -> ssl.SSLContext:
        context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        context.minimum_version = ssl.TLSVersion.TLSv1_2
        context.load_cert_chain(self.certificate, self.key)
        return context


def ensure_identity(root: Path) -> TLSIdentity:
    with _lock:
        directory = root / "tls"
        private_dir(directory)
        certificate, key_path = directory / "certificate.pem", directory / "key.pem"
        if certificate.is_symlink() or key_path.is_symlink():
            raise ValueError("TLS identity files must not be symbolic links.")
        now = datetime.now(timezone.utc)
        cert = None
        if certificate.exists() and key_path.exists():
            # Corrupt identity files fail visibly instead of silently changing a pin.
            cert = x509.load_pem_x509_certificate(certificate.read_bytes())
            key = serialization.load_pem_private_key(key_path.read_bytes(), password=None)
            if cert.public_key().public_bytes(serialization.Encoding.DER, serialization.PublicFormat.SubjectPublicKeyInfo) != key.public_key().public_bytes(serialization.Encoding.DER, serialization.PublicFormat.SubjectPublicKeyInfo):
                raise RuntimeError("The TLS certificate does not match its private key.")
            if cert.not_valid_after_utc <= now:
                raise RuntimeError("The pairing certificate has expired. Move the old tls folder aside and re-pair your phone.")
        elif certificate.exists() or key_path.exists():
            raise RuntimeError("The TLS identity is incomplete. Restore the matching certificate/key or move the tls folder aside and re-pair.")
        if cert is None:
            key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
            name = x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, "CallScribe")])
            cert = (x509.CertificateBuilder().subject_name(name).issuer_name(name).public_key(key.public_key())
                    .serial_number(x509.random_serial_number()).not_valid_before(now - timedelta(minutes=5))
                    .not_valid_after(now + timedelta(days=3650))
                    .add_extension(x509.SubjectAlternativeName([x509.DNSName("localhost"), x509.IPAddress(ipaddress.ip_address("127.0.0.1"))]), critical=False)
                    .add_extension(x509.BasicConstraints(ca=False, path_length=None), critical=True)
                    .add_extension(x509.ExtendedKeyUsage([ExtendedKeyUsageOID.SERVER_AUTH]), critical=False)
                    .sign(key, hashes.SHA256()))
            with private_file(key_path) as output:
                output.write(key.private_bytes(serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8, serialization.NoEncryption()))
            with private_file(certificate) as output:
                output.write(cert.public_bytes(serialization.Encoding.PEM))
        certificate.chmod(0o600)
        key_path.chmod(0o600)
        fingerprint = ":".join(f"{byte:02X}" for byte in cert.fingerprint(hashes.SHA256()))
        return TLSIdentity(certificate, key_path, fingerprint)
