"""Personal dorm relay enrollment. No school identifiers, credentials or URLs."""
import base64
import datetime as dt
import hashlib
import json
import os
from pathlib import Path
import re
import secrets
import socketserver
import sqlite3
import sys
import time
from http.server import BaseHTTPRequestHandler

from cryptography import x509
from cryptography.exceptions import InvalidSignature, UnsupportedAlgorithm
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec


def digest(value):
    return hashlib.sha256(value).hexdigest()


def connect():
    db = sqlite3.connect("devices.db", timeout=3, isolation_level=None)
    db.executescript("""
        CREATE TABLE IF NOT EXISTS devices(fp TEXT PRIMARY KEY, created INTEGER NOT NULL);
        CREATE TABLE IF NOT EXISTS invites(hash TEXT PRIMARY KEY, expires INTEGER NOT NULL);
        CREATE TABLE IF NOT EXISTS requests(fp TEXT PRIMARY KEY, expires INTEGER NOT NULL);
    """)
    return db


def admin(args):
    with connect() as db:
        if args == ["invite"]:
            code = secrets.token_hex(10)
            db.execute("DELETE FROM invites WHERE expires<=?", (time.time(),))
            db.execute("INSERT INTO invites VALUES (?,?)", (digest(code.encode()), int(time.time())+900))
            print(code)
        elif args == ["pending"]:
            now = int(time.time())
            db.execute("DELETE FROM requests WHERE expires<=?", (now,))
            for fp, expires in db.execute("SELECT fp,expires FROM requests ORDER BY expires DESC"):
                print(fp, expires-now)
        elif args == ["list"]:
            for row in db.execute("SELECT fp,created FROM devices"):
                print(*row)
        elif len(args) == 2 and re.fullmatch("[0-9a-f]{64}", args[1]):
            db.execute("BEGIN IMMEDIATE")
            if args[0] == "accept":
                if not db.execute("DELETE FROM requests WHERE fp=? AND expires>?", (args[1], time.time())).rowcount:
                    raise SystemExit("Request not found or expired")
                db.execute("INSERT OR IGNORE INTO devices VALUES (?,?)", (args[1], int(time.time())))
            elif args[0] == "approve":
                db.execute("DELETE FROM requests WHERE fp=?", (args[1],))
                db.execute("INSERT OR IGNORE INTO devices VALUES (?,?)", (args[1], int(time.time())))
            elif args[0] == "revoke":
                db.execute("DELETE FROM requests WHERE fp=?", (args[1],))
                db.execute("DELETE FROM devices WHERE fp=?", (args[1],))
            else:
                raise SystemExit("expected approve/revoke")
        else:
            raise SystemExit("invite | pending | list | accept FINGERPRINT | approve FINGERPRINT | revoke FINGERPRINT")


def certificate(pub):
    now = dt.datetime.now(dt.timezone.utc)
    return (x509.CertificateBuilder()
        .subject_name(x509.Name([x509.NameAttribute(x509.NameOID.COMMON_NAME, "Dorm device")]))
        .issuer_name(ca.subject).public_key(pub).serial_number(x509.random_serial_number())
        .not_valid_before(now-dt.timedelta(minutes=2)).not_valid_after(now+dt.timedelta(hours=24))
        .add_extension(x509.BasicConstraints(False, None), critical=True)
        .add_extension(x509.KeyUsage(True,False,False,False,False,False,False,False,False), critical=True)
        .add_extension(x509.ExtendedKeyUsage([x509.ExtendedKeyUsageOID.CLIENT_AUTH]), critical=False)
        .add_extension(x509.AuthorityKeyIdentifier.from_issuer_public_key(ca.public_key()), critical=False)
        .sign(key, hashes.SHA256()).public_bytes(serialization.Encoding.DER))


def request(path, data):
    if not isinstance(data, dict):
        return 400, {}
    now = time.monotonic()
    if path == "/v1/challenge" and not data:
        while pending and next(iter(pending.values())) <= now:
            pending.pop(next(iter(pending)))
        if len(pending) >= 2048:
            return 429, {}
        token = secrets.token_hex(32)
        pending[token] = now + 120
        return 200, {"challenge":token}
    if path != "/v1/enroll":
        return 404, {}
    challenge = data["challenge"]
    if pending.pop(challenge, 0) <= now:
        return 403, {}
    spki = base64.b64decode(data["publicKey"], validate=True)
    pub = serialization.load_der_public_key(spki)
    if not isinstance(pub, ec.EllipticCurvePublicKey) or not isinstance(pub.curve, ec.SECP256R1):
        return 400, {}
    if pub.public_bytes(serialization.Encoding.DER, serialization.PublicFormat.SubjectPublicKeyInfo) != spki:
        return 400, {}
    pub.verify(base64.b64decode(data["signature"], validate=True),
               ("usst-dorm-v1:"+challenge).encode(), ec.ECDSA(hashes.SHA256()))
    fp = digest(spki)
    with db:
        db.execute("BEGIN IMMEDIATE")
        if not db.execute("SELECT 1 FROM devices WHERE fp=?", (fp,)).fetchone():
            code = data.get("code", "")
            if code == "":
                stamp = int(time.time())
                db.execute("DELETE FROM requests WHERE expires<=?", (stamp,))
                if not db.execute("SELECT 1 FROM requests WHERE fp=?", (fp,)).fetchone():
                    if db.execute("SELECT count(*) FROM requests").fetchone()[0] >= 128:
                        return 429, {}
                    db.execute("INSERT INTO requests VALUES (?,?)", (fp, stamp+900))
                return 202, {"pending": True}
            if not isinstance(code, str) or not re.fullmatch("[0-9a-f]{20}", code):
                return 403, {}
            if not db.execute("DELETE FROM invites WHERE hash=? AND expires>?",
                              (digest(code.encode()), time.time())).rowcount:
                return 403, {}
            db.execute("INSERT INTO devices VALUES (?,?)", (fp, int(time.time())))
            db.execute("DELETE FROM requests WHERE fp=?", (fp,))
        der = certificate(pub)
    return 200, {"certificate":base64.b64encode(der).decode()}


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_POST(self):
        try:
            size = int(self.headers.get("Content-Length", "0"))
            if not 0 < size <= 4096 or self.headers.get_content_type() != "application/json":
                status, result = 400, {}
            else:
                status, result = request(self.path, json.loads(self.rfile.read(size)))
        except (ValueError, TypeError, KeyError, InvalidSignature, UnsupportedAlgorithm, RecursionError):
            status, result = 400, {}
        except Exception:
            status, result = 503, {}
        body = json.dumps(result, separators=(",",":")).encode()
        self.send_response(status)
        self.send_header("Content-Type","application/json")
        self.send_header("Cache-Control","no-store")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)


if __name__ == "__main__":
    os.umask(0o077)
    if sys.argv[1:] != ["serve"]:
        admin(sys.argv[1:])
    else:
        db = connect()
        pending = {}
        creds = Path(os.environ["CREDENTIALS_DIRECTORY"])
        ca = x509.load_pem_x509_certificate((creds/"ca.pem").read_bytes())
        key = serialization.load_pem_private_key((creds/"ca.key").read_bytes(), password=None)
        assert ca.public_key().public_numbers() == key.public_key().public_numbers()
        sock = Path("/run/usst-dorm-issuer/issuer.sock")
        sock.unlink(missing_ok=True)
        with socketserver.UnixStreamServer(str(sock), Handler) as server:
            server.serve_forever()
