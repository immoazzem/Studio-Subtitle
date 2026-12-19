import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPT = Path(__file__).with_name("verify_balanced_srt.py")
FIXTURE = {
    "duration_ms": 93000,
    "tolerance_ms": 500,
    "anchors": [
        {"start_ms": 2748, "end_ms": 6748},
        {"start_ms": 86548, "end_ms": 90108},
    ],
}

class VerificationTest(unittest.TestCase):
    def run_check(self, cues, fixture=FIXTURE):
        with tempfile.TemporaryDirectory() as d:
            root = Path(d)
            (root / "actual.srt").write_text(cues, encoding="utf-8-sig")
            (root / "fixture.json").write_text(json.dumps(fixture), encoding="utf-8")
            return subprocess.run(
                [sys.executable, str(SCRIPT), str(root / "actual.srt"), str(root / "fixture.json")],
                text=True, capture_output=True, check=False,
            )

    def test_accepts_timed_japanese_including_late_cue(self):
        r = self.run_check("1\n00:00:02,750 --> 00:00:06,748\nこんにちは。\n\n2\n00:01:26,550 --> 00:01:30,108\nそれではまた。\n")
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertIn("anchors=2", r.stdout)
        self.assertNotIn("こんにちは", r.stdout + r.stderr)

    def test_rejects_late_timestamp_reset(self):
        r = self.run_check("1\n00:00:02,750 --> 00:00:06,748\nこんにちは。\n\n2\n00:00:07,100 --> 00:00:09,200\nそれではまた。\n")
        self.assertNotEqual(r.returncode, 0)
        self.assertIn("anchor 2", r.stderr)

    def test_rejects_empty_export(self):
        r = self.run_check("")
        self.assertNotEqual(r.returncode, 0)
        self.assertIn("no cues", r.stderr)

    def test_rejects_out_of_media_duration(self):
        r = self.run_check("1\n00:00:02,750 --> 00:00:06,748\nこんにちは。\n\n2\n00:01:26,550 --> 00:01:35,000\nそれではまた。\n")
        self.assertNotEqual(r.returncode, 0)
        self.assertIn("outside media duration", r.stderr)

    def test_anchors_cannot_match_one_cue_twice(self):
        fixture = {"duration_ms":93000,"tolerance_ms":500,"anchors":[
            {"start_ms":2748,"end_ms":6748},{"start_ms":2770,"end_ms":6800}]}
        r = self.run_check("1\n00:00:02,750 --> 00:00:06,748\nこんにちは。\n", fixture)
        self.assertNotEqual(r.returncode, 0)
        self.assertIn("anchor 2", r.stderr)

    def test_rejects_scene_local_cue_number_reset(self):
        r = self.run_check("1\n00:00:02,750 --> 00:00:06,748\nこんにちは。\n\n1\n00:01:26,550 --> 00:01:30,108\nそれではまた。\n")
        self.assertNotEqual(r.returncode, 0)
        self.assertIn("cue 2 has invalid sequence number", r.stderr)

if __name__ == "__main__":
    unittest.main()
