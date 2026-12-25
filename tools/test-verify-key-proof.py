#!/usr/bin/env python3
"""Tests tools/verify-key-proof: a real attestation (testdata), and made-up ones under a root made
here, each with one thing wrong. Needs openssl."""
import base64
import importlib.machinery
import importlib.util
import os
import re
import subprocess
import tempfile
import sys
import unittest

sys.dont_write_bytecode = True
HERE = os.path.dirname(os.path.abspath(__file__))
loader = importlib.machinery.SourceFileLoader("proof", os.path.join(HERE, "verify-key-proof"))
proof = importlib.util.module_from_spec(importlib.util.spec_from_loader("proof", loader))
loader.exec_module(proof)
with open(os.path.join(HERE, "testdata", "key-proof-pixel-9-pro.txt"), encoding="ascii") as sample:
    REAL = sample.read()


def element(tag, *contents):
    body = b"".join(contents)
    size = bytes([len(body)]) if len(body) < 128 else b"\x82" + len(body).to_bytes(2, "big")
    return tag + size + body


def integer(value):
    return element(b"\x02", value.to_bytes(value.bit_length() // 8 + 1, "big"))


def field(number, content):
    """An explicitly tagged [number], as authorization lists have."""
    return element(bytes([0xA0 | number]) if number < 31 else bytes([0xBF, 0x80 | number >> 7, number & 0x7F]), content)


def description(level=1, origin=0, purposes=(2,), auth=None):
    hardware = [field(1, element(b"\x31", *map(integer, purposes)))]
    hardware += [field(503, b"\x05\x00")] if auth is None else [field(504, integer(auth))]
    hardware.append(field(702, integer(origin)))
    listed = lambda code: element(b"\x0a", bytes([code]))
    return element(b"\x30", integer(300), listed(level), integer(300), listed(level),
                   element(b"\x04", b"challenge"), element(b"\x04"), element(b"\x30"), element(b"\x30", *hardware))


class Maker:
    """A root, an intermediate and Keys under it."""

    def __init__(self, work):
        self.work = work
        self.make("root", None, "CA:TRUE")
        self.make("middle", "root", "CA:TRUE")

    def path(self, name):
        return os.path.join(self.work, name)

    def make(self, name, issuer, ca, attestation=None):
        with open(self.path("cnf"), "w", encoding="ascii") as file:
            file.write(f"[e]\nbasicConstraints=critical,{ca}\n")
            if attestation:
                file.write(f"1.3.6.1.4.1.11129.2.1.17=DER:{attestation.hex(':')}\n")
        run = lambda *command: subprocess.run(["openssl", *command], check=True, capture_output=True)
        run("ecparam", "-name", "prime256v1", "-genkey", "-noout", "-out", self.path(name + ".key"))
        run("req", "-new", "-key", self.path(name + ".key"), "-subj", f"/CN={name}", "-out", self.path("csr"))
        signer = ["-key", self.path(name + ".key")] if issuer is None else [
            "-CA", self.path(issuer + ".pem"), "-CAkey", self.path(issuer + ".key")]
        run("x509", "-req", "-in", self.path("csr"), *signer, "-days", "2", "-extfile", self.path("cnf"),
            "-extensions", "e", "-out", self.path(name + ".pem"))
        with open(self.path(name + ".pem"), encoding="ascii") as file:
            return file.read()

    def pem(self, name):
        with open(self.path(name + ".pem"), encoding="ascii") as file:
            return file.read()

    def file(self, attestation, chain=("middle", "root"), issuer="middle"):
        leaf = self.make("leaf", issuer, "CA:FALSE", attestation)
        return line(leaf) + "\n" + leaf + "".join(self.pem(name) for name in chain)


def line(pem):
    key = proof.Certificate(base64.b64decode("".join(pem.split("-----")[2].split()))).key
    blob = b"".join(len(part).to_bytes(4, "big") + part for part in (b"ecdsa-sha2-nistp256", b"nistp256", key))
    return "ecdsa-sha2-nistp256 " + base64.b64encode(blob).decode() + " phone"


class VerifyKeyProofTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.maker = Maker(directory.name)

    def facts(self, text, **options):
        return dict(proof.verify(text, roots=self.maker.path("root.pem"), **options))

    def refused(self, reason, text, **options):
        with self.assertRaisesRegex(proof.Invalid, reason):
            self.facts(text, **options)

    def test_a_real_phone(self):
        facts = dict(proof.verify(REAL, REAL.splitlines()[0]))
        self.assertEqual("StrongBox", facts["Made in"])
        self.assertEqual("not enforced by the hardware", facts["Fingerprint"])
        self.assertEqual("verified", facts["Android"])

    def test_a_real_phone_altered(self):
        body = REAL.index("-----BEGIN") + 900
        altered = REAL[:body] + ("A" if REAL[body] != "A" else "B") + REAL[body + 1:]
        with self.assertRaises(proof.Invalid):
            proof.verify(altered)

    def test_a_fingerprint_for_every_signature(self):
        facts = self.facts(self.maker.file(description(auth=2)))
        self.assertEqual("enforced by the hardware, for every Signature (fingerprint or face)", facts["Fingerprint"])
        self.assertIn("screen lock", self.facts(self.maker.file(description(auth=3)))["Fingerprint"])
        self.assertIn("not enforced", self.facts(self.maker.file(description()))["Fingerprint"])

    def test_another_key(self):
        text = self.maker.file(description())
        self.refused("different Key than the one you gave", text, public_key=REAL.splitlines()[0])
        self.refused("for a different Key", REAL.splitlines()[0] + "\n" + text.split("\n", 1)[1])

    def test_names_the_key_it_proved(self):
        """The file's first line is anyone's to write: what to compare must be the Key that was checked."""
        text = self.maker.file(description())
        proven = " ".join(text.split()[:2])
        for lure in ("ssh-ed25519 AAAAC3Nza you@laptop\n", "ssh-ed25519 AAAAC3Nza \x1b[2K ", "\n\n"):
            self.assertEqual(proven, self.facts(lure + text)["Key"])

    def test_not_google(self):
        with self.assertRaisesRegex(proof.Invalid, "don't lead to Google"):
            proof.verify(self.maker.file(description()))
        self.refused("don't lead to Google", REAL)

    def test_a_key_certified_by_another_key_that_is_no_authority(self):
        self.maker.make("other", "middle", "CA:FALSE")
        self.refused("don't lead to Google", self.maker.file(description(), ("other", "middle", "root"), issuer="other"))

    def test_a_description_in_the_middle(self):
        self.maker.make("between", "middle", "CA:TRUE", description())
        self.refused("in the middle", self.maker.file(description(), ("between", "middle", "root"), issuer="between"))

    def test_revoked(self):
        text = self.maker.file(description())
        serial = proof.Certificate(base64.b64decode("".join(self.maker.pem("middle").split("-----")[2].split()))).serial
        self.refused("revoked", text, revoked={f"{serial:x}"})
        self.facts(text, revoked={"1234"})

    def test_not_made_in_hardware(self):
        self.refused("in software", self.maker.file(description(level=0)))
        self.refused("brought in", self.maker.file(description(origin=2)))
        self.refused("for signing", self.maker.file(description(purposes=(7,))))
        self.refused("how it was made", self.maker.file(None))
        self.refused("can't be read", self.maker.file(b"\x30\x03\x02\x01\x01"))

    def test_no_proof_at_all(self):
        self.refused("no certificates", REAL.splitlines()[0])
        self.refused("no ecdsa", re.sub("ecdsa-sha2", "x", self.maker.file(description())))


if __name__ == "__main__":
    unittest.main()
