#!/usr/bin/env python3
"""Host controls for failure evidence only; no mocked Android result."""
import stat
import hashlib
from types import SimpleNamespace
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
    def test_single_retained_ready_is_observed_not_durable_stage(self):
        v=f.describe(self.known(),JOB,OLDREF)
        self.assertEqual(v["pointer"],"OLD")
        self.assertEqual(v["target"],"EXACT_NEW")
        self.assertEqual(v["receipt"],"SINGLE_SEALED_MARKER")
        self.assertEqual(v["pre_pointer"],"ABSENT")
        self.assertEqual(v["stage_shape"],"INCOMPLETE")
    def test_receipt_copy_not_witness(self):
        known=self.known();known["retire.witness"]=known["retire.ready"]._replace(identity=(0o100400,17,19,len(known["retire.ready"].body),1,"123"))
        self.assertEqual(f.describe(known,JOB,OLDREF)["receipt"],"MISMATCH")
    def test_single_marker_and_pointer_do_not_alone_claim_durability(self):
        known=self.known()
        known["pointer.next"]=self.file(b"PG-ACTIVE-1\n"+NEWREF,7)
        known["retire.issuance"]=self.file(b"some issuance",8)
        v=f.describe(known,JOB,OLDREF)
        self.assertEqual(v["receipt"],"SINGLE_SEALED_MARKER")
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

    def test_external_log_context_triplet_exact_pid_and_canonical_numbers(self):
        owner=b"17 12 120 2 3 10123 61267";sql=b"17 13 121 3 4 10123 61267";pin=b"1"*64
        lines=lambda pid,o=owner,d=sql,h=pin:"\n".join(f"12-29 17:30:00.000  {pid}  1235 I OwnedPubDiag: CONTEXT_{key}={value.decode()}" for key,value in (("OWNER",o),("SQLITE",d),("SHA",h)))
        self.assertEqual(j.parse_external_log(lines("1234"),"1234"),(owner,sql,pin))
        for raw in (lines("1235"),lines("1234",o=owner.replace(b" 12 ",b" 012 ")),lines("1234",h=b"A"*64),lines("1234")+"\n"+lines("1234",h=b"2"*64)):
            with self.subTest(raw=raw),self.assertRaises(AssertionError):j.parse_external_log(raw,"1234")
    def test_external_hash_binds_original_bytes_stamps_size_and_owner_rename(self):
        owner=self.file(j.pipeline.marker_expected(JOB),12,mode=0o100600)
        sql=self.file(b"synthetic file bytes",13,mode=0o100600)
        owner_stamp=b"17 12 120 2 3 10123 61267";sql_stamp=b"17 13 121 3 4 10123 61267"
        sha=lambda b:hashlib.sha256(b).hexdigest().encode()
        expected=sha(b"\n".join([b"PG-EXTERNAL-1",JOB.encode(),owner_stamp,sql_stamp,str(len(sql.body)).encode(),sha(owner.body),sha(sql.body)])+b"\n")
        triplet=(owner_stamp,sql_stamp,expected)
        with patch.object(j,"exact_record",return_value=owner),patch.object(j,"record",return_value=sql),patch.object(j,"owner_uid",return_value=10123),patch.object(j,"birthtime",return_value=None):
            self.assertEqual(j.verify_external_context(JOB,SimpleNamespace(blob=sql.body),triplet),expected)
            self.assertEqual(j.verify_external_context(JOB,SimpleNamespace(blob=sql.body),triplet,True),expected)
            for bad in ((owner_stamp,sql_stamp,b"0"*64),(owner_stamp.replace(b" 12 ",b" 14 "),sql_stamp,expected),(owner_stamp,sql_stamp.replace(b" 10123 ",b" 10124 "),expected)):
                with self.assertRaises(AssertionError):j.verify_external_context(JOB,SimpleNamespace(blob=sql.body),bad)
            with self.assertRaises(AssertionError):j.verify_external_context(JOB,SimpleNamespace(blob=b"changed"),triplet)

if __name__=="__main__":unittest.main(verbosity=2)
