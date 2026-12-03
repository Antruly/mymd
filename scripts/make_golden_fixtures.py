#!/usr/bin/env python3
"""Generate the frozen v1 compatibility fixtures.

Independent implementation of docs/FORMAT.md (Python + `cryptography`) so the
Kotlin reader is checked against bytes it did not produce. Re-run only if a new
format version is added; v1 fixtures must never change.

Outputs:
  app/src/test/resources/golden/v1.blob      ~10 KB, 3 chunks of 4096 bytes
  app/src/test/resources/golden/v1.index     sealed index JSON
  app/src/test/resources/golden/v1.json      expected values for the tests
"""
import hashlib
import hmac
import json
import os
import struct

from cryptography.hazmat.primitives.ciphers.aead import AESGCM

MASTER = bytes(range(32))                 # fixed, test-only
PASSWORD = "mymd1234"
NONCE_BASE = bytes([0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77, 0x88])
CHUNK = 4096
PLAIN_LEN = 10000
PLAIN = bytes(((i * 37 + 11) & 0xFF) for i in range(PLAIN_LEN))
META = {"name": "golden.mp4", "mime": "video/mp4", "addedAt": 1700000000}
INDEX_JSON = json.dumps(
    {"version": 1,
     "folders": [{"id": "f_ab12", "name": "旅行"}],
     "entries": [{"blob": "0123456789abcdef0123456789abcdef",
                  "alias": "保险箱视频 01", "folder": "f_ab12",
                  "size": 815290, "durationMs": 8023, "isVideo": True,
                  "addedAt": 1796275914398,
                  "origName": "golden.mp4"}]},
    ensure_ascii=False, separators=(",", ":")).encode()


def hkdf(ikm, salt, info, length=32):
    prk = hmac.new(salt, ikm, hashlib.sha256).digest()
    t, okm, i = b"", b"", 1
    while len(okm) < length:
        t = hmac.new(prk, t + info + bytes([i]), hashlib.sha256).digest()
        okm += t
        i += 1
    return okm[:length]


def nonce(index):
    return NONCE_BASE + struct.pack(">I", index)


def aad(prefix, index=None):
    if index is None:
        return prefix.encode()
    return prefix.encode() + b"\x01" + struct.pack(">I", index)


def build_blob(kek):
    file_key = hashlib.sha256(b"golden-file-key").digest()
    wrapped = AESGCM(kek).encrypt(nonce(0xFFFFFFFF), file_key, aad("MYMDKEY"))
    meta_plain = json.dumps(META, ensure_ascii=False, separators=(",", ":")).encode()
    meta_cipher = AESGCM(file_key).encrypt(nonce(0xFFFFFFFE), meta_plain, aad("MYMDMETA"))

    header = bytearray()
    header += b"MYMD"
    header += bytes([1, 0])
    header += struct.pack("<H", CHUNK // 1024)
    header += struct.pack("<Q", PLAIN_LEN)
    header += struct.pack("<I", len(meta_cipher))
    header += NONCE_BASE
    header += wrapped
    header += nonce(0xFFFFFFFE)
    assert len(header) == 88

    body = bytearray(header)
    body += meta_cipher
    chunks = 0
    pos = 0
    while pos < len(PLAIN):
        block = PLAIN[pos:pos + CHUNK]
        body += AESGCM(file_key).encrypt(nonce(chunks), block, aad("MYMD", chunks))
        pos += CHUNK
        chunks += 1
    assert chunks == 3
    return bytes(body)


def build_index(kek):
    sealed_nonce = bytes(range(12))
    ct = AESGCM(kek).encrypt(sealed_nonce, INDEX_JSON, "MYMD-INDEX".encode())
    return sealed_nonce + ct


def main():
    root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    out = os.path.join(root, "app", "src", "test", "resources", "golden")
    os.makedirs(out, exist_ok=True)
    kek = hkdf(MASTER, b"MyMD|vault|v1", b"wrap|" + PASSWORD.encode())
    blob = build_blob(kek)
    index = build_index(kek)
    with open(os.path.join(out, "v1.blob"), "wb") as f:
        f.write(blob)
    with open(os.path.join(out, "v1.index"), "wb") as f:
        f.write(index)
    manifest = {
        "master_b64": __import__("base64").b64encode(MASTER).decode(),
        "password": PASSWORD,
        "plain_size": PLAIN_LEN,
        "plain_sha256": hashlib.sha256(PLAIN).hexdigest(),
        "meta": META,
        "chunk_size": CHUNK,
        "index_json_sha256": hashlib.sha256(INDEX_JSON).hexdigest(),
        "blob_size": len(blob),
    }
    with open(os.path.join(out, "v1.json"), "w") as f:
        json.dump(manifest, f, ensure_ascii=False, indent=2)
    print(json.dumps(manifest, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
