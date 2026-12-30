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
        self.assertLess(observer.index("qaCurrent()\n        val id = qaGrant?.id ?: trackedId(model)"),observer.index("val staged = stagedFile(model)"))
        self.assertLess(observer.index("preferences.getLong(model.name,-1L)!=id"),observer.index("val staged = stagedFile(model)"))
        self.assertIn("qaCurrent()\n            val row = lookup(id)",observer)
        self.assertIn("qaCurrent()\n                            if (!publish(destination))",observer)
        self.assertIn("if(qaGrant!=null)throw ExclusiveTransferSlot.Held(reason)",observer)
        self.assertEqual(1,observer.count("finishFailure("))
        self.assertIn("finally { if(qaLease!=null)QaSuccessorContinuation.leave(qaLease) }",self.s)
    def test_disposable_full_grant_identity_single_instance_and_narrow_mutation(self):
        code=(n.Q/"QaSuccessorContinuation.kt").read_text()
        for k in ('r.id>0L','UUID.fromString(token).toString()==token','diskJournal(xml)==journal','need(rows.isEmpty())','need(rows.size==1)','STATUS_RUNNING','STATUS_SUCCESSFUL','COLUMN_LOCAL_URI','identity(after)==identity(before)','lease===active','grant===bound','snapshot(ctx,models)}==current.evidence','BoundModelJob.digest(bytes)','retirement(root)==originalRetirement','studio-transfer-retire-permit','studio-transfer-retire-decision','studio-model-owner-v1'):
            self.assertIn(k,code)
        for k in ('downloads.enqueue','dm.enqueue','dm.remove','Files.delete','Files.move'):
            self.assertNotIn(k,code)
        self.assertEqual(1,code.count('prefs.edit()'))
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
    def test_real_binder_boundary_between_both_real_commits(self):
        prep=self.s.index('putLong(model.name, AWAITING_ANDROID_ID)')
        enqueue=self.s.index('val id = downloads.enqueue(request)',prep)
        hook=self.s.index('if(qaProvider(model))QaPreparingBoundary.afterEnqueue(id,token)',enqueue)
        persist=self.s.index('check(preferences.edit().putLong(model.name, id).commit())',hook)
        self.assertLess(prep,enqueue);self.assertLess(enqueue,hook);self.assertLess(hook,persist)
        self.assertTrue(self.s[enqueue:hook].endswith('\n            '))
        boundary=(n.Q/'QaPreparingBoundary.kt').read_text()
        self.assertIn('fun afterEnqueue(id:Long,token:String):Nothing',boundary)
        self.assertNotIn('noRelease.countDown()',boundary)
        for wrong in ('SharedPreferences','writeText','fun release','File(','Process.killProcess'):
            self.assertNotIn(wrong,boundary)
    def test_only_requalification_may_promote_and_must_verify_after(self):
        code=(n.Q/"QaSuccessorContinuation.kt").read_text()
        fn=code.split('fun bind(',1)[1].split('private fun verifyPromotion(',1)[0]
        steps=['val owner=owner(lease)','val before=snapshot(ctx,models)','if(before.journal.entries[NAME]!=PREPARING)',
               'need(snapshot(ctx,models)==before)','need(prefs.all==before.journal.entries)',
               'prefs.edit().putLong(NAME,before.id).commit()', 'val after=snapshot(ctx,models)',
               'verifyPromotion(before,after)','issued(owner,e)']
        self.assertEqual(sorted(fn.index(x) for x in steps),[fn.index(x) for x in steps])
        for term in ['before.copy(journal=after.journal)==after','after.journal.entries==before.journal.entries + (NAME to before.id)',
                     'after.journal.witness.digest!=before.journal.witness.digest']:
            self.assertIn(term,code)
    def test_read_only_negatives_do_not_promote_or_select_instead_of_activity(self):
        test=(n.Q/'NativeConsumerJourneyTest.kt').read_text().split('fun continueRetiredSuccessorAfterKill()',1)[1]
        pre=test.split('ActivityScenario.launch(MainActivity::class.java)',1)[0]
        self.assertIn('qaPreviewPreparing(stale)',pre)
        self.assertIn('assertPreparingRefusals(app,disk.models)',pre)
        self.assertIn('assertArrayEquals(rawPreparing',pre)
        self.assertNotIn('.qaRetiredColdSuccessor(',pre)
        code=(n.Q/'QaSuccessorContinuation.kt').read_text()
        self.assertIn('slot.qaRetiredProvider({ grant=QaSuccessorContinuation.previewPreparing(ctx,models,lease) }, { Unit })',self.a)
        qual=code.split('private fun exactRow(',1)[1].split('private fun snapshot(',1)[0]
        for term in ['need(rows.size==1)','r.id>0L','stored==PREPARING || stored==r.id','r.total==TOTAL',
                     'r.uri==URL','r.description==','r.local==stageUri']:
            self.assertIn(term,qual)
        neg=code.split('fun assertPreparingRefusals',1)[1]
        self.assertNotIn('prefs.edit',neg)
        self.assertIn('refused{emptyList()}',neg)
        self.assertIn('refused{it+it.single().copy(',neg)
        self.assertIn('need(snapshot(ctx,models)==baseline)',neg)
    def test_provider_snapshot_binds_physical_file_using_read_only_fd(self):
        code=(n.Q/'QaSuccessorContinuation.kt').read_text()
        witness=code.split('private fun stageStat(',1)[1].split('private fun directoryIdentity',1)[0]
        for term in ['Os.lstat','O_RDONLY','O_NOFOLLOW','Os.fstat','Os.close','identity']:
            self.assertIn(term,witness)
        self.assertNotIn('O_CREAT',witness)
if __name__=="__main__":unittest.main(verbosity=2)
