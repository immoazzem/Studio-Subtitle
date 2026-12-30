"""Actual host descriptor + cross-process POSIX writer-lock regressions."""
import subprocess,sys,unittest
from pathlib import Path
HERE=Path(__file__).resolve().parent
ROOT=HERE.parents[1]
sys.path.insert(0,str(ROOT/"tools/rolling-ownership-qa"))
from test_banks import Banks,compiler
class LeaseTests(Banks):
    @classmethod
    def setUpClass(cls):
        super().setUpClass()
        subprocess.run([*compiler(),"-source","17","-target","17","-Xlint:all,-options,-try","-Werror","-cp",cls.classes.name,
            "-d",cls.classes.name,str(HERE/"NativeLeaseHost.java")],check=True)
    def cmd(self,op,*a):
        if op in ("read-release","must-not-open","wrong-file","close-error","active"):
            return ["java","-XX:-UsePerfData","-cp",self.classes.name,"com.studiosubtitle.NativeLeaseHost",str(self.r),self.probe,op,*map(str,a)]
        return super().cmd(op,*a)
    def test_native_descriptor_active_refuses_writer_and_wrong_token_then_releases(self):
        t=self.call("fresh");p=self.blocked("active",t,0)
        self.assertIn("busy",self.held("next",t,1))
        before=self.stable()
        p.stdin.write("x");p.stdin.flush();out,err=p.communicate(timeout=20)
        self.assertEqual(p.returncode,0,(out,err));self.assertIn("RELEASED",out);self.assertEqual(before,self.stable())
        self.assertNotEqual(t,self.call("next",t,1))
    def test_native_descriptor_wrong_file_same_contents_refused(self):
        t=self.call("fresh")
        self.assertIn("descriptor",self.held("wrong-file",t,0))
        self.assertEqual(t,self.call("inspect"))
    def test_native_descriptor_pin_checked_before_opener(self):
        t=self.call("fresh")
        self.assertIn("pin",self.held("must-not-open",t,1))
    def test_native_descriptor_stale_ticket_checked_before_opener(self):
        t=self.call("fresh");current=self.call("next",t,1)
        self.assertIn("stale",self.held("must-not-open",t,1))
        self.assertEqual(current,self.call("inspect"))
    def test_native_descriptor_unused_can_release(self):
        t=self.call("fresh");before=self.stable()
        self.assertEqual("RELEASED",self.call("read-release",t,0));self.assertEqual(before,self.stable())
    def test_native_descriptor_process_kill_releases_guard_without_repair(self):
        t=self.call("fresh");p=self.blocked("active",t,0);before=self.stable()
        p.kill();self.assertEqual(p.wait(5),-9)
        self.assertEqual(t,self.call("inspect"));self.assertEqual(before,self.stable())
        self.assertNotEqual(t,self.call("next",t,1))
    def test_native_descriptor_close_failure_retains_guard_until_process_death(self):
        t=self.call("fresh");p=self.blocked("close-error",t,0)
        self.assertIn("busy",self.held("next",t,1));before=self.stable()
        p.kill();self.assertEqual(p.wait(5),-9)
        self.assertEqual(t,self.call("inspect"));self.assertEqual(before,self.stable())
        self.assertNotEqual(t,self.call("next",t,1))
if __name__=="__main__":
    suite=unittest.TestSuite(LeaseTests(n) for n in unittest.defaultTestLoader.getTestCaseNames(LeaseTests) if n.startswith("test_native_descriptor_"))
    sys.exit(not unittest.TextTestRunner(verbosity=2).run(suite).wasSuccessful())
