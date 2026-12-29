"""Actual held Linux read FD across cooperative pointer publication; independent oracle."""
import select
import subprocess
import tempfile
from pathlib import Path
import unittest
from test_generation import HERE, OLD, BODY, JOB, OTHER, sha, compiler, GenerationTest, host_probe

class ActiveReaderTest(GenerationTest):
    @classmethod
    def setUpClass(cls):
        cls.out=tempfile.TemporaryDirectory();cls.probe=host_probe(cls.out.name)
        subprocess.run([*compiler(),"-source","17","-target","17","-Xlint:-options","-d",cls.out.name,
                       *map(lambda n:str(HERE/n),["PrivateGenerations.java","HostAuthority.java","GenerationHost.java","LegacyInput.java","LegacyHost.java","ActiveReaderHost.java"])],check=True)
    def cmd_reader(self,mode="normal",job=JOB):
        return ["java","-XX:-UsePerfData","-Dstudio.qa.creation.probe="+self.probe,"--add-opens=java.base/sun.nio.ch=ALL-UNNAMED","--add-opens=java.base/java.io=ALL-UNNAMED","-cp",self.out.name,"com.studiosubtitle.ActiveReaderHost",str(self.root),job,mode]
    def identity_body(self,body):
        for file in self.store.glob("g-*.bin"):
            if file.read_bytes()==body:
                s=file.stat();return s.st_dev,s.st_ino
        raise AssertionError("missing expected body")
    def expected(self,body):
        dev,ino=self.identity_body(body)
        return [f"OPEN {dev} {ino} {sha(body[:8193])}",f"FINISH {dev} {ino} {sha(body[8193:])} {sha(body)}"]
    def read(self,body=None,mode="normal",job=JOB):
        r=subprocess.run(self.cmd_reader(mode,job),capture_output=True,text=True,timeout=10)
        self.assertEqual(r.returncode,0 if body is not None else 9,(r.stdout,r.stderr))
        if body is None:self.assertTrue(r.stdout.startswith("HOLD "),r.stdout)
        else:self.assertEqual(r.stdout.splitlines(),self.expected(body))
        return r
    def held_reader(self,body):
        p=subprocess.Popen(self.cmd_reader("hold"),stdin=subprocess.PIPE,stdout=subprocess.PIPE,stderr=subprocess.PIPE,text=True)
        def finish():
            if p.poll() is None:p.kill()
            p.communicate(timeout=5)
        self.addCleanup(finish)
        self.assertTrue(select.select([p.stdout],[],[],10)[0],"no real reader boundary")
        line=p.stdout.readline().strip();self.assertEqual(line,self.expected(body)[0]);print(line,flush=True)
        return p
    def finish_reader(self,p,body):
        out,err=p.communicate("q",timeout=10)
        self.assertEqual((p.returncode,err,out.strip()),(0,"",self.expected(body)[1]));print(out.strip(),flush=True)
    def test_old_first_close_new_while_old_live(self):
        self.runop("base");old=self.held_reader(OLD);before=self.snap()
        self.runop("publish");new=self.held_reader(BODY);self.runop("settle")
        self.finish_reader(new,BODY);self.finish_reader(old,OLD)
        self.read(BODY)
        for name,n in before.items():
            if name.startswith("g-"):self.assertEqual(self.snap()[name],n)
        self.assertEqual((self.root/"legacy").read_bytes(),OLD)
    def test_old_first_close_old_while_new_live(self):
        self.runop("base");old=self.held_reader(OLD)
        p=self.waiting("stage");self.read();self.kill(p)
        self.read(OLD);before=self.snap()
        self.runop("publish");new=self.held_reader(BODY)
        self.finish_reader(old,OLD);self.runop("settle");self.finish_reader(new,BODY);self.read(BODY)
        for name,n in before.items():
            if name.startswith("g-"):self.assertEqual(self.snap()[name],n)
    def test_missing_unknown_foreign_and_inactive_pointer_never_fallback(self):
        self.read();self.runop("base");self.read(OLD)
        decoy=self.store/"unclaimed";decoy.write_bytes(BODY);before=self.snap();self.read();self.assertEqual(before,self.snap());decoy.unlink()
        p=self.waiting("stage");self.kill(p);before=self.snap();self.read(job=OTHER);self.assertEqual(before,self.snap());self.read(OLD)
        self.runop("publish");self.read(BODY)
        ptr=self.store/"active";ptr.chmod(0o600);ptr.write_bytes(b"PG-ACTIVE-1\ninvalid\n");ptr.chmod(0o400)
        before=self.snap();self.read();self.assertEqual(before,self.snap())
    def test_both_bad_bodies_rejected_without_fallback(self):
        import shutil
        for body in (BODY,OLD):
            with self.subTest(original=sha(body)):
                if self.store.exists():shutil.rmtree(self.store) # generated private fixture only
                self.runop("base");self.runop("publish");self.read(BODY)
                path=next(p for p in self.store.glob("g-*.bin") if p.read_bytes()==body)
                path.chmod(0o600);path.write_bytes(b"X"*len(body));path.chmod(0o400)
                before=self.snap();self.read();self.assertEqual(before,self.snap())
                path.chmod(0o600);path.write_bytes(body);path.chmod(0o400)
                # Restoring the bytes does not restore the original creation stamp.
                before=self.snap();self.read();self.assertEqual(before,self.snap())
    def test_post_acquire_unknown_inventory_closes_real_descriptor(self):
        self.runop("base");before=self.snap();r=self.read(mode="decoy");self.assertIn("unregistered private inventory",r.stdout)
        self.assertIn("unknown",self.snap());(self.store/"unknown").unlink();self.assertEqual(before,self.snap())
        self.read(OLD)

if __name__=="__main__":
    # Run only new read tests; superclass tests remain in the predecessor's host gate.
    suite=unittest.TestSuite(ActiveReaderTest(name) for name in unittest.defaultTestLoader.getTestCaseNames(ActiveReaderTest) if name in ActiveReaderTest.__dict__)
    success=unittest.TextTestRunner(verbosity=2).run(suite).wasSuccessful();raise SystemExit(0 if success else 1)
