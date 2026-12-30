"""Subprocess and filesystem boundary contract; never reads an install or real model."""
import hashlib, os, select, subprocess, tempfile, unittest, sys
from pathlib import Path
HERE=Path(__file__).resolve().parent
ROOT=HERE.parents[1]
sys.path.insert(0,str(ROOT/"tools/private-generation-qa"))
from test_generation import compiler, host_probe
def body(n):
    # Epochs 1 and 3 deliberately have identical content and length.
    k=1 if n in (1,3) else n%4
    return bytes((i*31+k*19+(i>>9)*7)%256 for i in range([24607,57391,98333,48129][k]))
def snap(p):
    if p.is_dir():return {x.name:snap(x) for x in p.iterdir()}
    s=p.lstat();return (s.st_ino,s.st_mode,s.st_mtime_ns,s.st_ctime_ns,s.st_blocks,p.read_bytes())
class Banks(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.classes=tempfile.TemporaryDirectory();cls.probe=host_probe(cls.classes.name)
        if (ROOT/"core/rolling-ownership/RollingBanks.java").exists():
            subprocess.run([*compiler(),"-source","17","-target","17","-Xlint:all,-options,-try","-Werror","-d",cls.classes.name,
                str(ROOT/"core/rolling-ownership/RollingBanks.java"),str(HERE/"BankCli.java")],check=True)
    @classmethod
    def tearDownClass(cls): cls.classes.cleanup()
    def setUp(self):
        self.tmp=tempfile.TemporaryDirectory(dir=ROOT,prefix=".qa-epoch-");self.addCleanup(self.tmp.cleanup);self.r=Path(self.tmp.name)
        import sqlite3
        with sqlite3.connect(self.r/"terminal.sqlite") as db:
            db.execute("create table terminal(n integer primary key, payload blob)");db.execute("insert into terminal values(1,?)",(body(0),))
        (self.r/"original").write_bytes(body(0));(self.r/"legacy").write_bytes(b"separately owned");self.fixed=self.originals()
        self.d=self.r/"studio-epoch-banks";self.seal=self.r/"studio-epoch-enrollment"
    def originals(self):return [snap(self.r/n) for n in ("terminal.sqlite","original","legacy")]
    def cmd(self,op,*a):return ["java","-XX:-UsePerfData","-cp",self.classes.name,"com.studiosubtitle.BankCli",str(self.r),self.probe,op,*map(str,a)]
    def call(self,op,*a,ok=True):
        p=subprocess.run(self.cmd(op,*a),text=True,capture_output=True,timeout=20)
        self.assertEqual(p.returncode,0 if ok else 9,(op,p.stdout,p.stderr));return p.stdout.strip()
    def blocked(self,op,*a):
        p=subprocess.Popen(self.cmd(op,*a),stdin=subprocess.PIPE,stdout=subprocess.PIPE,stderr=subprocess.PIPE,text=True)
        def end():
            if p.poll() is None:p.kill()
            p.communicate(timeout=10)
        self.addCleanup(end);self.assertTrue(select.select([p.stdout],[],[],15)[0]);self.assertEqual(p.stdout.readline().strip(),"BARRIER");return p
    def stable(self):return (snap(self.d),snap(self.seal),self.originals())
    def held(self,op,*args):
        before=self.stable();result=self.call(op,*args,ok=False);self.assertEqual(before,self.stable());return result
    def test_each_epoch_reuses_only_one_owned_bank_and_seven_inodes_remain_constant(self):
        if not (ROOT/"core/rolling-ownership/RollingBanks.java").exists():
            # Prior grammar cannot advance its two issued pins to an arbitrary next pin.
            sys.path.insert(0,str(ROOT/"tools/private-generation-qa"))
            from test_slot_lineage import SlotTests
            SlotTests.setUpClass();self.addCleanup(SlotTests.tearDownClass)
            old=SlotTests("test_two_new_actives_in_one_slot_do_not_retain_every_historical_body");old.setUp();self.addCleanup(old.doCleanups)
            old.action("first");old.action("third");old.action("retire")
            self.assertNotIn("no new rolling transition",old.action("third",ok=False),"prior slot has no general rollover")
            return
        active=self.call("fresh");self.assertEqual(self.call("read"),"0 "+hashlib.sha256(body(0)).hexdigest())
        names={"bank0","bank1","page0","page1","readers","intent","permit"};files=lambda:{x.name:x.stat().st_ino for x in self.d.iterdir()}
        ids=files();self.assertEqual(set(ids),names);anchor=snap(self.seal);peak=0
        history=[]
        for n in range(1,13):
            sel=(n-1)%2;before=snap(self.d/f"bank{sel}");old=active
            active=self.call("next",old,n);history.append(old)
            self.assertNotEqual(active,old);self.assertEqual(self.d.joinpath(f"bank{n%2}").read_bytes(),body(n))
            self.assertEqual(snap(self.d/f"bank{sel}"),before);self.assertEqual(self.call("read"),f"{n} "+hashlib.sha256(body(n)).hexdigest())
            self.assertEqual(self.call("inspect"),active);self.assertEqual(ids,files());self.assertEqual(anchor,snap(self.seal))
            logical=sum(x.stat().st_size for x in self.d.iterdir());self.assertLessEqual(logical,2*98333+4*512);peak=max(peak,logical)
            if n>1:self.held("next",history[n-2],n+1)
        self.assertEqual(self.originals(),self.fixed);print("LINUX_BANKS epochs=12 permanent_entries=7 peak_logical_inside="+str(peak),flush=True)
    def test_separate_reader_blocks_writer_and_close_does_not_reclaim(self):
        t=self.call("fresh");p=self.blocked("reader");self.assertIn("busy",self.held("next",t,1))
        before=self.stable();p.stdin.write("x");p.stdin.flush();out,err=p.communicate(timeout=15);self.assertEqual(p.returncode,0,(out,err))
        self.assertEqual(before,self.stable());self.assertNotEqual(t,self.call("next",t,1))
    def test_same_content_ticket_is_not_an_epoch_even_after_bank_reuse(self):
        t=self.call("fresh");one=self.call("next",t,1);two=self.call("next",one,2);three=self.call("next",two,3)
        self.assertNotEqual(one,three);self.assertIn("stale",self.held("next",one,4));self.assertEqual(self.call("inspect"),three)
    def test_incomplete_input_and_mismatched_pin_refuse_before_changing_inactive(self):
        t=self.call("fresh");t=self.call("next",t,1)
        for op in ("short","long","wrong","overlimit"):self.held(op,t,2)
    def test_kill_during_reuse_preserves_selected_and_holds_on_two_cold_reopens(self):
        t=self.call("fresh");t=self.call("next",t,1);old=snap(self.d/"bank1");p=self.blocked("partial",t,2)
        p.kill();self.assertEqual(p.wait(5),-9);self.assertNotEqual((self.d/"bank0").read_bytes(),body(0))
        for n in ("intent","permit"):
            self.assertTrue((self.d/n).is_file(), f"missing durable {n} before overwrite")
            self.assertGreater((self.d/n).stat().st_size,0)
            self.assertLessEqual((self.d/n).stat().st_size,512)
        self.assertEqual(snap(self.d/"bank1"),old);self.assertEqual(self.originals(),self.fixed)
        for _ in range(2): self.held("inspect");self.held("next",t,2)
    def test_kill_after_durable_commit_does_not_advance_again_on_two_cold_reopens(self):
        t=self.call("fresh");p=self.blocked("committed",t,1);p.kill();self.assertEqual(p.wait(5),-9)
        s=self.stable()
        for _ in range(2): self.assertEqual(self.call("read"),"1 "+hashlib.sha256(body(1)).hexdigest());self.assertEqual(s,self.stable())
        self.held("next",t,2)
    def test_unknown_or_missing_files_and_copied_registration_are_never_adopted(self):
        t=self.call("fresh");extra=self.d/"unrecognized";extra.write_bytes(b"leave me")
        self.held("inspect");self.held("next",t,1);self.held("fresh");extra.unlink()
        moved=self.r/"old-anchor";self.seal.rename(moved);self.seal.write_bytes(moved.read_bytes());self.seal.chmod(0o400)
        self.held("inspect");self.held("next",t,1);self.held("fresh")
    def test_old_pair_replay_in_place_and_equal_byte_replacement_do_not_authorize(self):
        t=self.call("fresh");one=self.call("next",t,1);old={x.name:x.read_bytes() for x in self.d.iterdir() if x.name!="readers"}
        two=self.call("next",one,2);three=self.call("next",two,3)
        for name,b in old.items():(self.d/name).write_bytes(b)
        self.held("inspect");self.held("next",one,2);self.held("next",three,4)
    def test_equal_bytes_new_inode_and_changed_original_hold(self):
        t=self.call("fresh");t=self.call("next",t,1);target=self.d/"bank0";old=self.r/"saved-inode"
        target.rename(old);target.write_bytes(old.read_bytes());target.chmod(0o600)
        self.held("inspect");self.held("next",t,2)
    def test_foreign_caller_origin_and_unsupported_identity_leave_every_byte(self):
        t=self.call("fresh");self.held("foreign",t,1);self.held("unsupported",t,1)
    def test_missing_page_does_not_trigger_enrollment_or_recovery(self):
        t=self.call("fresh");(self.d/"page1").rename(self.r/"held-page")
        for op,args in (("inspect",()),("fresh",()),("next",(t,1))):self.held(op,*args)
if __name__=="__main__":unittest.main(verbosity=2)
