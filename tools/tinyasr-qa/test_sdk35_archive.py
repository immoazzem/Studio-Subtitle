import hashlib
import io
from pathlib import Path
import tempfile
import unittest
import zipfile

try:
    import sdk35_archive as gate
except ModuleNotFoundError:
    gate = None


def fixture():
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w", zipfile.ZIP_STORED) as z:
        z.writestr("x86_64/source.properties", b"Pkg.Revision=9\n")
        z.writestr("x86_64/system.img", b"local CRC test payload")
    return buf.getvalue()


class VerifiedFile(unittest.TestCase):
    def check(self, data, size, sha):
        self.assertIsNotNone(gate, "no received-file SDK integrity gate")
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "received.zip"
            path.write_bytes(data)
            with path.open("rb") as f:
                return gate.verify(f, size, sha)

    def test_full_file_and_every_member(self):
        data = fixture()
        self.assertEqual(self.check(data, len(data), hashlib.sha1(data).hexdigest()), 2)

    def test_short_file(self):
        data = fixture()
        with self.assertRaisesRegex(ValueError, "byte count"):
            self.check(data[:-1], len(data), hashlib.sha1(data).hexdigest())

    def test_same_length_wrong_hash(self):
        data = fixture()
        with self.assertRaisesRegex(ValueError, "SHA-1"):
            self.check(data, len(data), "0" * 40)

    def test_matching_digest_does_not_skip_zip_crc(self):
        data = fixture().replace(b"local CRC test payload", b"LOCAL CRC test payload")
        with self.assertRaisesRegex(ValueError, "CRC"):
            self.check(data, len(data), hashlib.sha1(data).hexdigest())


if __name__ == "__main__":
    unittest.main(verbosity=2)
