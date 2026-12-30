"""Source-only wiring controls; the actual Activity/lease/identity tests run on Android."""
import unittest
import native_prepare as n
import retirement_overlay as r
MAIN=n.ROOT/n.MAIN
class Wiring(unittest.TestCase):
    def setUp(self):
        self.s=n.successor_observation(r.transfer((MAIN/"StudioModelTransfer.kt").read_text()))
        self.a=n.successor_admission(r.model_admission((MAIN/"StudioModelAdmission.kt").read_text()))
        self.w=n.successor_watcher(n.trace_final_refresh((MAIN/"StudioJobs.kt").read_text()))
    def test_old_continue_only_still_held_and_cold_candidate_requires_exact_pin(self):
        gate=self.s.split("val qaLease=",1)[1].split("if (!continueOnly)",1)[0]
        self.assertIn("!continueOnly || models.size!=1 || !qaProvider(models.single()) || replace.isNotEmpty()",gate)
        self.assertIn("if(qaLease==null && continueOnly) StudioOwnedFixtureFactory.legacyWrite",gate)
        self.assertIn("QaSuccessorContinuation.enter()",gate)
        self.assertIn("admission.qaRetiredColdSuccessor(it)",gate)
        self.assertNotIn("enqueueMissing",gate)
    def test_candidate_no_enqueue_and_complete_grant_held_through_publication(self):
        gate=self.a.split("internal fun qaRetiredColdSuccessor(",1)[1].split("fun acquireOwned",1)[0]
        self.assertIn("inDefaultProcess()",gate)
        self.assertIn("slot.qaRetiredProvider({ grant=QaSuccessorContinuation.bind(ctx,models,lease) }, { Unit })",gate)
        self.assertNotIn("enqueue",gate)
        observer=self.s.split("private suspend fun observe",1)[1].split("private fun label",1)[0]
        self.assertLess(observer.index("qaCurrent()\n        val id = trackedId(model)"),observer.index("val staged = stagedFile(model)"))
        self.assertLess(observer.index("id!=qaGrant.id"),observer.index("val staged = stagedFile(model)"))
        self.assertIn("qaCurrent()\n            val row = lookup(id)",observer)
        self.assertIn("qaCurrent()\n                            if (!publish(destination))",observer)
        self.assertIn("if(qaGrant!=null)throw ExclusiveTransferSlot.Held(reason)",observer)
        self.assertEqual(1,observer.count("finishFailure("))
        self.assertIn("finally { if(qaLease!=null)QaSuccessorContinuation.leave(qaLease) }",self.s)
    def test_disposable_full_grant_identity_single_instance_and_no_mutations(self):
        code=(n.Q/"QaSuccessorContinuation.kt").read_text()
        for k in ('id>0L','UUID.fromString(token).toString()==token','diskJournal(xml)==journal','!c.moveToNext()','STATUS_RUNNING','STATUS_SUCCESSFUL','COLUMN_LOCAL_URI','identity(after)==identity(before)','lease===active','grant===bound','snapshot(ctx,models)}==current.evidence','BoundModelJob.digest(bytes)','retirement(root)==originalRetirement','studio-transfer-retire-permit','studio-transfer-retire-decision','studio-model-owner-v1'):
            self.assertIn(k,code)
        for k in ('downloads.enqueue','dm.enqueue','dm.remove','prefs.edit','Files.delete','Files.move'):
            self.assertNotIn(k,code)
        self.assertFalse((n.ROOT/n.DEBUG/"QaSuccessorContinuation.kt").exists())
    def test_fixture_catalog_only_cold_restore_actual_viewmodel_fetch(self):
        self.assertIn("val catalog = qaRestoreCatalog()",self.w)
        self.assertIn("if (saved != null || transfers.hasPending(catalog)) watchModels(restore = true, parked = saved)",self.w)
        self.assertIn("} else if (restore) qaRestoreCatalog() else files",self.w)
        self.assertIn("qaColdSuccessor = restore && observeOnly && control.ticket==null",self.w)
        self.assertIn("authorized==listOf(QaSuccessorContinuation.model)",self.w)
        self.assertIn("private fun downloadCatalog() = studioBackupCatalog()",self.w)
        test=(n.Q/"NativeConsumerJourneyTest.kt").read_text().split("@Test fun continueRetiredSuccessorAfterKill()",1)[1]
        live=test.split("ActivityScenario.launch(MainActivity::class.java).use {",1)[1].split("private inner class ProviderPeer",1)[0]
        self.assertIn('tap("Pipeline")',live)
        self.assertIn('show("Downloading qa-retirement-provider")',live)
        self.assertIn('show("Stop downloads")',live)
        self.assertIn('fail("a competing observer acquired the exact active successor")',live)
        self.assertEqual(1,live.count("StudioModelTransfer(app,disk.models).fetch("))
if __name__=="__main__":unittest.main(verbosity=2)
