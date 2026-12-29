"""Host-only controls for strict acknowledgment, paths and crash recognition."""
import importlib.util
import unittest
from pathlib import Path
spec=importlib.util.spec_from_file_location("discard_controller",Path(__file__).with_name("run.py"))
run=importlib.util.module_from_spec(spec)
spec.loader.exec_module(run)

class ControllerTest(unittest.TestCase):
    G="12345678-1234-1234-1234-123456789abc"
    OTHER="22345678-1234-1234-1234-123456789abc"

    def test_ack_requires_exact_generation_pid_and_extent(self):
        self.assertEqual(run.ack_pid(f"24 {self.G} 4194304", self.G, 4194304, ["24"]), "24")
        for text,pids in [
            (f"24 {self.OTHER} 4194304",["24"]),
            (f"24 {self.G} 1",["24"]),
            (f"24 {self.G} 4194304",["24","25"]),
            (f"24 {self.G} 4194304",["25"]),
            (f"24 {self.G} 4194304\nextra",["24"]),
        ]:
            self.assertIsNone(run.ack_pid(text,self.G,4194304,pids))

    def test_only_actual_crash_result_is_accepted(self):
        self.assertTrue(run.crashed("INSTRUMENTATION_RESULT: shortMsg=Process crashed"))
        self.assertFalse(run.crashed("INSTRUMENTATION_RESULT: shortMsg=Process crashed\nOK (1 test)"))
        self.assertFalse(run.crashed("FAILURES!!!"))

    def test_probe_path_enforces_private_fixture_allowlist(self):
        base="no_backup/studio-model-job-"+self.G
        for p in [base+"/writer.lock",base+"/chunks.sqlite",base+"/qa-discard.intent",base+"/independent.sentinel",run.EXTERNAL,run.INTERNAL]:
            self.assertEqual(p,run.allowed_path(p))
        for p in [base+"/../writer.lock",base+"/random",base+"/qa-discard.intent/other", "/sdcard/private","files/scale-kill"]:
            with self.assertRaises(ValueError):
                run.allowed_path(p)

if __name__=="__main__":
    unittest.main()
