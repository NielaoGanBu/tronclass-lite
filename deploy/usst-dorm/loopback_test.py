"""No network beyond loopback. Use a local NGINX/OpenResty stream build and synthetic ephemeral identities."""
import argparse
import datetime
import importlib.util
from http.server import HTTPServer
import os
from pathlib import Path
import socket
import ssl
import subprocess
import sys
import tempfile
import threading
import time
from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.x509.oid import ExtendedKeyUsageOID, NameOID


def issue(path, label, dns, issuer=None, device=False):
    key = ec.generate_private_key(ec.SECP256R1())
    subject = x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, dns)])
    now = datetime.datetime.now(datetime.timezone.utc)
    builder = (x509.CertificateBuilder().subject_name(subject).issuer_name(issuer[1].subject if issuer else subject)
               .public_key(key.public_key()).serial_number(x509.random_serial_number())
               .not_valid_before(now - datetime.timedelta(minutes=1)).not_valid_after(now + datetime.timedelta(hours=1))
               .add_extension(x509.BasicConstraints(ca=issuer is None, path_length=0 if issuer is None else None), True)
               .add_extension(x509.SubjectKeyIdentifier.from_public_key(key.public_key()), False)
               .add_extension(x509.AuthorityKeyIdentifier.from_issuer_public_key(
                   issuer[0].public_key() if issuer else key.public_key()), False)
               .add_extension(x509.KeyUsage(digital_signature=True, content_commitment=False, key_encipherment=False,
                                            data_encipherment=False, key_agreement=False, key_cert_sign=issuer is None,
                                            crl_sign=issuer is None, encipher_only=False, decipher_only=False), True))
    if issuer:
        usage = ExtendedKeyUsageOID.CLIENT_AUTH if device else ExtendedKeyUsageOID.SERVER_AUTH
        builder = (builder.add_extension(x509.SubjectAlternativeName([x509.DNSName(dns)]), False)
                   .add_extension(x509.ExtendedKeyUsage([usage]), False))
    certificate = builder.sign(issuer[0] if issuer else key, hashes.SHA256())
    (path / (label + ".pem")).write_bytes(certificate.public_bytes(serialization.Encoding.PEM))
    if issuer:
        (path / (label + "-key.pem")).write_bytes(key.private_bytes(
            serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8, serialization.NoEncryption()))
    return key, certificate


def port():
    with socket.socket() as s:
        s.bind(("127.0.0.1", 0))
        return s.getsockname()[1]


def read_inside_tunnel(outer, inner, incoming, outgoing):
    def step(operation):
        while True:
            try:
                value = operation()
            except ssl.SSLWantReadError:
                if outgoing.pending:
                    outer.sendall(outgoing.read())
                block = outer.recv(32768)
                if not block:
                    raise ConnectionError("relay closed")
                incoming.write(block)
            else:
                if outgoing.pending:
                    outer.sendall(outgoing.read())
                return value

    step(inner.do_handshake)
    request = (b"GET /api/Voucher/GetDormElectricityFees HTTP/1.1\r\n"
               b"Host: ssgl.usst.edu.cn\r\nConnection: close\r\n\r\n")
    step(lambda: inner.write(request))
    data = bytearray()
    while b'{"Success":true,"Status":999,"Data":null}' not in data:
        block = step(lambda: inner.read(16384))
        if not block or len(data) > 65536:
            raise AssertionError("missing synthetic reply")
        data += block
    if not data.startswith(b"HTTP/1.1 200 "):
        raise AssertionError("unexpected status")


def probe_android_client(root, device_ca, relay_port, classpath):
    # Load only the repository service module. Never execute its system-service entry point.
    implementation = Path(__file__).resolve().parents[1] / "dorm-issuer" / "issuer.py"
    spec = importlib.util.spec_from_file_location("synthetic_enrollment", implementation)
    issuer = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(issuer)
    issuer.key, issuer.ca = device_ca
    issuer.pending = {}
    safe_dir = Path.cwd()
    try:
        os.chdir(root)
        # Run the local test administrator in an isolated process so SQLite closes before Windows cleanup.
        invitation = subprocess.check_output([sys.executable, "-B", str(implementation), "invite"],
                                             cwd=root, text=True, timeout=10)
        def approve_fixture():
            # The test administrator only accepts the expected synthetic key in this isolated database.
            for _ in range(100):
                target = root / "synthetic-device-fp"
                if target.is_file():
                    expected = target.read_text(encoding="ascii")
                    queued = subprocess.check_output([sys.executable, "-B", str(implementation), "pending"],
                                                     cwd=root, text=True, timeout=5)
                    if expected and any(row.split()[0] == expected for row in queued.splitlines() if row.strip()):
                        subprocess.run([sys.executable, "-B", str(implementation), "accept", expected],
                                       cwd=root, check=True, timeout=5)
                        return
                time.sleep(.06)
            raise TimeoutError("synthetic device did not request approval")

        with HTTPServer(("127.0.0.1", 0), issuer.Handler) as server:
            tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
            tls.load_cert_chain(root / "relay.pem", root / "relay-key.pem")
            server.socket = tls.wrap_socket(server.socket, server_side=True)

            def serve():
                issuer.db = issuer.connect()
                try:
                    server.serve_forever(poll_interval=.05)
                finally:
                    issuer.db.close()

            worker = threading.Thread(target=serve, daemon=True)
            worker.start()
            approval = threading.Thread(target=approve_fixture, daemon=True)
            approval.start()
            try:
                arguments = root / "jvm.args"
                path = classpath.read_text(encoding="utf-8").replace("\\", "/")
                arguments.write_text('-cp "' + path + '"\ntop.nyqking.kb.DormInteropProbe\n', encoding="utf-8")
                subprocess.run(["java", "@" + str(arguments), str(server.server_port), str(relay_port),
                                str(root / "local-root.pem")], input=invitation, text=True,
                               check=True, timeout=35)
            finally:
                server.shutdown()
                worker.join(timeout=5)
                approval.join(timeout=10)
    finally:
        os.chdir(safe_dir)


def run(binary, classpath=None):
    source = Path(__file__).with_name("stream.conf").read_text(encoding="utf-8")
    if source.count("proxy_pass ") != 1 or "proxy_pass ssgl.usst.edu.cn:443;" not in source:
        raise AssertionError("unexpected upstream")
    if "ssl_verify_client on;" not in source or "listen 127.0.0.1:9443 ssl;" not in source:
        raise AssertionError("mandatory client authentication or loopback default missing")
    with tempfile.TemporaryDirectory(prefix="usst-local-") as directory:
        root = Path(directory).resolve()
        (root / "logs").mkdir()
        (root / "temp").mkdir()
        server_ca = issue(root, "local-root", "Synthetic Loopback CA")
        device_ca = issue(root, "device-ca", "Synthetic Device CA")
        other_ca = issue(root, "other-ca", "Unregistered CA")
        issue(root, "relay", "relay.example.org", server_ca)
        issue(root, "school", "ssgl.usst.edu.cn", server_ca)
        issue(root, "phone", "personal", device_ca, device=True)
        issue(root, "unknown", "other", other_ca, device=True)
        relay_port, school_port = port(), port()
        while relay_port == school_port:
            school_port = port()
        relay = (source.replace("127.0.0.1:9443", f"127.0.0.1:{relay_port}")
                 .replace("/etc/usst-dorm/", "").replace("relay-fullchain.pem", "relay.pem")
                 .replace("ssgl.usst.edu.cn:443", f"127.0.0.1:{school_port}"))
        config = (
            "worker_processes 1;\ndaemon off;\nmaster_process off;\n"
            "error_log logs/error.log crit;\npid logs/loopback.pid;\nevents { worker_connections 128; }\n"
            "stream {\n" + relay + "\n}\n"
            "http { access_log off; server {\n"
            f"listen 127.0.0.1:{school_port} ssl;\n"
            "server_name ssgl.usst.edu.cn;\nssl_certificate school.pem;\nssl_certificate_key school-key.pem;\n"
            'location = /api/Voucher/GetDormElectricityFees { default_type application/json; '
            """if ($http_cookie = "fixture=local-only") { return 200 '{"Success":true,"Status":"200","Data":{"StudentId":"synthetic","SurplusZMMoney":"36.50 元","SurplusZM":"57.40 度","SurplusKTMoney":"0.00 元","SurplusKT":"0 度"}}'; } """
            """return 200 '{"Success":true,"Status":999,"Data":null}'; } } }\n"""
        )
        (root / "test.conf").write_text(config, encoding="utf-8")
        args = [str(binary), "-p", root.as_posix() + "/", "-c", "test.conf"]
        subprocess.run(args + ["-t"], cwd=root, check=True, timeout=15)
        process = subprocess.Popen(args, cwd=root, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        try:
            for _ in range(80):
                if process.poll() is not None:
                    raise RuntimeError("loopback process exited")
                try:
                    with socket.create_connection(("127.0.0.1", relay_port), timeout=.2):
                        break
                except OSError:
                    time.sleep(.05)
            else:
                raise TimeoutError("loopback listener unavailable")

            def request(identity, name="relay.example.org", school="ssgl.usst.edu.cn"):
                transport = ssl.create_default_context(cafile=str(root / "local-root.pem"))
                if identity:
                    transport.load_cert_chain(root / (identity + ".pem"), root / (identity + "-key.pem"))
                campus = ssl.create_default_context(cafile=str(root / "local-root.pem"))
                incoming, outgoing = ssl.MemoryBIO(), ssl.MemoryBIO()
                engine = campus.wrap_bio(incoming, outgoing, server_hostname=school)
                with socket.create_connection(("127.0.0.1", relay_port), timeout=4) as client:
                    with transport.wrap_socket(client, server_hostname=name) as tunnel:
                        read_inside_tunnel(tunnel, engine, incoming, outgoing)

            request("phone")
            print("PASS authenticated outer TLS, verified inner HTTPS, synthetic HTTP 200 / status 999")
            for label, args in (
                ("missing device certificate", (None,)), ("untrusted device certificate", ("unknown",)),
                ("wrong relay hostname", ("phone", "other.invalid")),
                ("wrong school hostname", ("phone", "relay.example.org", "other.invalid")),
            ):
                try:
                    request(*args)
                except (ssl.SSLError, ConnectionError):
                    print("PASS rejected", label)
                else:
                    raise AssertionError("accepted " + label)
            request("phone")
            print("PASS valid connection remains available after rejections")
            if classpath is not None:
                probe_android_client(root, device_ca, relay_port, classpath)
        finally:
            if process.poll() is None:
                process.terminate()
            process.wait(timeout=10)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--nginx", required=True, type=Path, help="NGINX/OpenResty binary with the stream SSL module")
    parser.add_argument("--client-classpath", type=Path, help="Classpath from :schedule:writeDormProbeClasspath")
    options = parser.parse_args()
    run(options.nginx.resolve(strict=True), options.client_classpath.resolve(strict=True) if options.client_classpath else None)
