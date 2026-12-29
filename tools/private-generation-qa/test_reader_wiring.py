#!/usr/bin/env python3
"""Exercise the exact disposable Kotlin transform on the real pinned Studio entry points."""
import hashlib,shutil,tempfile,unittest
from pathlib import Path
import reader_prepare as r
class WiringTest(unittest.TestCase):
    def setUp(self):
        self.tmp=tempfile.TemporaryDirectory();self.addCleanup(self.tmp.cleanup)
        self.d=Path(self.tmp.name)
        for p in (r.SPEECH,r.FACTORY,r.CONTROLLER):
            (self.d/p).parent.mkdir(parents=True,exist_ok=True);shutil.copyfile(r.prior.ROOT/p,self.d/p)
    def test_changes_only_disposable_real_model_entry(self):
        r.changes(self.d)
        s=(self.d/r.SPEECH).read_text()
        self.assertIn("qaLease=qaActive.acquire(PrivateGenerations.Opener",s)
        self.assertIn("if (singleQaFd) VerifiedModelCopy.verify(QaFdInput(fd.fileDescriptor)",s)
        self.assertIn("} else for(location in locations(primary,legacy,pin))",s)
        self.assertIn("qaActive.bind(h.fd,checkNotNull(selectedDigest))",s)
        self.assertIn("qaActive?.clear()",s)
        self.assertIn("QaReaderControls(owned.readers)",(self.d/r.FACTORY).read_text())
        self.assertTrue(all((self.d/r.prior.DEBUG/name).is_file() for name in r.EXTRA))
        self.assertEqual(hashlib.sha256((r.prior.ROOT/r.SPEECH).read_bytes()).hexdigest(),r.TARGETS[r.SPEECH])
    def test_retirement_exposure_uses_a_single_held_lease_and_explicit_action(self):
        r.changes(self.d)
        s=(self.d/r.SPEECH).read_text()
        self.assertIn("var qaLease: PrivateGenerations.ReadLease<Held>? = null",s)
        self.assertIn("qaLease=qaActive.acquire(PrivateGenerations.Opener",s)
        self.assertIn("opened=checkNotNull(qaLease).value()",s)
        self.assertIn("try { cleanup(dir) } finally",s)
        self.assertIn("if (qaLease != null) checkNotNull(qaLease).close()",s)
        self.assertIn("else held.asReversed().forEach{it.close()}",s)
        self.assertIn("QaRetireControl(owned.retirement)",(self.d/r.FACTORY).read_text())
        self.assertIn("val retirement = QaRetireAction(ctx.applicationContext,prefs)",(self.d/r.CONTROLLER).read_text())
        self.assertIn("QaRetireAction.kt",r.EXTRA)
    def test_refuses_inexact_production_source_before_touch(self):
        p=self.d/r.SPEECH;p.write_text(p.read_text()+"\n")
        before=(self.d/r.FACTORY).read_bytes()
        with self.assertRaises(ValueError):r.changes(self.d)
        self.assertEqual(before,(self.d/r.FACTORY).read_bytes())
    def test_prior_method_shape_required(self):
        with self.assertRaises(ValueError):r.speech("missing actual installed-model code")
if __name__=="__main__":unittest.main(verbosity=2)
