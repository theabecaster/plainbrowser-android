#!/usr/bin/env python3
"""The relying party of the spike: fixed requests out, answers written down and, for a restore key, checked (docs/plan/01, F3.1). Not a server of Plain's."""
import base64
import hashlib
import json
import subprocess
import tempfile
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path

RP, CHALLENGE = "fixture.example", "Zml4dHVyZS1jaGFsbGVuZ2UtMDAwMDAwMDAwMQ"
CREATE = {"challenge": CHALLENGE, "rp": {"name": "Fixture", "id": RP}, "user": {"id": "Zml4dHVyZS11c2Vy", "name": "fixture", "displayName": "Fixture"},
          "pubKeyCredParams": [{"type": "public-key", "alg": -7}], "attestation": "none", "excludeCredentials": [],
          "authenticatorSelection": {"requireResidentKey": True, "residentKey": "required", "userVerification": "required"}}
GET = {"challenge": CHALLENGE, "rpId": RP, "userVerification": "discouraged", "allowCredentials": []}
key = {}


def raw(text):
    return base64.urlsafe_b64decode(text + "=" * (-len(text) % 4))


def der(public):
    """`publicKey` as openssl reads it. Play services sends the COSE key (RFC 9053, 7.1.1) where WebAuthn, 5.2.1.1, asks for a SubjectPublicKeyInfo."""
    if public[:7] != bytes.fromhex("a5010203262001") or len(public) != 77:
        return public
    return bytes.fromhex("3059301306072a8648ce3d020106082a8648ce3d03010703420004") + public[10:42] + public[45:77]


def verdict(answer):
    """Whether the key that was made signed this challenge, by openssl."""
    response = answer["response"]
    client, data = raw(response["clientDataJSON"]), raw(response["authenticatorData"])
    if answer["id"] != key.get("id"):
        return "another key"
    if json.loads(client)["challenge"].rstrip("=") != CHALLENGE or data[:32] != hashlib.sha256(RP.encode()).digest():
        return "another challenge or party"
    with tempfile.TemporaryDirectory() as folder:
        at = Path(folder)
        (at / "key").write_bytes(der(key["public"])), (at / "signature").write_bytes(raw(response["signature"])), (at / "data").write_bytes(data + hashlib.sha256(client).digest())
        pem = subprocess.run(["openssl", "pkey", "-pubin", "-inform", "DER", "-in", at / "key", "-out", at / "pem"], capture_output=True)
        done = subprocess.run(["openssl", "dgst", "-sha256", "-verify", at / "pem", "-signature", at / "signature", at / "data"], capture_output=True, text=True)
        return "good signature" if pem.returncode == 0 and done.returncode == 0 else "bad signature"


class Door(BaseHTTPRequestHandler):
    def answer(self, text):
        self.send_response(200), self.send_header("content-length", str(len(text))), self.end_headers(), self.wfile.write(text.encode())

    def do_GET(self):
        self.answer(json.dumps({"/create": CREATE, "/get": GET}[self.path]))

    def do_POST(self):
        said = json.loads(self.rfile.read(int(self.headers["content-length"])))
        if self.path == "/made":
            key.update(id=said["id"], public=raw(said["response"].get("publicKey", "")))
            print(f"   fixture  key made: {json.dumps(said)}", flush=True)      # a throwaway key of a party that does not exist
            return self.answer("kept")
        result = verdict(said)
        print(f"   fixture  {result}: {json.dumps(said)}", flush=True)
        self.answer(result)

    def log_message(self, *words):
        pass


def serve():
    HTTPServer(("127.0.0.1", 18081), Door).serve_forever()
