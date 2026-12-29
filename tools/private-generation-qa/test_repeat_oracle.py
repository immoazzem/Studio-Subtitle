"""Negative controls for the independent device readback; no generated models."""
import unittest
from repeat_journey import Stat,check_report,decode_stats,accepted_binding,side_context
class Oracle(unittest.TestCase):
    def test_actual_allocation_not_apparent_size(self):
        one=decode_stats("81a4:45:33:57391:120:1",["a"])
        self.assertEqual((one["a"].size,one["a"].allocated),(57391,61440))
        with self.assertRaises(AssertionError):decode_stats("81a4:45:33:12:8:1\n81a4:45:33:12:8:1",["a","b"])
        with self.assertRaises(AssertionError):decode_stats("a1ff:45:34:12:8:1",["symlink"])
    def test_quota_must_count_both_copies_plus_retained_physical_blocks(self):
        a={"old":Stat(0o100400,45,33,24607,28672,1)}
        need=(32<<20)+(64<<10)+28672+61440
        s=f"217 0 LOW 2 28672 {need} {need+28672} {need+1000} 4096 28672 -\n".encode()
        check_report(s,"217",0,a,a)
        for cut in (s.replace(b"28672",b"24607"),s.replace(str(need+28672).encode(),str(need+28671).encode()),s.replace(b"217 0",b"218 0")):
            with self.assertRaises(AssertionError):check_report(cut,"217",0,a,a)
    def test_context_changes_when_retained_parent_issuance_or_original_job_changes(self):
        old=accepted_binding("a",b"ref\n",b"registered\n",b"issued\n",b"retired\n")
        fresh=accepted_binding("a",b"ref\n",b"registered\n",b"not-issued\n",b"retired\n")
        self.assertNotEqual(old,fresh)
        self.assertNotEqual(side_context("a",2,old),side_context("b",2,old))
        self.assertNotEqual(side_context("a",2,old),side_context("a",2,fresh))
if __name__=="__main__":unittest.main(verbosity=2)
