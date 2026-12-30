#!/usr/bin/env python3
"""Independent retirement receipt oracle, no Android or mutable user data."""
import pathlib
import stat
import sys
import unittest
sys.path.insert(0,str(pathlib.Path(__file__).resolve().parents[1]/'native-consumer-qa'))
import observe as o

GEN='4b52fcaf-bbf7-46e1-b7c2-602d4de9efa0'
KEY=o.sha(b'head'); ORIGIN=o.sha(b'origin'); BANK=o.sha(b'bank')
P=(65070,100,1000,11,10,10100,61267)
D=(65070,101,1000,12,11,10100,61267)
PC=(65070,100,1001,100)
DC=(65070,101,1001,101)
AFTER=(65070,101,1001,103)

def stamp(t): return ' '.join(map(str,t)).encode()
def seal(lines):
    body=b'\n'.join(lines)+b'\n';return body+o.sha(body)+b'\n'
def file(raw, ctime, mode):
    return o.epoch.Physical(o.j.File(raw,(stat.S_IFREG|mode,*ctime[:2],len(raw),1,str(ctime[2]))),ctime,ctime)
def permit(g=GEN, key=KEY, origin=ORIGIN, bank=BANK, p=P, d=D, dc=DC):
    return seal([b'OWNER-RETIRE-PERMIT-1',g.encode(),key,origin,bank,stamp(p),stamp(d),stamp(dc)])

def parse(p=None, d=None, committed=False):
    p=p if p is not None else file(permit(),PC,0o400)
    if d is None: d=file(b'',DC,0o600)
    return o.retire_receipt(p,d,GEN,KEY,ORIGIN,BANK,committed)

class RetirementObserver(unittest.TestCase):
    def test_offer_binds_canonical_permit_and_live_ctime(self):
        expected=o.sha(b'OWNER-RETIRE-OFFER-1\n'+o.sha(permit())+b'\n'+stamp(PC)+b'\n')
        self.assertEqual((expected,P,D),parse())
        changed=(65070,100,1001,104)
        self.assertNotEqual(expected,parse(p=file(permit(),changed,0o400))[0])
    def test_wrong_generation_key_origin_or_bank_even_with_correct_checksum(self):
        for wrong in [permit(g='4b52fcaf-bbf7-46e1-b7c2-602d4de9efa1'),permit(key=BANK),permit(origin=KEY),permit(bank=ORIGIN)]:
            with self.assertRaises(AssertionError):parse(p=file(wrong,PC,0o400))
    def test_invalid_or_rewritten_blank(self):
        with self.assertRaises(AssertionError): parse(d=file(b'',AFTER,0o600))
        with self.assertRaises(AssertionError): parse(d=file(b'bad',DC,0o600))
    def test_stage_replacement_refused(self):
        with self.assertRaises(AssertionError): parse(p=file(permit(),(65070,102,1001,100),0o400))
        with self.assertRaises(AssertionError): parse(d=file(b'',(65070,102,1001,101),0o600))
    def test_committed_decision_has_same_inode_and_new_stamp(self):
        offer=parse()[0]
        decision=seal([b'OWNER-RETIRE-DECISION-1',GEN.encode(),KEY,ORIGIN,BANK,offer])
        self.assertEqual(offer,parse(d=file(decision,AFTER,0o400),committed=True)[0])
        with self.assertRaises(AssertionError): parse(d=file(decision,DC,0o400),committed=True)
        with self.assertRaises(AssertionError): parse(d=file(decision,AFTER,0o600),committed=True)
    def test_torn_or_substituted_commit_refused(self):
        offer=parse()[0]
        for raw in [b'',seal([b'OWNER-RETIRE-DECISION-1',GEN.encode(),KEY,ORIGIN,BANK,KEY]),seal([b'OWNER-RETIRE-DECISION-1',GEN.encode(),KEY,ORIGIN,BANK,offer])[:-3]]:
            with self.assertRaises(AssertionError):parse(d=file(raw,AFTER,0o400),committed=True)

if __name__=='__main__': unittest.main(verbosity=2)
