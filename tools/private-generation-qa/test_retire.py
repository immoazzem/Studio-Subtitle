"""Local Linux evidence: cooperative real reader FDs, independent namespace reads and SIGKILLs.
No Android API or real model/endpoint is used by this host test."""
import os, select, stat, subprocess, unittest, uuid
from test_generation import GenerationTest, JOB, OTHER, OLD, BODY, HERE
from test_active_reader import ActiveReaderTest

class RetireTest(ActiveReaderTest):
    def first(self):
        self.runop("base"); return self.store / ("g-"+(self.store/"base.owner").read_text().splitlines()[1].split()[0]+".bin")
    def settled(self):
        path=self.first()
        self.runop("publish");self.runop("settle")
        return path
    def refusal(self,*,job=JOB,mode=""):
        before=self.snap(); self.runop("retire",job=job,mode=mode,hold=True)
        self.assertEqual(self.snap(),before)
    def test_creation_registration_and_readiness_are_issued_by_creation(self):
        old=self.settled()
        self.assertTrue((self.store/"base.creation").is_file(),"no durable identity for the object to be removed")
        r=self.store/"retire.ready";w=self.store/"retire.witness"
        self.assertTrue(r.is_file() and w.is_file(),"no pre-issued retirement receipt")
        self.assertTrue(r.samefile(w))
        self.assertEqual(r.stat().st_nlink,2)
        self.assertEqual(old.stat().st_nlink,1)
        base=(self.store/"base.owner").read_bytes().split(b'\n',1)[1]
        active=(self.store/"active").read_bytes().split(b'\n',1)[1]
        self.assertEqual(r.read_bytes(),b'PG-RETIRE-1\n'+JOB.encode()+b'\n'+base+active)
    def test_active_and_old_readers_each_block_then_only_predecessor_removed(self):
        old=self.first();r=self.held_reader(OLD);self.runop('publish');self.runop('settle')
        n=self.held_reader(BODY);self.refusal();self.finish_reader(r,OLD);self.refusal()
        self.finish_reader(n,BODY);snap=self.snap()
        self.assertEqual(self.runop("retire")[0],"RETIRED")
        out=self.snap(); self.assertEqual(out.pop('retired'),snap.pop('retire.ready'))
        snap.pop(old.name);self.assertEqual(out,snap)
        self.assertEqual((self.root/'legacy').read_bytes(),OLD); self.assertEqual((self.root/'source').read_bytes(),BODY)
        self.assertEqual(self.runop("read")[0],"RETIRED");self.read(BODY)
        after=self.snap();self.assertEqual(self.runop("retire")[0],"RETIRED");self.assertEqual(self.snap(),after)
    def test_killed_reader_releases_kernel_lease_but_no_cold_cleanup(self):
        old=self.first();r=self.held_reader(OLD);self.runop("publish");self.runop("settle");self.refusal()
        self.kill(r);before=self.snap()
        for _ in range(2):
            self.assertEqual(self.runop("read")[0],"SETTLED");self.assertEqual(self.snap(),before)
        self.assertEqual(self.runop("retire")[0],"RETIRED");self.assertFalse(old.exists());self.read(BODY)
    def retire_wait(self,state):
        p=subprocess.Popen(self.cmd("retire",state),stdin=subprocess.PIPE,stdout=subprocess.PIPE,stderr=subprocess.PIPE,text=True)
        def stop():
            if p.poll() is None:p.kill()
            p.communicate(timeout=5)
        self.addCleanup(stop);self.assertTrue(select.select([p.stdout],[],[],10)[0])
        self.assertEqual(p.stdout.readline().strip(),state+" "+str(p.pid));return p
    def test_three_actual_deaths_require_explicit_continuation(self):
        old=self.settled();snap=self.snap();marker=snap.pop("retire.ready")
        for state in ("RETIRE_INTENT","RETIRE_UNLINKED","RETIRED"):
            p=self.retire_wait(state); before=self.snap()
            self.assertEqual(before.get("retired" if state=="RETIRED" else "retire.intent"),marker)
            expected={**snap,("retired" if state=="RETIRED" else "retire.intent"):marker}
            if state!="RETIRE_INTENT": expected.pop(old.name)
            self.assertEqual(before,expected);self.assertEqual(old.exists(),state=="RETIRE_INTENT")
            self.kill(p)
            for _ in range(2):
                self.assertEqual(self.runop("read")[0],state);self.read(BODY);self.assertEqual(self.snap(),before)
            if state!="RETIRED":
                during=self.held_reader(BODY);self.refusal();self.finish_reader(during,BODY)
    def test_unowned_identical_ready_receipt_refused(self):
        old=self.settled();r=self.store/'retire.ready';other=self.root/'different'
        other.write_bytes(r.read_bytes());other.chmod(0o400);os.replace(other,r)
        self.refusal();self.assertTrue(old.is_file());self.runop('read',hold=True)
    def test_two_receipt_names_recreated_do_not_form_an_issued_pair(self):
        self.settled();r=self.store/'retire.ready';w=self.store/'retire.witness'
        raw=r.read_bytes()
        r.rename(self.root/'driver-original-ready');w.rename(self.root/'driver-original-witness')
        r.write_bytes(raw);r.chmod(0o400);os.link(r,w)
        self.assertTrue(r.samefile(w));self.assertEqual(r.stat().st_nlink,2)
        self.refusal()
    def test_matching_bytes_on_different_active_inode_are_not_approved_successor(self):
        self.settled();active=self.store/('g-'+(self.store/'active').read_text().splitlines()[1].split()[0]+'.bin')
        x=self.root/'different-active';x.write_bytes(BODY);x.chmod(0o400);os.replace(x,active)
        self.refusal()
    def test_unissued_byte_identical_intent_does_not_bless_absent_old(self):
        old=self.settled();r=self.store/'retire.ready';intent=self.store/'retire.intent'
        r.rename(self.root/'real-ready');intent.write_bytes((self.root/'real-ready').read_bytes());intent.chmod(0o400)
        old.rename(self.root/'test-old')
        for action in ('read','retire'):
            snap=self.snap();self.runop(action,hold=True);self.assertEqual(self.snap(),snap)
    def test_same_bytes_unregistered_object_never_deleted_even_after_intent(self):
        old=self.settled();p=self.retire_wait("RETIRE_INTENT");self.kill(p)
        temp=self.root/'unrelated-object';temp.write_bytes(old.read_bytes());temp.chmod(0o400);os.replace(temp,old)
        self.refusal();self.assertEqual(old.read_bytes(),OLD)
    def test_unknown_name_missing_old_and_job_disagreement_refused(self):
        old=self.settled();self.refusal(job=OTHER)
        outsider=self.store/'unregistered';outsider.write_bytes(OLD);self.refusal();outsider.unlink()
        old.rename(self.store/'g-unregistered.bin');self.refusal()
        (self.store/'g-unregistered.bin').rename(self.root/'owned-by-driver');self.refusal()
    def test_check_archive_at_each_boundary_and_no_automatic_recovery(self):
        self.settled()
        self.runop("retire",mode="deny-intent",hold=True);self.assertEqual(self.runop("read")[0],"SETTLED")
        self.runop("retire",mode="deny-unlink",hold=True);self.assertEqual(self.runop("read")[0],"RETIRE_INTENT")
        self.runop("retire",mode="deny-finalize",hold=True);self.assertEqual(self.runop("read")[0],"RETIRE_UNLINKED")
        self.assertEqual(self.runop("retire")[0],"RETIRED")
    def test_cannot_retire_before_settlement(self):
        self.first();self.refusal();self.runop("publish");self.refusal()
    def test_same_length_replacement_of_live_lock_refuses(self):
        self.first();reader=self.held_reader(OLD);self.runop('publish');self.runop('settle')
        lock=self.store/'readers.lock';repl=self.root/'repl';repl.write_bytes(b'');repl.chmod(0o600);os.replace(repl,lock)
        self.refusal();self.kill(reader);self.refusal()

if __name__=="__main__":
    names=unittest.defaultTestLoader.getTestCaseNames(RetireTest)
    import sys
    names=[a for a in names if a in RetireTest.__dict__ and (len(sys.argv)==1 or a in sys.argv[1:])]
    outcome=unittest.TextTestRunner(verbosity=2).run(unittest.TestSuite(RetireTest(n) for n in names))
    raise SystemExit(0 if outcome.wasSuccessful() else 1)
