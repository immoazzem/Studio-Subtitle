import hashlib
import json
import tempfile
import unittest
from pathlib import Path
from large_v2_contract import verify_files, SIDECARS, MODEL_FILE

class ContractTests(unittest.TestCase):
    def test_real_sidecars_match_all_pins(self):
        verify_files(Path(__file__).parent.parent / "model", SIDECARS)

    def test_wrong_length_refused_before_hashing(self):
        with tempfile.TemporaryDirectory() as root:
            f = Path(root) / "model.bin"
            f.write_bytes(b"partial")
            with self.assertRaisesRegex(ValueError, "length mismatch"):
                verify_files(Path(root), (MODEL_FILE,))

    def test_same_size_replacement_refused(self):
        with tempfile.TemporaryDirectory() as root:
            f = Path(root) / "model.bin"
            f.write_bytes(b"replacement")
            with self.assertRaisesRegex(ValueError, "digest mismatch"):
                verify_files(Path(root), (("model.bin", 11, hashlib.sha256(b"trusteddata").hexdigest()),))

    def test_missing_or_symlink_refused(self):
        with tempfile.TemporaryDirectory() as root:
            d = Path(root)
            with self.assertRaisesRegex(ValueError, "not a regular file"):
                verify_files(d, (MODEL_FILE,))
            (d/"link-target").write_bytes(b"model")
            (d/"model.bin").symlink_to(d/"link-target")
            with self.assertRaisesRegex(ValueError, "not a regular file"):
                verify_files(d, (MODEL_FILE,))
