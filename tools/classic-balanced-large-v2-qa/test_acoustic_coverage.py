"""Observable acceptance contracts for the isolated matched-transcript QA metric."""
import unittest
from acoustic_coverage import cut_scores, cer, normalize

class CoverageContract(unittest.TestCase):
    def setUp(self):
        self.refs = [(0.,8.,"星を数えました。",["星","数え"]),
                     (10.,18.,"庭に花が咲きました。",["庭","咲き"])]
    def test_clean_distinct_text_passes(self):
        self.assertTrue(all(x["passed"] for x in cut_scores(self.refs,[(1,7,"星を数えました。"),(11,17,"庭に花が咲きました。")])))
    def test_processing_all_frames_cannot_rescue_a_missing_utterance(self):
        self.assertFalse(cut_scores(self.refs,[(1,7,"星を数えました。")])[-1]["passed"])
    def test_correct_words_at_the_wrong_time_do_not_count(self):
        self.assertFalse(cut_scores(self.refs,[(1,7,"庭に花が咲きました。"),(11,17,"星を数えました。")])[-1]["passed"])
    def test_one_long_untimed_text_block_cannot_pass_all_source_intervals(self):
        self.assertFalse(all(x["passed"] for x in cut_scores(self.refs,[(1,17,"星を数えました。庭に花が咲きました。")])))
    def test_cer_includes_insertions_and_width_is_normalized(self):
        self.assertEqual(normalize("Ａ， B！"),"ab")
        self.assertEqual(cer("あいう","あいえお"),(2,3))
if __name__=="__main__": unittest.main()
