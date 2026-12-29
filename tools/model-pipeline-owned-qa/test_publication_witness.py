#!/usr/bin/env python3
"""Host regressions for fixed-slot and PID-filtered publication diagnostics."""
import hashlib
from pathlib import Path
import tempfile
import unittest

import publication_journey as witness


class WitnessTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.reads = []

    def stat(self, path):
        try:
            st = (self.root/path).lstat()
        except FileNotFoundError:
            return None
        return (st.st_mode, st.st_dev, st.st_ino, st.st_size, st.st_nlink)

    def read(self, path, maximum):
        self.reads.append((path, maximum))
        with (self.root/path).open('rb') as f:
            return f.read(maximum)

    def probe(self, path, expected, cap=None):
        return witness.fixed_file(path, expected, len(expected) if cap is None else cap, self.stat, self.read)

    def test_fixed_file_identity_and_digest(self):
        f = self.root/'fixed'; f.write_bytes(b'abc')
        entry = self.probe('fixed', b'abc')
        self.assertEqual(entry['state'], 'regular')
        self.assertEqual(entry['sha256'], hashlib.sha256(b'abc').hexdigest())
        self.assertTrue(entry['exact'])
        self.assertEqual(entry['inode'], f.stat().st_ino)
        f.write_bytes(b'xyz')
        wrong = self.probe('fixed', b'abc')
        self.assertFalse(wrong['exact'])
        self.assertNotEqual(wrong['sha256'], entry['sha256'])
        f.rename(self.root/'old'); f.write_bytes(b'abc')
        foreign = self.probe('fixed', b'abc')
        self.assertTrue(foreign['exact'])
        self.assertNotEqual(foreign['inode'], entry['inode'])

    def test_missing_symlink_and_oversize_do_not_read(self):
        self.assertEqual(self.probe('fixed', b'abc')['state'], 'absent')
        f = self.root/'fixed'; target = self.root/'outside'; target.write_bytes(b'abc')
        f.symlink_to(target)
        self.assertEqual(self.probe('fixed', b'abc')['state'], 'nonregular')
        f.unlink(); f.write_bytes(b'abcd')
        self.assertEqual(self.probe('fixed', b'abc')['state'], 'oversize')
        self.assertEqual(self.reads, [])

    def test_length_limited_even_when_file_changes(self):
        f = self.root/'fixed'; f.write_bytes(b'abc')
        def race(path, cap):
            f.write_bytes(b'abcd')
            return self.read(path, cap)
        entry = witness.fixed_file('fixed', b'abc', 3, self.stat, race)
        self.assertEqual(entry['state'], 'unstable')
        self.assertEqual(self.reads, [('fixed', 4)])

    def test_snapshot_failure_not_mask_other_probe(self):
        def fail(): raise OSError('private outside name')
        result = witness.collect_probes({'known_failure': fail, 'known_success': lambda: 4})
        self.assertEqual(result, {'known_failure': {'error': 'OSError'}, 'known_success': 4})

    def test_comparison_rejects_missing_pin_and_substitute_inode(self):
        fixed=self.root/'fixed'; fixed.write_bytes(b'abc')
        old=self.probe('fixed',b'abc')
        before={key:old for key in ('target','owner','sqlite','external_sentinel','legacy_sentinel')}
        self.assertTrue(all(witness.compare_snapshot(before,before).values()))
        fixed.rename(self.root/'original'); fixed.write_bytes(b'abc')
        substitute=self.probe('fixed',b'abc')
        after=before | {'target':substitute, 'sqlite':{'state':'absent'}, 'owner':{'error':'OSError'}}
        self.assertEqual(witness.compare_snapshot(before,after), {'target':False,'owner':False,'sqlite':False,'external_sentinel':True,'legacy_sentinel':True})

    def test_inventory_only_counts_unknown_and_does_not_read(self):
        (self.root/'fixed').write_bytes(b'a')
        (self.root/'unknown name').write_bytes(b'not a fixture')
        (self.root/'foreign').symlink_to(self.root/'unknown name')
        entries=[self.probe('fixed',b'a'),self.probe('absent',b'a')]
        self.assertEqual(witness.count_unknown(len(list(self.root.iterdir())), entries),2)
        self.assertEqual(self.reads,[('fixed',2)])
        self.assertEqual(witness.count_unknown(5, [{'state':'absent'}, {'state':'regular'}, {'state':'nonregular'}]), 3)
        self.assertIsNone(witness.count_unknown(2, [{'error':'OSError'}]))
        self.assertIsNone(witness.count_unknown(0, [{'state':'regular'}]))

    def test_controlled_phase_validation_rejects_only_missing_trace_as_expected_red(self):
        trace={'ui':['HELD'],'diagnostic':[]}
        with self.assertRaises(witness.MissingPhaseTrace):
            witness.require_controlled_trace(trace)
        with self.assertRaises(AssertionError) as other:
            witness.require_controlled_trace({'ui':['NONE'],'diagnostic':[]})
        self.assertNotIsInstance(other.exception,witness.MissingPhaseTrace)
        with self.assertRaises(AssertionError) as other:
            witness.require_controlled_trace({'ui':['HELD'],'diagnostic':['PHASE=ENTRY']})
        self.assertNotIsInstance(other.exception,witness.MissingPhaseTrace)
        witness.require_controlled_trace({'ui':['HELD'],'diagnostic':['PHASE='+p for p in
            'ENTRY OWNER_HINT LEASE REOPEN_SQL CHECK_ID OWNER_PIN SLOT_STATE'.split()]+['REFUSE=SLOT_STATE TYPE=IOException ROOT=IOException']})

    def test_audit_requires_exact_enforcing_link_denial_and_fixture_correlation(self):
        g='12345678-1234-1234-1234-123456789abc'
        name='candidate-'+g+'.part'
        sample='W/auditd( 99): avc: denied { link } for pid=42 name="'+name+'" ino=567 tclass=file permissive=0'
        log='\n'.join([sample, sample.replace('pid=42','pid=420'),sample.replace('permissive=0','permissive=1'),sample.replace('{ link }','{ read }'),sample.replace('tclass=file','tclass=dir'),sample.replace('W/auditd','W/other'),sample.replace(name,'other'),sample.replace(name,'other').replace('ino=567','ino=678')])
        self.assertEqual(witness.parse_audit(log,'42',g,567), {'enforcing_denial_observed':True,'matching_records':2})
        self.assertEqual(witness.parse_audit(log,'43',g,567), {'enforcing_denial_observed':False,'matching_records':0})

    def test_only_allowlisted_target_pid_events(self):
        log = '''I/OwnedPubDiag( 41): PHASE=ENTRY
I/OwnedPubDiag( 42): PHASE=ENTRY
I/OwnedPubDiag( 42): PHASE=OWNER_HINT
I/OwnedPubUI( 42): UI=HELD
I/OwnedPubUI( 41): UI=WAIT
I/OwnedPubDiag( 42): PHASE=private-path
I/OwnedPubDiag( 42): REFUSE=SLOT_STATE TYPE=IOException ROOT=IOException
I/OwnedPubDiag( 42): REFUSE=SLOT_STATE TYPE=/tmp/private ROOT=IOException
I/OwnedPubUI( 42): UI=HELD,VERIFIED
'''
        parsed = witness.parse_trace(log, '42')
        self.assertEqual(parsed, {'diagnostic':['PHASE=ENTRY','PHASE=OWNER_HINT','REFUSE=SLOT_STATE TYPE=IOException ROOT=IOException'], 'ui':['HELD']})
        self.assertEqual(witness.parse_trace(log,'43'), {'diagnostic':[], 'ui':[]})


if __name__ == '__main__':
    unittest.main()
