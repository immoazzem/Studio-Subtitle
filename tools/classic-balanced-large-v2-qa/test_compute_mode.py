"""Host QA CLI contract; does not load weights or claim inference works."""
import unittest
from types import SimpleNamespace
from unittest.mock import Mock, patch

import run_large_v2 as smoke

class ComputeModeTests(unittest.TestCase):
    def test_default_and_options_only_are_backwards_compatible(self):
        args = smoke.parse_args(["model", "upstream", "fixture", "--options-only"])
        self.assertEqual(args.compute_type, "float32")
        self.assertTrue(args.options_only)

    def test_auto_is_not_a_valid_precision_for_comparison(self):
        with self.assertRaises(SystemExit) as failure:
            smoke.parse_args(["model", "upstream", "fixture", "--compute-type", "auto"])
        self.assertEqual(failure.exception.code, 2)

    def test_int8_mode_is_forwarded_exactly(self):
        args = smoke.parse_args(["model", "upstream", "fixture", "--compute-type", "int8_float32"])
        ctor = Mock(return_value=SimpleNamespace(compute_type="int8_float32"))
        with patch.object(smoke.ctranslate2.models, "Whisper", ctor):
            smoke.open_whisper(args.bundle, args.compute_type)
        ctor.assert_called_once_with("model", device="cpu", compute_type="int8_float32", intra_threads=4)

    def test_int8_fallback_to_fp32_is_rejected(self):
        ctor = Mock(return_value=SimpleNamespace(compute_type="float32"))
        with patch.object(smoke.ctranslate2.models, "Whisper", ctor):
            with self.assertRaisesRegex(RuntimeError, "effective compute type float32"):
                smoke.open_whisper("model", "int8_float32")

if __name__ == "__main__":
    unittest.main()
