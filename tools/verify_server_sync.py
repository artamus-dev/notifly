"""Exercise real Android sync on one or two claimed emulators against an isolated managed server."""
import argparse
import hashlib
import http.client
import json
import os
from pathlib import Path
import re
import ssl
import subprocess
import urllib.parse
import uuid

from android_device_claim import require_claim
from run_android_checks import parse_result

ROOT = Path(__file__).resolve().parents[1]
SELECTOR = "ph.notifly.data.local.ServerSyncLiveTest#exerciseLiveServer"
VECTOR_PEM = """-----BEGIN CERTIFICATE-----
MIIBkzCCATmgAwIBAgIUdCSQ4Mb/hHcyKOh2oUD7huV1tikwCgYIKoZIzj0EAwIw
HjEcMBoGA1UEAwwTbm90aWZseS10ZXN0LXZlY3RvcjAgFw0yNjExMDYxOTQ0Mjda
GA8yMTI2MTAxMzE5NDQyN1owHjEcMBoGA1UEAwwTbm90aWZseS10ZXN0LXZlY3Rv
cjBZMBMGByqGSM49AgEGCCqGSM49AwEHA0IABE44i5fYtJ1DMqX9g1cFr83k1kH6
0wyJ16wdQDdZMOTVmSGLxfQiyuWrjFxiMOpuvhygR6weu/a1BlxjjqPC7oGjUzBR
MB0GA1UdDgQWBBTCcbGdb1PZSC/m+ibHYVOff09jpTAfBgNVHSMEGDAWgBTCcbGd
b1PZSC/m+ibHYVOff09jpTAPBgNVHRMBAf8EBTADAQH/MAoGCCqGSM49BAMCA0gA
MEUCIQDumTupXetHgUakYEyeUdprIvP1czbCQduJRIt1oo9YKgIgBI5FShiU6ggF
pEpzG9tRahsdJqgNBcGkm1t/2cULCoA=
-----END CERTIFICATE-----
"""
VECTOR_FINGERPRINT = "C721943316188673A89E1E29A362114C97B9C56675518E0A137559ABB5EE63EC"


def spki_sha256(der):
    """SHA-256 of the DER SubjectPublicKeyInfo of an X.509 certificate (stdlib-only DER walk)."""
    def tlv(i):
        n, i = der[i + 1], i + 2
        if n & 0x80:
            k = n & 0x7F
            n, i = int.from_bytes(der[i:i + k], "big"), i + k
        return i, i + n

    i, _ = tlv(0)  # Certificate
    i, _ = tlv(i)  # tbsCertificate
    if der[i] == 0xA0:  # optional [0] version
        _, i = tlv(i)
    for _ in range(5):  # serial, signature alg, issuer, validity, subject
        _, i = tlv(i)
    _, end = tlv(i)
    return hashlib.sha256(der[i:end]).hexdigest()


def _self_check():
    got = spki_sha256(ssl.PEM_cert_to_DER_cert(VECTOR_PEM))
    assert got == VECTOR_FINGERPRINT.lower(), f"SPKI vector mismatch: {got}"


def main():
    _self_check()
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--primary", required=True)
    parser.add_argument("--secondary")
    parser.add_argument("--server-url", required=True)
    parser.add_argument("--device-server-url", required=True)
    parser.add_argument("--admin-token-file", required=True, type=Path)
    args = parser.parse_args()
    if args.secondary and args.primary == args.secondary:
        parser.error("Two different claimed emulators are required")
    if not args.device_server_url.startswith("https://"):
        parser.error("--device-server-url must start with https://")
    server = urllib.parse.urlsplit(args.server_url)
    if server.scheme != "https" or not server.hostname:
        parser.error("--server-url must be an https:// URL")
    credentials = json.loads(args.admin_token_file.read_text(encoding="utf-8"))
    token = credentials["token"]
    fingerprint = credentials["fingerprint"].replace(":", "").lower()
    if not re.fullmatch(r"[0-9a-f]{64}", fingerprint):
        parser.error("credentials fingerprint must be 64 hex characters")
    pin_context = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
    pin_context.check_hostname = False
    pin_context.verify_mode = ssl.CERT_NONE  # self-signed; trust comes from the SPKI pin below
    evidence = ROOT / "temp/server-sync-live" / uuid.uuid4().hex
    evidence.mkdir(parents=True, exist_ok=True)
    report = {"phases": [], "passed": False, "transport": "https, SPKI pinned",
              "fingerprint": ":".join(fingerprint[i:i + 2] for i in range(0, 64, 2)).upper()}

    def api(path, method="GET", body=None):
        data = None if body is None else json.dumps(body).encode()
        conn = http.client.HTTPSConnection(server.hostname, server.port or 443, timeout=15, context=pin_context)
        try:
            conn.connect()
            if spki_sha256(conn.sock.getpeercert(binary_form=True)) != fingerprint:
                raise RuntimeError("Server certificate SPKI does not match pinned fingerprint")
            conn.request(method, server.path.rstrip("/") + path, body=data,
                         headers={"Authorization": "Bearer " + token, "Content-Type": "application/json"})
            response = conn.getresponse()
            payload = response.read()
            if response.status >= 400:
                raise RuntimeError(f"{method} {path} failed with HTTP {response.status}")
            return json.loads(payload)
        finally:
            conn.close()

    def probe(serial, phase, name, code=None):
        claim = require_claim(serial)
        adb = Path(os.environ["LOCALAPPDATA"]) / "Android/Sdk/platform-tools/adb.exe" if os.name == "nt" else Path("adb")
        command = [str(adb), "-t", str(claim["transport"]), "shell", "am", "instrument", "-w", "-r",
                   "-e", "class", SELECTOR, "-e", "serverUrl", args.device_server_url,
                   "-e", "fingerprint", fingerprint.upper(), "-e", "phase", phase, "-e", "deviceName", name]
        if code:
            command += ["-e", "pairingCode", code]
        command += ["ph.notifly.shared.test/androidx.test.runner.AndroidJUnitRunner"]
        result = subprocess.run(command, cwd=ROOT, text=True, encoding="utf-8", errors="replace",
                                stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=120)
        output = result.stdout.replace(token, "<REDACTED>")
        if code:
            output = output.replace(code, "<REDACTED>")
        (evidence / f"{serial}-{phase}.txt").write_text(output, encoding="utf-8")
        parsed = parse_result(output, SELECTOR)
        passed = result.returncode == 0 and parsed["passed"] and len(parsed["tests"]) == 1
        report["phases"].append({"serial": serial, "phase": phase, "passed": passed})
        print(f"{serial}: {phase}: {'PASS' if passed else 'FAIL'}", flush=True)
        if not passed:
            raise RuntimeError("Android live check failed; see sanitized evidence: " + str(evidence / f"{serial}-{phase}.txt"))

    try:
        # This is deliberately restricted to a fresh server to avoid touching existing devices or ledgers.
        overview = api("/api/v2/admin")
        if overview["devices"] or api("/api/v2/admin/ledger")["total"]:
            raise RuntimeError("Use a fresh isolated server with no devices or ledger entries")
        primary_name, secondary_name = "[TEST]-Primary", "[TEST]-Secondary"
        probe(args.primary, "pair", primary_name, api("/api/v2/admin/pairing-code", "POST", {})["code"])
        main = api("/api/v2/admin")["devices"][0]
        probe(args.primary, "blocked", primary_name)
        api(f'/api/v2/admin/devices/{main["id"]}/approve', "POST", {})
        probe(args.primary, "restore", primary_name)
        probe(args.primary, "pinned", primary_name)
        probe(args.primary, "upload", primary_name)
        ledger = api("/api/v2/admin/ledger")
        assert ledger["total"] == 1
        assert ledger["items"][0]["amountMinor"] == 12345
        assert ledger["items"][0]["title"].startswith("[TEST]")
        assert ledger["items"][0]["accountName"] == "[TEST] Wallet"
        assert not {"note", "captureId", "sourceApp", "rawText", "identifiers"}.intersection(ledger["items"][0])
        probe(args.primary, "unsafe", primary_name)
        assert api("/api/v2/admin/ledger")["items"][0]["amountMinor"] == 12345
        def amounts():
            return [row["amountMinor"] for row in api("/api/v2/admin/ledger")["items"]]
        if args.secondary:
            probe(args.secondary, "pair", secondary_name, api("/api/v2/admin/pairing-code", "POST", {})["code"])
            devices = api("/api/v2/admin")["devices"]
            assert len(devices) == 2
            secondary = next(d for d in devices if d["id"] != main["id"])
            api(f'/api/v2/admin/devices/{secondary["id"]}/approve', "POST", {})
            probe(args.secondary, "receive", secondary_name)
            assert amounts() == [20000]
            probe(args.primary, "conflict", primary_name)
            assert amounts() == [30000]
            probe(args.secondary, "adopt", secondary_name)
            assert amounts() == [30000]
        probe(args.primary, "delete", primary_name)
        assert amounts() == []
        if args.secondary:
            probe(args.secondary, "deletion", secondary_name)
            api(f'/api/v2/admin/devices/{secondary["id"]}', "DELETE")
            probe(args.secondary, "revoked", secondary_name)
            assert amounts() == []
            devices = api("/api/v2/admin")["devices"]
            assert next(d for d in devices if d["id"] == secondary["id"])["status"] == "revoked"
        report["passed"] = True
        assertions = ["first upload waits for approval", "drafts and private fields excluded",
                      "unsafe money preserved locally"]
        if args.secondary:
            assertions += ["second device reviews before accepting", "conflict keeps both versions",
                           "remote edit and deletion wait for approval", "revocation enforced"]
        else:
            report["secondaryPhases"] = "skipped (single emulator)"
        report["serverAssertions"] = assertions + ["deletion delivered"]
    finally:
        (evidence / "results.json").write_text(json.dumps(report, indent=2), encoding="utf-8")
        print("Evidence: " + str(evidence / "results.json"), flush=True)


if __name__ == "__main__":
    main()
