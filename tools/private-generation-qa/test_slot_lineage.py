"""Two new active publications in one slot, without copying any former active body."""
import hashlib, os, select, subprocess, unittest
from test_repeat import RepeatControls, CASES, body, side, snapshot
from test_generation import HERE, JOB, MAX, compiler
class SlotTests(RepeatControls):
    @classmethod
    def setUpClass(cls):
        super().setUpClass()
        if (HERE/"SlotHost.java").is_file():
            subprocess.run([*compiler(),"-source","17","-target","17","-Xlint:all,-options,-try","-Werror","-cp",cls.out.name,"-d",cls.out.name,*[str(HERE/n) for n in ("SlotSeed.java","SlotLineage.java","SlotHost.java")]],check=True)
    def setUp(self):
        super().setUp()
        if (HERE/"SlotHost.java").is_file():
            self.runop("base");self.action("seed-original")
            for op in ("publish","settle","retire"): self.runop(op)
        else:self.first()
        self.roll=self.root/"studio-slot-qa-v1"
        self.firstseal=self.root/"studio-slot-qa-first"
        self.switch=self.root/"studio-slot-qa-switch"
    def rollcmd(self,op,mode="",cap=MAX):
        c=self.repcmd(op,3,cap,mode)
        return c[:c.index("com.studiosubtitle.RepeatHost")]+["com.studiosubtitle.SlotHost",str(self.root),JOB,op,mode,str(cap)]
    def action(self,op,mode="",cap=MAX,ok=True):
        r=subprocess.run(self.rollcmd(op,mode,cap),text=True,capture_output=True,timeout=45)
        self.assertEqual(r.returncode,0 if ok else 9,(op,r.stdout,r.stderr))
        return r.stdout.strip()
    def bound(self):
        r=self.action("quote")
        self.assertRegex(r,r"^QUOTE \d+$")
        return int(r.split()[1])
    def contents(self):
        return sorted((p.stat().st_size,hashlib.sha256(p.read_bytes()).hexdigest(),p.stat().st_ino) for p in self.roll.glob("g-*.bin"))
    def snapall(self):
        return [snapshot(p) for p in (self.roll,self.firstseal,self.switch,self.store,self.root/"legacy",self.root/"external.owner",self.root/"terminal.proof",self.root/"studio-slot-qa-origin")]
    def block(self,op,mode,token):
        p=subprocess.Popen(self.rollcmd(op,mode),stdin=subprocess.PIPE,stdout=subprocess.PIPE,stderr=subprocess.PIPE,text=True)
        def close():
            if p.poll() is None:p.kill()
            p.communicate(timeout=5)
        self.addCleanup(close)
        self.assertTrue(select.select([p.stdout],[],[],35)[0],token)
        self.assertEqual(p.stdout.readline().strip(),token+" "+str(p.pid))
        return p
    def test_two_new_actives_in_one_slot_do_not_retain_every_historical_body(self):
        orig=self.snapall()[3:]
        if not (HERE/"SlotHost.java").exists():
            for n in (2,3):self.rep("publish",n);self.rep("retire",n)
            actual=sorted(p.stat().st_size for n in (2,3) for p in side(self.root,n).glob("g-*.bin"))
            self.assertEqual(actual,[98333],"baseline retains every prior active across separate histories")
            return
        cap=self.bound()
        self.assertIn("slot capacity hold",self.action("first",cap=cap-1,ok=False))
        self.assertFalse(self.roll.exists())
        self.action("first",cap=cap)
        two=self.contents();self.assertEqual([(s,h) for s,h,i in two],[CASES[2]])
        self.action("third",cap=cap)
        peak=self.contents();self.assertEqual(peak[0],two[0]);self.assertEqual(peak[1][:2],CASES[3])
        self.assertIn("SETTLED",self.action("inspect"));self.action("retire",cap=cap)
        self.assertEqual(self.contents(),peak[1:]);self.assertIn("RETIRED",self.action("inspect"))
        self.assertEqual(orig,self.snapall()[3:]);self.assertFalse(side(self.root,2).exists());self.assertFalse(side(self.root,3).exists())
        s=self.snapall();self.action("first",ok=False);self.action("third",ok=False);self.assertEqual(s,self.snapall())
    def test_separate_old_reader_blocks_retirement_until_descriptor_is_closed(self):
        self.action("first");p=self.block("reader","hold","HOLDING_2")
        self.action("third");s=self.snapall()
        self.assertIn("live generation reader",self.action("retire",ok=False));self.assertEqual(s,self.snapall())
        p.stdin.write("n");p.stdin.flush();out,err=p.communicate(timeout=20)
        self.assertEqual(p.returncode,0,(out,err));self.assertIn(CASES[2][1],out)
        self.action("retire");self.assertEqual([x[:2] for x in self.contents()],[CASES[3]])
    def test_kill_before_switch_and_after_retirement_intent_never_cold_advance(self):
        self.action("first")
        for op,where,state in (("third","STAGED","STAGED"),("third","COMMITTED","COMMITTED"),("retire","RETIRE_INTENT","RETIRE_INTENT"),("retire","RETIRE_UNLINKED","RETIRE_UNLINKED")):
            if op=="retire" and where=="RETIRE_INTENT":self.action("settle")
            p=self.block(op,where,where);self.kill(p)
            s=self.snapall()
            for _ in range(2):
                self.assertEqual(self.action("inspect"),state);self.assertEqual(s,self.snapall())
        self.action("retire");self.assertEqual(self.action("inspect"),"RETIRED")
    def test_replacement_equal_bytes_does_not_authorize_retiring_or_reading(self):
        self.action("first");self.action("third")
        old=(self.roll/"base.owner").read_text().splitlines()[1].split()[0]
        for target in (self.firstseal,self.switch,self.root/"studio-slot-qa-origin",self.roll/"active",self.roll/"settled",self.roll/"retire.issuance",self.roll/"base.owner",self.roll/"base.creation",self.root/"legacy",self.roll/("g-"+old+".bin")):
            with self.subTest(target=target.name):
                keep=self.root/"saved-synthetic";target.rename(keep)
                target.write_bytes(keep.read_bytes());target.chmod(keep.stat().st_mode&0o777)
                s=self.snapall();self.action("retire",ok=False);self.action("read",ok=False);self.assertEqual(s,self.snapall())
                target.unlink();keep.rename(target)
                # Renaming a registered payload/legacy object can legitimately invalidate its ctime.
                if target.name.startswith("g-"):break
    def test_equal_legacy_replacement_before_first_enrollment_is_not_registered(self):
        legacy=self.root/"legacy";keep=self.root/"saved-origin";legacy.rename(keep);legacy.write_bytes(keep.read_bytes())
        before=self.snapall();self.action("first",ok=False);self.assertEqual(before,self.snapall())
        self.assertFalse(self.roll.exists())
    def test_missing_unknown_or_unsupported_incomplete_slot_stays_untouched(self):
        self.assertIn("HOLD",self.action("first","unsupported",ok=False));self.assertFalse(self.roll.exists())
        self.assertIn("HOLD",self.action("first","low",ok=False));self.assertFalse(self.roll.exists())
        self.roll.mkdir();(self.roll/"unknown").write_bytes(b"synthetic unrelated fixture")
        s=self.snapall()
        for op in ("inspect","first","third","retire"):self.action(op,ok=False);self.assertEqual(s,self.snapall())
    def test_unsupported_storage_or_low_space_after_issuance_cannot_retire(self):
        self.action("first");self.action("third");s=self.snapall()
        for mode in ("unsupported","low","unqualified"):
            self.action("retire",mode,ok=False);self.assertEqual(s,self.snapall())
    def test_unsealed_stage_and_missing_root_issuance_are_never_adopted(self):
        self.action("first");p=self.block("third","STAGED","STAGED");self.kill(p)
        self.switch.rename(self.root/"saved-switch");s=self.snapall()
        for op in ("inspect","read","third","retire"):self.action(op,ok=False);self.assertEqual(s,self.snapall())
    def test_occupied_extra_namespace_and_incomplete_enrolment_refuse(self):
        extra=self.root/"studio-slot-qa-unregistered";extra.write_text("not authority")
        self.action("first",ok=False);self.assertFalse(self.roll.exists());extra.unlink()
        self.action("first");self.firstseal.rename(self.root/"saved-first");s=self.snapall()
        for op in ("first","third","retire","inspect","read"):self.action(op,ok=False);self.assertEqual(s,self.snapall())
if __name__=="__main__":
    import sys
    ns=[n for n in unittest.defaultTestLoader.getTestCaseNames(SlotTests) if n in SlotTests.__dict__]
    if sys.argv[1:]:ns=[n for n in ns if n in sys.argv[1:]]
    result=unittest.TextTestRunner(verbosity=2).run(unittest.TestSuite(SlotTests(n) for n in ns))
    raise SystemExit(not result.wasSuccessful())
