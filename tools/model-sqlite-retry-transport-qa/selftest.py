"""Real child processes and pipes. No emulator or model is implied by these checks."""
import hashlib, io, sys, unittest
from stream_status import observe

class RetryStreamTests(unittest.TestCase):
    def run_stream(self, script, ref=b"abcd", timeout=3):
        return observe([sys.executable, "-I", "-c", "import os,time;"+script],
                       io.BytesIO(ref), len(ref), hashlib.sha256(ref).hexdigest(), timeout)
    def test_exact_bytes(self):
        r=self.run_stream("os.write(1,b'ab');os.write(1,b'cd')")
        self.assertEqual([],r["errors"])
        self.assertEqual((4,4,0,0),(r["received"],r["equal_prefix"],r["rc"],r["stderr_bytes"]))
    def test_original_not_trusted_from_device(self):
        r=self.run_stream("os.write(1,b'abXd')")
        self.assertIn("source mismatch",r["errors"])
        self.assertEqual((4,2,2),(r["received"],r["equal_prefix"],r["first_diff"]))
    def test_truncated_but_matching_prefix(self):
        r=self.run_stream("os.write(1,b'ab')")
        self.assertIn("short or excess output",r["errors"])
        self.assertEqual((2,2,None),(r["received"],r["equal_prefix"],r["first_diff"]))
    def test_extra_output(self):
        r=self.run_stream("os.write(1,b'abcde')")
        self.assertIn("short or excess output",r["errors"])
        self.assertEqual((5,4,4),(r["received"],r["equal_prefix"],r["first_diff"]))
    def test_complete_bytes_nonzero_status(self):
        r=self.run_stream("os.write(1,b'abcd');os._exit(47)")
        self.assertIn("reader status",r["errors"])
        self.assertEqual((4,47),(r["equal_prefix"],r["rc"]))
    def test_whitespace_stderr_is_not_silence(self):
        r=self.run_stream(r"os.write(1,b'abcd');os.write(2,b' \x0a')")
        self.assertIn("reader stderr",r["errors"])
        self.assertEqual(2,r["stderr_bytes"])
    def test_offline_short_cannot_pass(self):
        r=self.run_stream("os.write(1,b'ab');os.write(2,b'offline');os._exit(255)")
        self.assertTrue({"short or excess output","reader status","reader stderr","digest"} <= set(r["errors"]))
        self.assertEqual((2,255),(r["equal_prefix"],r["rc"]))
    def test_silent_child_timeout(self):
        r=self.run_stream("os.write(1,b'ab');time.sleep(2)",timeout=.3)
        self.assertIn("reader timeout",r["errors"])
        self.assertNotEqual(0,r["rc"])
    def test_cross_buffer_error_offset(self):
        ref=b'a'*(65536+19)
        r=self.run_stream("os.write(1,b'a'*65536+b'X'+b'a'*18)",ref)
        self.assertEqual((65536,65536),(r["equal_prefix"],r["first_diff"]))
        self.assertIn("source mismatch",r["errors"])
    def test_source_tail_cannot_pass(self):
        r=observe([sys.executable,"-I","-c","import os;os.write(1,b'abcd')"],io.BytesIO(b"abcd!"),
                  4,hashlib.sha256(b"abcd").hexdigest(),3)
        self.assertIn("source not exhausted",r["errors"])
    def test_short_reference_is_not_a_match(self):
        r=observe([sys.executable,"-I","-c","import os;os.write(1,b'abcd')"],io.BytesIO(b"ab"),
                  4,hashlib.sha256(b"abcd").hexdigest(),3)
        self.assertIn("source mismatch",r["errors"])
        self.assertEqual(2,r["first_diff"])

from copy import deepcopy
from monitor import stable
class LivenessTests(unittest.TestCase):
    def setUp(self):
        self.a=dict(total="1234 kB",available="555 kB",launcher_exit=None,
                    emulator=[dict(comm="qemu-system-x86",state="S",pid=77,start_ticks="900",rss="200 kB")],
                    adb=dict(rc=0,out="device",stderr_bytes=0))
        self.b=deepcopy(self.a)
    def test_live_same(self):
        self.assertTrue(stable(self.a,self.b))
    def test_pid_reuse(self):
        self.b["emulator"][0]["start_ticks"]="901"
        self.assertFalse(stable(self.a,self.b))
    def test_dead_qemu_not_substituted_by_matching_launcher(self):
        launcher=dict(comm="emulator",state="S",pid=33,start_ticks="400",rss="12 kB")
        self.a["emulator"].append(launcher);self.b["emulator"].append(launcher)
        self.b["emulator"][0]["state"]="Z"
        self.assertFalse(stable(self.a,self.b))
    def test_adb_gone_although_qemu_live(self):
        self.b["adb"]=dict(rc=1,out="",stderr_bytes=15)
        self.assertFalse(stable(self.a,self.b))
    def test_launcher_termination_and_missing_measurements(self):
        self.b["launcher_exit"]="rc=137"
        self.assertFalse(stable(self.a,self.b))
        self.b["launcher_exit"]=None;self.b["available"]=None
        self.assertFalse(stable(self.a,self.b))

if __name__=="__main__":
    unittest.main()
