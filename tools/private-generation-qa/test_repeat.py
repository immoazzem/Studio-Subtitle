"""Read independent bytes, allocations and original identities, never trust a replay result."""
import hashlib, os, shutil, stat, subprocess, unittest
from pathlib import Path
from test_generation import GenerationTest, HERE, JOB, OTHER, BODY, OLD, MAX, compiler

CASES={2:(57391,"23553e3b9ef61d6ab256b3bdaa417395fe09624b472fef51d8cffcc7ce278eca"),
       3:(98333,"149e571485d20d117dfbede8fcdd9c53e099535fe44a488f1c498eb88ccca0ee")}
def body(n):
    return bytes((i*31+n*19+(i>>9)*7)%256 for i in range(CASES[n][0]))
def side(root,n):return root/f"studio-repeat-qa-v1-{n}"
def snapshot(path):
    if not path.exists():return None
    result={}
    for f in sorted([path,*path.rglob("*")]):
        s=f.lstat();result[str(f.relative_to(path))]=(s.st_dev,s.st_ino,s.st_mode,s.st_size,s.st_blocks,
            hashlib.sha256(f.read_bytes()).hexdigest() if f.is_file() else None)
    return result
def allocated(paths):
    xs=[f for p in paths if p.exists() for f in [p,*(p.iterdir() if p.is_dir() else ())]]
    assert len({(f.lstat().st_dev,f.lstat().st_ino) for f in xs})==len(xs)
    return sum(f.lstat().st_blocks*512 for f in xs)
class RepeatControls(GenerationTest):
    @classmethod
    def setUpClass(cls):
        super().setUpClass()
        if (HERE/"RepeatHost.java").is_file():
            args=["LegacyInput.java","LegacyHost.java","RepeatFixture.java","RepeatQuote.java","RepeatTrace.java","RepeatHost.java"]
            subprocess.run([*compiler(),"-source","17","-target","17","-Xlint:all,-options,-try","-Werror",
              "-classpath",cls.out.name,"-d",cls.out.name,*[str(HERE/x) for x in args]],check=True)
    def setUp(self):
        super().setUp();(self.root/"repeat-admission.lock").touch()
        from test_inventory_quote import seed
        seed(self.root)
    def first(self):
        for op in ("base","publish","settle","retire"):self.runop(op)
        self.assertEqual(self.runop("read")[0],"RETIRED")
    def repcmd(self,op,n,cap,mode):
        return ["java","-XX:-UsePerfData","--add-opens","java.base/sun.nio.ch=ALL-UNNAMED","--add-opens",
          "java.base/java.io=ALL-UNNAMED","-Dstudio.qa.creation.probe="+self.probe,
          "-cp",self.out.name,"com.studiosubtitle.RepeatHost",str(self.root),JOB,str(n),op,str(cap),mode]
    def rep(self,op,n,cap=MAX,mode="",ok=True):
        if not (HERE/"RepeatHost.java").is_file():
            # Baseline: present a fresh request at v1's only actual publish entry.
            return subprocess.run(self.cmd("publish",job=OTHER),text=True,capture_output=True,timeout=30)
        cmd=self.repcmd(op,n,cap,mode)
        r=subprocess.run(cmd,text=True,capture_output=True,timeout=45)
        self.assertEqual(r.returncode,0 if ok else 9,(r.stdout,r.stderr));return r
    def mainpaths(self):
        return [self.store,self.root/"legacy",self.root/"external.owner",self.root/"terminal.proof",
                side(self.root,2),side(self.root,3),self.root/"studio-quote-sample-2",self.root/"studio-quote-sample-3"]
    def minimum(self,n):
        return allocated(self.mainpaths())+(32<<20)+allocated([self.root/f"studio-quote-sample-{n}"])
    def state(self,n):
        path=side(self.root,n)
        def object_(receipt):
            line=(path/receipt).read_text().splitlines()[1];uid,sz,h=line.split()
            p=path/("g-"+uid+".bin");return p,int(sz),h
        old=object_("base.owner")[0];active,size,h=object_("active")
        self.assertEqual((active.read_bytes(),size,h),(body(n),*CASES[n]))
        self.assertEqual(active.stat().st_nlink,1);return old,active
    def test_explicit_second_and_third_registrations_are_not_first_job_replays(self):
        self.first();base=snapshot(self.store);locked=[snapshot(f) for f in self.mainpaths()[1:4]]
        previous=None
        for n in (2,3):
            low=self.minimum(n)-1
            self.assertIn("HOLD capacity",self.rep("publish",n,low,ok=False).stdout)
            self.assertFalse(side(self.root,n).exists(),"capacity refusal created a namespace")
            result=self.rep("publish",n,low+1)
            self.assertEqual(result.returncode,0,
                "second distinct registered update was refused/replayed: "+result.stdout)
            self.assertIn("SETTLED",result.stdout);self.assertIn("BUSY",result.stdout)
            old,active=self.state(n)
            self.assertEqual(old.read_bytes(),BODY if n==2 else body(2))
            self.assertEqual(len(list(side(self.root,n).glob("g-*.bin"))),2)
            self.assertEqual(len(list(side(self.root,n).iterdir())),10)
            before=allocated(self.mainpaths()); reclaimed=old.stat().st_blocks*512
            self.assertIn("RETIRED",self.rep("retire",n).stdout)
            self.assertFalse(old.exists());self.assertTrue(active.is_file())
            self.assertEqual(len(list(side(self.root,n).iterdir())),9)
            self.assertEqual(before-allocated(self.mainpaths()),reclaimed)
            after=snapshot(side(self.root,n));self.rep("inspect",n)
            self.assertEqual(after,snapshot(side(self.root,n)))
            if n==3:self.assertEqual(previous,snapshot(side(self.root,2)))
            previous=after
            self.assertEqual(base,snapshot(self.store))
            self.assertEqual(locked,[snapshot(f) for f in self.mainpaths()[1:4]])
        self.rep("publish",4,ok=False)
        self.assertFalse(side(self.root,4).exists())
    def test_independent_oracle_matches_each_real_issued_parent_binding(self):
        from repeat_journey import accepted_binding,side_context,JOBS
        self.first()
        def raw(path,job):
            ref=(path/"active").read_bytes().split(b"\n",1)[1]
            return accepted_binding(job,ref,(path/"base.creation").read_bytes(),
                    (path/"retire.issuance").read_bytes(),(path/"retired").read_bytes())
        anchor=raw(self.store,JOB)
        for n in (2,3):
            self.rep("publish",n);p=side(self.root,n)
            self.assertEqual((p/"retire.issuance").read_bytes().splitlines()[-1],side_context(JOB,n,anchor))
            self.rep("retire",n);anchor=raw(p,JOBS[n])
    def test_prior_incomplete_or_unregistered_round_never_reused_or_repaired(self):
        self.first();S=side(self.root,2);S.mkdir();(S/"operation").write_bytes(b"partial issued update")
        before=snapshot(S);base=snapshot(self.store)
        for op in ("publish","inspect","retire"):
            self.rep(op,2,ok=False);self.assertEqual(before,snapshot(S));self.assertEqual(base,snapshot(self.store))
    def test_fully_formed_but_unissued_side_base_is_not_publicly_readable_or_adopted(self):
        self.first();self.rep("fixture-base",2)
        before=snapshot(side(self.root,2))
        self.assertTrue((side(self.root,2)/"active").exists())
        self.assertFalse((side(self.root,2)/"retire.issuance").exists())
        for op in ("inspect","verify","publish","retire"):
            self.rep(op,2,ok=False);self.assertEqual(before,snapshot(side(self.root,2)))
    def test_external_admission_contention_and_separate_volume_free_limit(self):
        import fcntl
        self.first();before=snapshot(self.store)
        self.rep("publish",2,mode="low-free",ok=False);self.assertFalse(side(self.root,2).exists())
        with (self.root/"repeat-admission.lock").open("r+") as f:
            fcntl.lockf(f,fcntl.LOCK_EX|fcntl.LOCK_NB)
            self.rep("publish",2,ok=False)
        self.assertFalse(side(self.root,2).exists());self.assertEqual(before,snapshot(self.store))
    def test_second_requires_complete_original_qualified_terminal_context(self):
        self.first();path=self.store/"retire.issuance"
        for mutation in ("stale","external","unqualified"):
            other=self.root/"saved-original"
            if mutation=="stale":
                path.rename(other);path.write_text(other.read_text().replace("PG-ISSUANCE-2","PG-ISSUANCE-1"));path.chmod(0o400)
            if mutation=="external":
                p=self.root/"external.owner";p.rename(other);p.write_bytes(other.read_bytes())
            before=snapshot(self.store)
            self.rep("publish",2,mode=mutation if mutation=="unqualified" else "",ok=False)
            self.assertEqual(before,snapshot(self.store));self.assertFalse(side(self.root,2).exists())
            if mutation=="stale":path.unlink();other.rename(path)
            if mutation=="external":p.unlink();other.rename(p)
    def test_third_requires_registered_second_and_new_source_not_merely_its_bytes(self):
        self.first();self.rep("publish",3,ok=False);self.assertFalse(side(self.root,3).exists())
        self.rep("publish",2);self.rep("publish",3,ok=False);self.assertFalse(side(self.root,3).exists())
        self.rep("retire",2);old,active=self.state(2)
        original=self.root/"saved-original";active.rename(original);active.write_bytes(original.read_bytes());active.chmod(0o400)
        before=snapshot(side(self.root,2));self.rep("publish",3,ok=False)
        self.assertEqual(before,snapshot(side(self.root,2)));self.assertFalse(side(self.root,3).exists())
if __name__=="__main__":
    import sys
    names=[n for n in unittest.defaultTestLoader.getTestCaseNames(RepeatControls) if n in RepeatControls.__dict__]
    if len(sys.argv)>1:names=[n for n in names if n in sys.argv[1:]]
    r=unittest.TextTestRunner(verbosity=2).run(unittest.TestSuite(RepeatControls(n) for n in names))
    raise SystemExit(not r.wasSuccessful())
