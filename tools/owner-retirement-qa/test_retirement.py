"""Real file and subprocess checks for the QA-only owner-retirement primitive.

Only generated neutral, disposable original/terminal files. On local hosts set
STUDIO_QA_TEST_ROOT to a scratch ext4 directory; public Linux CI defaults to repo.
"""
import os
import select
import sqlite3
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
HERE=Path(__file__).resolve().parent
ROOT=HERE.parents[1]
sys.path.insert(0,str(ROOT/"tools/rolling-ownership-qa"))
import test_banks as base


class Retirement(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        base.Banks.setUpClass()
        cls.addClassCleanup(base.Banks.tearDownClass)
        cls.classes,cls.probe=base.Banks.classes,base.Banks.probe
        subprocess.run([*base.compiler(),"-source","17","-target","17","-Xlint:all,-options,-try","-Werror",
                        "-cp",cls.classes.name,"-d",cls.classes.name,
                        str(HERE/"OwnerRetirement.java"),str(HERE/"RetirementCli.java")],check=True)
    def setUp(self):
        self.tmp=tempfile.TemporaryDirectory(dir=os.environ.get("STUDIO_QA_TEST_ROOT",str(ROOT)),prefix=".qa-owner-retirement-")
        self.addCleanup(self.tmp.cleanup);self.r=Path(self.tmp.name)
        with sqlite3.connect(self.r/"terminal.sqlite") as db:
            db.execute("create table terminal(n integer primary key, payload blob)");db.execute("insert into terminal values(1,?)",(base.body(0),))
        (self.r/"original").write_bytes(base.body(0));(self.r/"legacy").write_bytes(b"separately owned")
        self.fixed=self.originals()
        self.d=self.r/"studio-epoch-banks";self.seal=self.r/"studio-epoch-enrollment"
        self.permit=self.r/"studio-transfer-retire-permit";self.decision=self.r/"studio-transfer-retire-decision"
    originals=base.Banks.originals
    call=base.Banks.call
    stable=base.Banks.stable
    def cmd(self,op,*a):
        if op in {"permit","advance-terminal","wrong-bank-permit","prepare","prepare-hold","offered","commit","commit-hold","committed"}:
            av=base.Banks.cmd(self,op,*a);av[4]="com.studiosubtitle.RetirementCli";return av
        return base.Banks.cmd(self,op,*a)
    def snapshot(self):
        files=(self.permit,self.decision)
        return self.stable(),tuple(base.snap(p) if p.exists() else None for p in files)
    def hold(self,op,*a):
        before=self.snapshot();self.assertIn("HOLD",self.call(op,*a,ok=False));self.assertEqual(before,self.snapshot())
    def begin(self):
        parent=self.call("fresh")
        return parent,self.call("advance-terminal",parent)
    def held_process(self,op,*a,first=None):
        p=subprocess.Popen(self.cmd(op,*a),stdin=subprocess.PIPE,stdout=subprocess.PIPE,stderr=subprocess.PIPE,text=True)
        def cleanup():
            if p.poll() is None:p.kill()
            p.communicate(timeout=10)
        self.addCleanup(cleanup)
        self.assertTrue(select.select([p.stdout],[],[],20)[0]);line=p.stdout.readline().strip()
        if first is not None:
            self.assertRegex(line,first);value=line
            line=p.stdout.readline().strip()
        else:value=None
        self.assertEqual("BARRIER",line)
        return p,value
    def kill(self,p):
        p.kill();self.assertEqual(p.wait(5),-9)
    def test_exact_two_phase_retirement_survives_two_process_deaths_and_reads_without_writes(self):
        parent,key=self.begin();before=self.stable()
        process,offer=self.held_process("prepare-hold",key,first=r"^[0-9a-f]{64}$")
        self.assertEqual(0,self.decision.stat().st_size);self.assertEqual(0o400,self.permit.stat().st_mode&0o777)
        self.hold("prepare",key);self.hold("commit",key,"",offer)
        self.kill(process)
        offered=self.snapshot()
        for _ in range(2):
            self.assertEqual(offer,self.call("offered",key));self.assertEqual(offered,self.snapshot())
        self.hold("committed",key,"",offer);self.hold("commit",key,"","1"*64)
        self.hold("commit",key,"foreign-job",offer);self.hold("commit",key,"wrong-origin",offer)
        self.hold("wrong-bank-permit",key)
        self.hold("permit",parent)
        p,_=self.held_process("commit-hold",key,"",offer,first=r"^COMMITTED$")
        self.hold("committed",key,"",offer)
        self.kill(p)
        done=self.snapshot()
        self.assertEqual(0o400,self.decision.stat().st_mode&0o777)
        for _ in range(2):
            self.assertEqual("COMMITTED",self.call("committed",key,"",offer));self.assertEqual(done,self.snapshot())
        self.hold("commit",key,"",offer);self.hold("prepare",key)
        self.assertEqual(before,self.stable())
        self.assertEqual(self.fixed,self.originals())
    def test_shared_reader_and_write_fence_hold_before_offer(self):
        _,key=self.begin()
        p,_=self.held_process("reader")
        self.hold("permit",key);self.hold("prepare",key)
        self.kill(p)
        self.assertRegex(self.call("prepare",key),r"^[0-9a-f]{64}$")
    def test_dirty_stage_cannot_retire_after_writer_death(self):
        _,key=self.begin()
        p,_=self.held_process("partial",key,2)
        self.hold("permit",key);self.kill(p)
        self.hold("permit",key);self.hold("prepare",key)
        self.assertFalse(self.permit.exists());self.assertFalse(self.decision.exists())
    def test_equal_bytes_without_actual_terminal_binding_does_not_authorize(self):
        parent=self.call("fresh");key=self.call("next",parent,0)
        self.hold("permit",key);self.hold("prepare",key)
        self.assertFalse(self.permit.exists())
    def test_wrong_pin_source_and_stage_permit_replacement(self):
        _,key=self.begin()
        for mode in ("wrong-pin","foreign-source","wrong-bytes"):self.hold("permit",key,mode)
        self.hold("wrong-bank-permit",key)
        stage=self.d/"permit";old=self.r/"held-bank-permit"
        stage.rename(old);stage.write_bytes(old.read_bytes());stage.chmod(0o600)
        self.hold("permit",key);self.hold("prepare",key)
    def test_offered_permit_inode_replacement_refuses_even_same_bytes(self):
        _,key=self.begin();offer=self.call("prepare",key)
        old=self.r/"held-retire-permit";self.permit.rename(old)
        self.permit.write_bytes(old.read_bytes());self.permit.chmod(0o400)
        self.hold("offered",key);self.hold("commit",key,"",offer)
    def test_blank_decision_inode_replacement_refuses_even_same_bytes(self):
        _,key=self.begin();offer=self.call("prepare",key)
        self.decision.rename(self.r/"held-retire-decision")
        self.decision.write_bytes(b"");self.decision.chmod(0o600)
        self.hold("offered",key);self.hold("commit",key,"",offer)
    def test_blank_decision_touched_in_place_cannot_be_adopted(self):
        _,key=self.begin();offer=self.call("prepare",key)
        self.decision.write_bytes(b"torn");self.decision.write_bytes(b"")
        self.hold("offered",key);self.hold("commit",key,"",offer)
    def test_torn_decision_and_unqualified_residue_remain_held(self):
        _,key=self.begin()
        self.decision.write_bytes(b"");self.decision.chmod(0o600)
        self.hold("prepare",key)
        self.decision.unlink() # independent test teardown of invented residue only
        offer=self.call("prepare",key);self.decision.write_bytes(b"partial")
        self.hold("offered",key);self.hold("commit",key,"",offer);self.hold("committed",key,"",offer)
    def test_rewritten_same_inode_offer_cannot_commit_the_original_ticket(self):
        _,key=self.begin();offer=self.call("prepare",key)
        inode=self.permit.stat().st_ino;raw=self.permit.read_bytes()
        self.permit.chmod(0o600);self.permit.write_bytes(raw);self.permit.chmod(0o400)
        self.assertEqual(inode,self.permit.stat().st_ino)
        self.assertNotEqual(offer,self.call("offered",key))
        self.hold("commit",key,"",offer)
    def test_rewritten_same_inode_permit_invalidates_the_committed_decision(self):
        _,key=self.begin();offer=self.call("prepare",key)
        self.assertEqual("COMMITTED",self.call("commit",key,"",offer))
        inode=self.permit.stat().st_ino;raw=self.permit.read_bytes()
        self.permit.chmod(0o600);self.permit.write_bytes(raw);self.permit.chmod(0o400)
        self.assertEqual(inode,self.permit.stat().st_ino)
        self.hold("offered",key);self.hold("committed",key,"",offer)
    def test_committed_decision_replacement_refuses_even_same_bytes(self):
        _,key=self.begin();offer=self.call("prepare",key)
        self.assertEqual("COMMITTED",self.call("commit",key,"",offer))
        old=self.r/"saved-decision";self.decision.rename(old)
        self.decision.write_bytes(old.read_bytes());self.decision.chmod(0o400)
        self.hold("offered",key);self.hold("committed",key,"",offer)


if __name__=="__main__":unittest.main(verbosity=2)
