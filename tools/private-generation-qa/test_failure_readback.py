#!/usr/bin/env python3
"""Host controls for failure evidence only; no mocked Android result."""
import stat
import unittest
from unittest.mock import patch
import journey as j
import failure_readback as f
from test_journey import JOB,OLDREF,NEWREF

class Controls(unittest.TestCase):
    oldname=j.path_for(OLDREF)
    newname=j.path_for(NEWREF)
    def file(self,body,ino,links=1,mode=0o100400):
        return j.File(body,(mode,17,ino,len(body),links,"123"))
    def known(self):
        ready=b"PG-RETIRE-1\n"+JOB.encode()+b"\n"+OLDREF+NEWREF
        return {"base.owner":self.file(b"PG-BASE-1\n"+OLDREF,1),
                "active":self.file(b"PG-ACTIVE-1\n"+OLDREF,2),
                self.oldname:self.file(j.OLD,3),"operation":self.file(b"PG-OP-1\n"+JOB.encode()+b"\n"+OLDREF+NEWREF,4),
                self.newname:self.file(j.BODY,5),"retire.ready":self.file(ready,6)}
    def test_unpaired_retained_ready_is_observed_not_durable_stage(self):
        v=f.describe(self.known(),JOB,OLDREF)
        self.assertEqual(v["pointer"],"OLD")
        self.assertEqual(v["target"],"EXACT_NEW")
        self.assertEqual(v["receipt"],"UNPAIRED_READY")
        self.assertEqual(v["pre_pointer"],"ABSENT")
        self.assertEqual(v["stage_shape"],"INCOMPLETE")
    def test_receipt_copy_not_witness(self):
        known=self.known();known["retire.witness"]=known["retire.ready"]._replace(identity=(0o100400,17,19,len(known["retire.ready"].body),1,"123"))
        self.assertEqual(f.describe(known,JOB,OLDREF)["receipt"],"MISMATCH")
    def test_exact_pair_and_pointer_do_not_alone_claim_durability(self):
        known=self.known();x=known["retire.ready"]
        known["retire.ready"]=known["retire.witness"]=x._replace(identity=(0o100400,17,6,len(x.body),2,"123"))
        known["pointer.next"]=self.file(b"PG-ACTIVE-1\n"+NEWREF,7)
        known["retire.issuance"]=self.file(b"some issuance",8)
        v=f.describe(known,JOB,OLDREF)
        self.assertEqual(v["receipt"],"EXACT_PAIR")
        self.assertEqual(v["stage_shape"],"ALL_PUBLICATION_FILES_PRESENT_NOT_VALIDATED")
    def test_invalid_job_or_object_never_identifies_successor(self):
        known=self.known();known["operation"]=self.file(b"PG-OP-1\n"+b"0"*36+b"\n"+OLDREF+NEWREF,4)
        self.assertEqual(f.describe(known,JOB,OLDREF)["target"],"UNCONFIRMED")
    def test_unknown_and_noncanonical_names_never_read(self):
        readable,unknown=f.safe_names(["writer.lock",self.oldname,"../../x","g-INVALID.bin","unknown",self.newname])
        self.assertEqual(readable,{"writer.lock",self.oldname,self.newname})
        self.assertEqual(unknown,3)
    def test_excess_or_repeated_inventory_fails_closed(self):
        for names in (["x"]*20,["writer.lock","writer.lock"]):
            with self.assertRaises(AssertionError):f.safe_names(names)
    def test_log_filter_only_approved_bounded_diagnostic(self):
        content="12-29 17:30:00.000  1234  1235 I OwnedPubDiag: STORE=LINK_ENTER\n12-29 17:30:00.001  1234  1235 I Other: SECRET\n"
        out=f.filter_log(content)
        self.assertEqual(out,[("1234","OwnedPubDiag","STORE=LINK_ENTER")])

if __name__=="__main__":unittest.main(verbosity=2)
