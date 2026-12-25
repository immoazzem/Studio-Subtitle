"""The held-out fixture cannot quietly turn into a repeated-speaker/control case."""
import struct
import unittest
from prepare_heldout import ROWS, check_manifest, float_payload

class HeldoutInputTests(unittest.TestCase):
    def test_distinct_recording_text_and_different_source_speaker_categories(self):
        check_manifest(ROWS)
        for index in (0, 1, 4):
            rows = list(ROWS); changed = list(rows[-1]); changed[index] = rows[0][index]; rows[-1] = changed
            with self.subTest(index=index), self.assertRaises(ValueError):
                check_manifest(rows)
        with self.assertRaises(ValueError):
            check_manifest([(i, s, n, 0, h) for i, s, n, _, h in ROWS])

    def test_requires_exactly_the_original_float_payload(self):
        raw = struct.pack("<ff", 0.25, -0.125)
        fmt = struct.pack("<HHIIHH", 3, 1, 16000, 64000, 4, 32)
        chunks = b"WAVEfmt " + struct.pack("<I",16) + fmt + b"data" + struct.pack("<I",8) + raw
        wav = b"RIFF" + struct.pack("<I",len(chunks)) + chunks
        self.assertEqual(float_payload(wav,2),raw)
        for data,n in ((wav,1),(wav[:-4],2),(wav + b"pad",2)):
            with self.subTest(n=n), self.assertRaises(ValueError):
                float_payload(data,n)

if __name__ == "__main__":
    unittest.main()
