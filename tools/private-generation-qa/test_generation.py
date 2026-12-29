"""Independent file-level oracles and fresh-process lifecycle. No Android or model data."""
import hashlib
import os
import select
import shutil
import stat
import subprocess
import tempfile
import unittest
import uuid
from pathlib import Path

HERE=Path(__file__).resolve().parent
BODY=bytes((73*i+17*(i//4)+i//32+91)%256 for i in range(24607))
OLD=b'O'*len(BODY)
MAX=(1<<63)-1
NEED=(32<<20)+(64<<10)+28672
JOB='a45e82cd-7402-4e1f-a7ae-5da33a307a25'
OTHER='c19d24e1-9280-4583-b18a-da8ce2861e38'

def sha(data):return hashlib.sha256(data).hexdigest()

def host_probe(folder):
    exe=str(Path(folder)/"qualified-probe")
    subprocess.run(["cc","-std=c11","-Wall","-Wextra","-Werror","-O2",str(HERE/"host_qualified.c"),"-ldl","-o",exe],check=True)
    return exe

def test_root():
    # These positive qualified-witness controls require the repository filesystem,
    # not temporary tmpfs. A separate negative test exercises unavailable identity.
    return tempfile.TemporaryDirectory(prefix=".qa-qualified-",dir=HERE.parents[1])

def compiler():
    exe=shutil.which("javac")
    return [exe] if exe else ["java","-m","jdk.compiler/com.sun.tools.javac.Main"]

class GenerationTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.out=tempfile.TemporaryDirectory(); cls.probe=host_probe(cls.out.name)
        subprocess.run([*compiler(),"-source","17","-target","17","-Xlint:all,-options","-Werror","-d",cls.out.name,
                        str(HERE/"PrivateGenerations.java"),str(HERE/"HostAuthority.java"),str(HERE/"GenerationHost.java")],check=True)
    @classmethod
    def tearDownClass(cls):cls.out.cleanup()
    def setUp(self):
        self.tmp=test_root();self.addCleanup(self.tmp.cleanup)
        self.root=Path(self.tmp.name);self.store=self.root/"store"
        (self.root/"source").write_bytes(BODY);(self.root/"legacy").write_bytes(OLD)
        (self.root/"external.owner").write_bytes(b"host owner fixture")
        (self.root/"terminal.proof").write_bytes(BODY)
    def cmd(self,op,mode="",job=JOB,ceiling=MAX):
        return ["java","-XX:-UsePerfData","-Dstudio.qa.creation.probe="+self.probe,"-cp",self.out.name,"com.studiosubtitle.GenerationHost",str(self.root),op,job,mode,str(ceiling)]
    def runop(self,op,*,mode="",job=JOB,ceiling=MAX,hold=False):
        r=subprocess.run(self.cmd(op,mode,job,ceiling),capture_output=True,text=True,timeout=10)
        self.assertEqual(r.returncode,9 if hold else 0,(r.stdout,r.stderr))
        if hold:self.assertTrue(r.stdout.startswith("HOLD "),r.stdout)
        return r.stdout.strip().splitlines()
    def waiting(self,where):
        p=subprocess.Popen(self.cmd("publish",where),stdin=subprocess.PIPE,stdout=subprocess.PIPE,stderr=subprocess.PIPE,text=True)
        def finish():
            if p.poll() is None:p.kill()
            p.communicate(timeout=5)
        self.addCleanup(finish)
        self.assertTrue(select.select([p.stdout],[],[],10)[0],"no actual boundary")
        line=p.stdout.readline().strip()
        self.assertEqual(line,{"stage":"BEFORE_POINTER","commit":"AFTER_POINTER"}[where]+" "+str(p.pid))
        return p
    def kill(self,p):
        p.kill();self.assertEqual(p.wait(5),-9)
    def snap(self):
        return {f.name:(f.read_bytes(),f.stat().st_ino,stat.S_IMODE(f.stat().st_mode)) for f in self.store.iterdir()}
    def ref(self,head,kind,body):
        rows=(self.store/head).read_text('ascii').splitlines()
        self.assertEqual(len(rows),2);self.assertEqual(rows[0],kind)
        token,size,digest=rows[1].split(" ");self.assertEqual(str(uuid.UUID(token)),token)
        self.assertEqual((int(size),digest),(len(body),sha(body)))
        obj=self.store/f"g-{token}.bin";self.assertEqual(obj.read_bytes(),body)
        self.assertEqual(stat.S_IMODE(obj.stat().st_mode),0o400)
        return rows[1]
    def test_bootstrap_actual_copy_not_legacy_adoption_or_hardlink(self):
        self.assertEqual(self.runop("base"),["BASE","CALLS 1 2"])
        base=self.ref("base.owner","PG-BASE-1",OLD)
        self.assertEqual(self.ref("active","PG-ACTIVE-1",OLD),base)
        self.assertNotEqual((self.store/("g-"+base.split()[0]+".bin")).stat().st_ino,(self.root/"legacy").stat().st_ino)
        self.assertEqual(len(self.snap()),6);s=self.snap()
        self.runop("base");self.assertEqual(s,self.snap())
    def test_two_real_kills_idempotent_settle_old_legacy_retained(self):
        legacy_stat=(self.root/"legacy").stat()
        self.runop("base")
        base=self.ref("active","PG-ACTIVE-1",OLD)
        p=self.waiting("stage")
        stage=self.snap();self.assertEqual(len(stage),11)
        new=self.ref("pointer.next","PG-ACTIVE-1",BODY);self.assertNotEqual(base.split()[0],new.split()[0])
        self.assertEqual(self.ref("active","PG-ACTIVE-1",OLD),base)
        receipt=f"PG-OP-1\n{JOB}\n{base}\n{new}\n".encode()
        self.assertEqual(stage["operation"][0],receipt)
        self.runop("read",hold=True);self.runop("publish",hold=True) # two processes cannot share writer authority
        self.kill(p)
        for _ in range(2):
            self.assertEqual(self.runop("read"),["STAGED","CALLS 0 0"]);self.assertEqual(self.snap(),stage)
        self.runop("read",job=OTHER,hold=True);self.runop("settle",hold=True)
        p=self.waiting("commit");self.assertNotIn("settled",self.snap());self.kill(p)
        committed=self.snap();self.assertEqual(len(committed),10);self.assertNotIn("pointer.next",committed)
        self.assertEqual(self.ref("active","PG-ACTIVE-1",BODY),new)
        self.assertEqual(committed["active"][1],stage["pointer.next"][1])
        for _ in range(2):
            self.assertEqual(self.runop("read"),["COMMITTED","CALLS 0 0"])
            self.assertEqual(self.runop("publish"),["COMMITTED","CALLS 0 0"])
            self.assertEqual(self.snap(),committed)
        self.runop("settle",job=OTHER,hold=True)
        self.assertEqual(self.runop("settle"),["SETTLED","CALLS 0 0"])
        settled=self.snap();self.assertEqual(settled["settled"],committed["operation"])
        self.assertNotIn("operation",settled)
        for _ in range(2):
            self.assertEqual(self.runop("read"),["SETTLED","CALLS 0 0"])
            self.assertEqual(self.runop("settle"),["SETTLED","CALLS 0 0"])
            self.assertEqual(self.snap(),settled)
        self.assertEqual((self.root/"legacy").read_bytes(),OLD)
        self.assertEqual((self.root/"legacy").stat().st_ino,legacy_stat.st_ino)
        self.assertEqual((self.root/"legacy").stat().st_mtime_ns,legacy_stat.st_mtime_ns)
        self.assertEqual(self.ref("base.owner","PG-BASE-1",OLD),base)
    def test_capacity_below_exact_threshold_never_creates_candidate(self):
        self.runop("base",ceiling=NEED);before=self.snap()
        self.runop("publish",ceiling=NEED-1,hold=True);self.assertEqual(self.snap(),before)
        self.assertEqual(self.runop("publish",ceiling=NEED)[0],"COMMITTED")
    def test_source_rechecked_after_receipt_before_atomic_switch(self):
        self.runop("base");self.runop("publish",mode="refuse",hold=True)
        self.assertEqual(self.ref("active","PG-ACTIVE-1",OLD),self.ref("base.owner","PG-BASE-1",OLD))
        self.assertEqual(self.runop("read")[0],"STAGED")
        self.assertEqual(self.runop("publish"),["COMMITTED","CALLS 0 2"])
    def test_unknown_inventory_blocks_every_operation(self):
        self.runop("base");(self.store/"unclaimed").write_bytes(BODY);before=self.snap()
        for op in ("read","publish","settle","base"):self.runop(op,hold=True)
        self.assertEqual(self.snap(),before)
    def test_missing_owner_never_adopts_identical_existing_object(self):
        self.runop("base");(self.store/"base.owner").unlink();before=self.snap()
        for op in ("read","publish","base"):self.runop(op,hold=True)
        self.assertEqual(self.snap(),before)
    def test_partial_wrong_and_oversized_source_never_switch_pointer(self):
        for data in (BODY[:-1],OLD,BODY+b'x'):
            with self.subTest(size=len(data)):
                if self.store.exists():shutil.rmtree(self.store)
                (self.root/"source").write_bytes(data);self.runop("base")
                old=(self.store/"active").read_bytes()
                self.runop("publish",hold=True);self.assertEqual((self.store/"active").read_bytes(),old)
                self.assertEqual((self.root/"legacy").read_bytes(),OLD)
                self.runop("read",hold=True) # unpublished unknown retained, never adopted/trimmed
    def test_wrong_active_old_pointer_or_object_refuses_even_if_candidate_valid(self):
        self.runop("base");p=self.waiting("stage");self.kill(p)
        old=self.ref("active","PG-ACTIVE-1",OLD);target=self.store/("g-"+old.split()[0]+".bin")
        target.chmod(0o600);target.write_bytes(BODY);before=self.snap()
        self.runop("publish",hold=True);self.runop("read",hold=True);self.assertEqual(self.snap(),before)
    def test_unrequested_global_release_or_restore_cannot_publish(self):
        self.runop("read",hold=True);self.assertFalse(self.store.exists())
        self.runop("base");before=self.snap();self.runop("settle",hold=True)
        self.assertEqual(self.runop("read")[0],"BASE");self.assertEqual(self.snap(),before)
if __name__=="__main__":unittest.main(verbosity=2)
