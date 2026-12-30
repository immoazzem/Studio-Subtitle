"""The candidate is scoped to the disposable source transform, not the product."""
import unittest
from pathlib import Path
import native_prepare as n
import retirement_overlay as r
MAIN=n.ROOT/n.MAIN
class Wiring(unittest.TestCase):
    def setUp(self):
        self.s=n.successor_observation(r.transfer((MAIN/"StudioModelTransfer.kt").read_text()))
        self.a=n.successor_admission(r.model_admission((MAIN/"StudioModelAdmission.kt").read_text()))
    def test_old_continue_only_still_held_and_cold_candidate_requires_exact_pin(self):
        gate=self.s.split("val qaId=",1)[1].split("if (!continueOnly)",1)[0]
        self.assertIn("!continueOnly || models.size!=1 || !qaProvider(models.single()) || replace.isNotEmpty()",gate)
        self.assertIn("if (continueOnly) StudioOwnedFixtureFactory.legacyWrite",gate)
        self.assertNotIn("enqueue",gate)
        self.assertIn("admission.qaRetiredColdSuccessor()",gate)
    def test_candidate_no_enqueue_and_exact_issued_id_before_observation(self):
        gate=self.a.split("internal fun qaRetiredColdSuccessor()",1)[1].split("fun acquireOwned",1)[0]
        self.assertIn("inDefaultProcess()",gate)
        self.assertIn("slot.qaRetiredProvider({ id=QaSuccessorContinuation.qualify(ctx,models) }, { Unit })",gate)
        self.assertNotIn("enqueue",gate)
        observer=self.s.split("private suspend fun observe",1)[1]
        self.assertLess(observer.index("preferences.getLong(model.name,-1L)!=qaExpectedId"),observer.index("val id = trackedId(model)"))
        self.assertLess(observer.index("id!=qaExpectedId"),observer.index("val staged = stagedFile(model)"))
    def test_disposable_positive_only_journal_stage_and_row(self):
        code=(n.Q/"QaSuccessorContinuation.kt").read_text()
        for k in ('id>0L','UUID.fromString(token).toString()==token','diskJournal(xml)==expected && prefs.all==expected','!c.moveToNext()','STATUS_RUNNING','COLUMN_LOCAL_URI','stageName','current.st_dev==inode.st_dev && current.st_ino==inode.st_ino'):
            self.assertIn(k,code)
        for k in ('downloads.enqueue','dm.enqueue','dm.remove','prefs.edit','Files.delete','Files.move'):
            self.assertNotIn(k,code)
        self.assertFalse((n.ROOT/n.DEBUG/"QaSuccessorContinuation.kt").exists())
if __name__=="__main__":unittest.main(verbosity=2)
