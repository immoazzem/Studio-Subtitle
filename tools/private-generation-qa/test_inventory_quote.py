"""Independent fs-block oracle. Only setup creates the two synthetic calibration directories."""
import os,stat,unittest
from test_repeat import RepeatControls,side,snapshot
from repeat_shape_oracle import FLOOR,SHAPE,P,C,SMALL,LOCK,layout
def seed(root):
    for n in (2,3):
        d=root/(SHAPE+str(n));d.mkdir(mode=0o700)
        for k,size in layout(n).items():
            p=d/k
            with p.open("xb") as f:
                f.write((bytes(range(256))*385)[:size]);os.fsync(f.fileno())
            p.chmod(0o600 if k in LOCK else 0o400)
def flat(paths):
    return [f for p in paths if p.exists() for f in (p,*(p.iterdir() if p.is_dir() else ()))]
def cost(paths,surcharge=0):
    xs=flat(paths);assert len({(f.stat().st_dev,f.stat().st_ino) for f in xs})==len(xs)
    return sum(p.stat().st_blocks*512+surcharge for p in xs)
def baseline(paths):
    return [p for p in paths if not p.name.startswith(SHAPE)]
class QuoteControls(RepeatControls):
    def setUp(self):
        super().setUp()
        if not (self.root/(SHAPE+"2")).exists():seed(self.root)
    def all(self):
        return baseline(self.mainpaths())+[self.root/(SHAPE+str(n)) for n in (2,3)]
    def protected(self):
        return [snapshot(p) for p in self.all()]
    def cap(self,n,s):
        return cost(self.all(),s)+FLOOR+cost([self.root/(SHAPE+str(n))],s)
    def test_measured_legacy_shortfall_is_now_a_pre_registration_refusal(self):
        self.first();old_delta=(64<<10)+28672+61440
        self.assertEqual(old_delta,155648);actual=cost([self.root/(SHAPE+"2")],4096)
        self.assertEqual((actual,actual-old_delta),(172032,16384))
        self.assertEqual(221184+FLOOR+actual,33947648)
        self.assertEqual(221184+FLOOR+old_delta,33931264)
        before=self.protected()
        # Charge both pre-existing witness sets separately; compare *only* the projected growth.
        oldcap=cost(self.all(),4096)+FLOOR+old_delta
        r=self.rep("publish",2,oldcap,"trace-cost",ok=False)
        self.assertIn("capacity hold before registration",r.stdout)
        self.assertEqual(before,self.protected());self.assertFalse(side(self.root,2).exists())
    def test_independent_one_byte_short_and_exact_threshold_both_rounds(self):
        self.first()
        for n in (2,3):
            b=self.cap(n,4096);before=self.protected()
            self.rep("publish",n,b-1,"cost",ok=False)
            self.assertFalse(side(self.root,n).exists());self.assertEqual(before,self.protected())
            self.assertIn("SETTLED",self.rep("publish",n,b,"cost").stdout)
            self.rep("retire",n,mode="cost");self.assertIn("RETIRED",self.rep("inspect",n,mode="cost").stdout)
    def test_missing_extra_or_wrong_sized_calibration_never_writes_a_stage(self):
        self.first();d=self.root/(SHAPE+"2")
        p=d/"pointer.next";p.rename(self.root/"hold")
        for phase in range(3):
            if phase==1:(self.root/"hold").rename(p);(d/"extra").write_bytes(b"x")
            if phase==2:(d/"extra").unlink();p.chmod(0o600);p.write_bytes(b"x")
            before=self.protected();self.rep("publish",2,mode="cost",ok=False)
            self.assertEqual(before,self.protected());self.assertFalse(side(self.root,2).exists())
    def test_unrecognized_specimen_namespace_is_not_omitted_from_an_admitted_quote(self):
        self.first();unknown=self.root/(SHAPE+"extra");unknown.mkdir()
        (unknown/"user-bytes").write_bytes(b"synthetic outside-scope bytes");saved=snapshot(unknown)
        before=self.protected();result=self.rep("publish",2,ok=False)
        self.assertIn("unknown quote specimen namespace",result.stdout)
        self.assertFalse(side(self.root,2).exists());self.assertEqual(before,self.protected())
        self.assertEqual(snapshot(unknown),saved)
    def test_unsupported_magic_unit_inconsistent_sparse_or_overflow_refuse_before_creation(self):
        self.first()
        for mode in ("foreign-fs","other-unit","foreign-dev","inconsistent-charge","sparse-charge","allocation-overflow","logical-overflow"):
            with self.subTest(mode=mode):
                before=self.protected();refused=self.rep("publish",2,mode=mode,ok=False)
                if "overflow" in mode:self.assertIn("CHECKED_ARITHMETIC",refused.stdout)
                self.assertFalse(side(self.root,2).exists());self.assertEqual(before,self.protected())
    def test_changing_free_before_creation_or_after_staging_has_distinct_owned_state(self):
        self.first();before=self.protected()
        r=self.rep("publish",2,mode="free-before-create",ok=False)
        self.assertFalse(side(self.root,2).exists());self.assertEqual(before,self.protected())
        self.assertIn("capacity hold before registration",r.stdout)
        r=self.rep("publish",2,mode="free-at-tail",ok=False)
        self.assertIn("capacity changed",r.stdout)
        s=side(self.root,2);self.assertTrue((s/"pointer.next").is_file())
        self.assertEqual((s/"active").read_bytes().splitlines()[1],(s/"base.owner").read_bytes().splitlines()[1])
        self.assertNotEqual((s/"active").read_bytes(),(s/"pointer.next").read_bytes())
        prior=snapshot(s);self.rep("publish",2,mode="cost",ok=False);self.assertEqual(prior,snapshot(s))
        self.assertEqual(before,[snapshot(p) if p!=s else None for p in self.all()])
    def test_real_usable_threshold_is_separate_from_selected_quota(self):
        self.first();q=self.cap(2,4096);b=FLOOR+cost([self.root/(SHAPE+"2")],4096)+(64<<10)
        self.rep("publish",2,q,"available-"+str(b-1),ok=False);self.assertFalse(side(self.root,2).exists())
        self.assertIn("SETTLED",self.rep("publish",2,q,"available-"+str(b)).stdout)
    def test_outer_admission_remains_exclusive_at_real_staged_tail(self):
        import select,subprocess
        self.first();s=side(self.root,2);quota=self.cap(2,0)
        p=subprocess.Popen(self.repcmd("publish",2,quota,"hold-stage"),text=True,stdin=subprocess.PIPE,
                           stdout=subprocess.PIPE,stderr=subprocess.PIPE)
        try:
            self.assertTrue(select.select([p.stdout],[],[],15)[0])
            self.assertEqual(p.stdout.readline().strip(),"STAGED "+str(p.pid))
            before=self.protected();self.assertTrue((s/"pointer.next").is_file())
            for op in ("publish","retire"):
                r=self.rep(op,2,ok=False);self.assertIn("external admission busy",r.stdout)
                self.assertEqual(before,self.protected())
            out,err=p.communicate("G",timeout=15);self.assertEqual(p.returncode,0,(out,err))
            self.assertIn("SETTLED",out);self.assertNotIn("pointer.next",{k.name for k in s.iterdir()})
        finally:
            if p.poll() is None:p.kill();p.communicate()
if __name__=="__main__":
    import sys
    cases=[QuoteControls(k) for k in QuoteControls.__dict__ if k.startswith("test_") and (len(sys.argv)<2 or k in sys.argv[1:])]
    r=unittest.TextTestRunner(verbosity=2).run(unittest.TestSuite(cases));raise SystemExit(not r.wasSuccessful())
