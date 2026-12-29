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
        from repeat_shape_oracle import layout
        d="no_backup/studio-quote-sample-2";a={d:Stat(0o40700,45,1,4096,8192,2)}
        for ino,(k,sz) in enumerate(layout(2).items(),2):
            a[d+"/"+k]=Stat(0o100400,45,ino,sz,4096+4096*((sz+4095)//4096),1)
        charged=sum(s.allocated for s in a.values());self.assertEqual(charged,172032)
        a["old"]=Stat(0o100400,45,33,24607,32768,1)
        retained=charged+32768;need=(32<<20)+charged;q=retained+need
        def report(pre=retained,growth=need,cap=q,free=need+(64<<10),pid=217):
            return f"{pid} 0 LOW 2 {pre} {growth} {cap} {free} 4096 {retained} -\n".encode()
        check_report(report(),"217",0,a,a)
        for bad in [report(pre=retained-1),report(cap=q-1),report(pid=218),report(free=need+(64<<10)-1),
                    report(growth=need-16384,cap=q-16384)]:
            with self.assertRaises(AssertionError):check_report(bad,"217",0,a,a)
        missing=dict(a);del missing[d+"/pointer.next"]
        with self.assertRaises(AssertionError):check_report(report(),"217",0,missing,missing)
    def test_context_changes_when_retained_parent_issuance_or_original_job_changes(self):
        old=accepted_binding("a",b"ref\n",b"registered\n",b"issued\n",b"retired\n")
        fresh=accepted_binding("a",b"ref\n",b"registered\n",b"not-issued\n",b"retired\n")
        self.assertNotEqual(old,fresh)
        self.assertNotEqual(side_context("a",2,old),side_context("b",2,old))
        self.assertNotEqual(side_context("a",2,old),side_context("a",2,fresh))
if __name__=="__main__":unittest.main(verbosity=2)
