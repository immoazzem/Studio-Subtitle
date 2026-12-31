import unittest
from pathlib import Path
import roundtrip_prepare as gate

ROOT=Path(__file__).resolve().parents[2]

class Overlay(unittest.TestCase):
    def test_exact_original_pin_only_two_new_live_local_paths(self):
        files=gate.model_sources(ROOT)
        patched=gate.model_overlay(files)
        tiny=patched[gate.TINY]
        self.assertIn('http://127.0.0.1:37371/models/',tiny)
        self.assertEqual(tiny.count('http://127.0.0.1:37371/models/'),1)
        self.assertIn('base + "ja.tzf.gz"',tiny)
        self.assertIn('base + "silero_vad.onnx.gz"',tiny)
        self.assertIn('38_764_152L',tiny)
        self.assertIn('1_936_861L',tiny)
        self.assertIn('a45ae9ceefd835f445129186d305162ee40a2c7603b2c8bd762e4a51cbb303d7',tiny)
        self.assertIn('4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13',tiny)
        self.assertTrue(all('https://huggingface.co/' not in s and 'https://raw.githubusercontent.com/' not in s
                            for s in patched.values()))
        self.assertEqual(1,sum(s.count(gate.LIVE) for s in patched.values()))
        self.assertEqual(12,sum(s.count(gate.BLOCKED) for s in patched.values()))
    def test_unknown_or_changed_origin_inventory_refused(self):
        files=gate.model_sources(ROOT)
        bad=files.copy();bad[gate.TINY]=bad[gate.TINY].replace(gate.PINNED,'https://example.invalid/')
        with self.assertRaises(AssertionError):gate.model_overlay(bad)
        bad=files.copy();bad[gate.TINY]+=' val url="https://huggingface.co/extra"'
        with self.assertRaises(AssertionError):gate.model_overlay(bad)
        bad=files.copy();bad[gate.TINY]=bad[gate.TINY].replace('38_764_152L','38_764_151L')
        with self.assertRaises(AssertionError):gate.model_overlay(bad)
    def test_network_policy_forbids_cleartext_except_literal_loopback(self):
        import xml.etree.ElementTree as E
        root=E.fromstring(gate.NETWORK)
        self.assertEqual(root.find('base-config').get('cleartextTrafficPermitted'),'false')
        self.assertEqual(root.find('domain-config').get('cleartextTrafficPermitted'),'true')
        self.assertEqual([i.text for i in root.iter('domain')],['127.0.0.1'])
        ns='{http://schemas.android.com/apk/res/android}'
        activity=E.fromstring(gate.MANIFEST).find('./application/activity')
        self.assertEqual(activity.get(ns+'exported'),'false')
        self.assertEqual(activity.get(ns+'name'),'.QaTinyAsrSafActivity')

if __name__=='__main__':unittest.main(verbosity=2)
