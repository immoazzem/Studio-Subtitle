"""No Android fixture output: directly check the disposable Java/Kotlin source transform."""
from pathlib import Path
import unittest
import sys
Q=Path(__file__).resolve().parent
ROOT=Q.parents[1]
sys.path.insert(0,str(Q))
import retirement_overlay as ov
MAIN=ROOT/"app/src/main/java/com/studiosubtitle"

class Wiring(unittest.TestCase):
    def test_ordinary_open_writer_and_release_remain_retirement_blocked(self):
        raw=ov.admission_slot((MAIN/"ExclusiveTransferSlot.java").read_text())
        for start,end in (("BoundModelJob open(", "interface OwnedStep"),("void withOwnedWriter(","void release("),("void release(", None)):
            part=raw[raw.index(start):]
            if end is not None: part=part[:part.index(end)]
            self.assertIn("requireNoRetirement()",part,start)
        self.assertIn("unknownJobInventory",raw)
        self.assertNotIn("Files.delete",raw[raw.index("void qaRetirement("):])

    def test_only_fixed_provider_can_use_handoff_for_initial_enqueue(self):
        raw=ov.transfer((MAIN/"StudioModelTransfer.kt").read_text())
        self.assertEqual(1,raw.count("admission.qaRetiredProvider"))
        self.assertIn('if (models.size == 1 && qaProvider(models.single()))',raw)
        self.assertIn('m.name=="qa-retirement-provider.bin"',raw)
        self.assertIn('m.url=="http://127.0.0.1:37371/retirement-provider"',raw)
        self.assertIn('m.bytes==4194304L',raw)
        self.assertIn('342928e7f6607489ad263aa27da11204fabc837f9a545cdf2cf7c3679ae900ef',raw)
        self.assertEqual(1,raw.count("if (continueOnly) StudioOwnedFixtureFactory.legacyWrite"))
        self.assertIn("else admission.legacy { enqueueMissing",raw)

    def test_legacy_idle_inventory_is_inside_admission_for_new_provider(self):
        s=ov.model_admission((MAIN/"StudioModelAdmission.kt").read_text())
        self.assertIn('slot.qaRetiredProvider({ requireLegacyIdle() }, { enqueue() })',s)
        self.assertIn('fun legacy(enqueue:()->Unit) { inDefaultProcess();slot.legacy',s)

if __name__=="__main__":unittest.main(verbosity=2)
