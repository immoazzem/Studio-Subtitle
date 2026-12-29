#!/usr/bin/env python3
"""Independent retirement readback controls; no simulated Android result."""
import os
import unittest
import journey as j
import retirement_journey as r
from test_journey import ObserverControls, JOB, OLDREF, NEWREF

class RetirementObserver(ObserverControls):
    def setUp(self):
        super().setUp()
        self.stage()
        self.registration=self.observe()
        self.commit();self.settle()
        self.before={name:self.record(j.DIR+"/"+name) for name in j.entries(j.DIR)}
        self.old=self.store/j.path_for(OLDREF)
        self.new=self.store/j.path_for(NEWREF)
        self.ready=self.store/"retire.ready"
        self.intent=self.store/"retire.intent"
        self.retired=self.store/"retired"
        self.witness=self.store/"retire.witness"
    def observe_retire(self,phase,witness=None):
        return r.exact_retirement(JOB,OLDREF,self.registration,self.before,phase,witness)
    def create_intent(self):
        self.ready.rename(self.intent)
    def test_exact_three_boundaries_and_same_receipt(self):
        self.create_intent();w=self.observe_retire("INTENT")
        self.old.unlink();self.assertEqual(w,self.observe_retire("UNLINKED",w))
        self.intent.rename(self.retired);self.assertEqual(w,self.observe_retire("RETIRED",w))
    def test_premature_unlink_is_not_intent(self):
        self.create_intent();self.old.unlink()
        with self.assertRaises(AssertionError):self.observe_retire("INTENT")
    def test_unlinked_requires_absence(self):
        self.create_intent()
        with self.assertRaises(AssertionError):self.observe_retire("UNLINKED")
    def test_unknown_inventory_refused(self):
        self.create_intent();self.write("unknown",b"not registered")
        with self.assertRaises(AssertionError):self.observe_retire("INTENT")
    def test_active_generation_never_removed(self):
        self.create_intent();self.old.unlink();self.new.unlink()
        with self.assertRaises(AssertionError):self.observe_retire("UNLINKED")
    def test_same_body_replacement_active_refused(self):
        self.create_intent();self.old.unlink()
        self.write("temp",j.BODY);os.replace(self.store/"temp",self.new)
        with self.assertRaises(AssertionError):self.observe_retire("UNLINKED")
    def test_same_bytes_and_hardlinks_but_wrong_registered_inode_refused(self):
        self.create_intent();body=self.intent.read_bytes()
        # Allocate replacement while original inode still pinned by both names.
        self.write("temp",body);(self.store/"temp").chmod(0o400)
        self.witness.unlink();os.replace(self.store/"temp",self.intent)
        os.link(self.intent,self.witness)
        with self.assertRaises(AssertionError):self.observe_retire("INTENT")
    def test_same_bytes_but_single_link_replacement_intent_refused(self):
        self.create_intent();self.write("temp",self.intent.read_bytes());(self.store/"temp").chmod(0o400)
        os.replace(self.store/"temp",self.intent)
        with self.assertRaises(AssertionError):self.observe_retire("INTENT")
    def test_noncanonical_bad_or_stale_status_refused(self):
        r.status(b"1042 BUSY\n","1042","BUSY")
        for raw in (b"1043 BUSY\n",b"1042 busy\n",b"1042 BUSY",b"01042 BUSY\n",b"1042 REFUSED\n",b"1042 BUSY\n\n"):
            with self.subTest(raw=raw),self.assertRaises(AssertionError):r.status(raw,"1042","BUSY")

if __name__=="__main__":
    suite=unittest.TestSuite(RetirementObserver(name) for name in unittest.defaultTestLoader.getTestCaseNames(RetirementObserver) if name in RetirementObserver.__dict__)
    raise SystemExit(0 if unittest.TextTestRunner(verbosity=2).run(suite).wasSuccessful() else 1)
