"""Source-boundary checks only. The independent Android/peer test is the behavior oracle."""
from pathlib import Path
import subprocess,unittest
R=Path(__file__).resolve().parents[2]
SRC="app/src/main/java/com/studiosubtitle/"
BASE="b6009e93abaff7da92f2a2516d141bf0aa34f8dc"
def text(path):return (R/path).read_text() if (R/path).exists() else ""
def old(path):return subprocess.check_output(["git","show",BASE+":"+path],cwd=R,text=True)
class Boundary(unittest.TestCase):
 def test_existing_pipeline_vm_dispatches_only_selected_development_route(self):
  vm=text(SRC+"StudioJobs.kt").split("fun modelSetup(",1)[1].split("fun trackRunningJob(",1)[0]
  self.assertIn("ownedPipeline",vm,"real modelSetup has no owned selection route")
  self.assertLess(vm.index("ownedPipeline"),vm.index("watchModels("))
  self.assertIn("vm.modelSetup()",text(SRC+"MainActivity.kt"))
 def test_release_factory_cannot_select_worker(self):
  s=text("app/src/release/java/com/studiosubtitle/StudioOwnedFixtureFactory.kt")
  self.assertIn("StudioOwnedPipeline? = null", s,"release has no verifiable null-only route")
  self.assertNotIn("getSharedPreferences",s)
  self.assertNotIn("OwnedFixtureWorker",s)
 def test_public_catalog_unchanged(self):
  p=SRC+"StudioJobs.kt"
  def catalog(s):
   a=s.index("object StudioModels");return s[a:s.index("\n}",a)+2]
  self.assertEqual(catalog(old(p)),catalog(text(p)))
 def test_real_legacy_location_guarded(self):
  code=text(SRC+"StudioModelAdmission.kt")
  self.assertIn('"studio/models"',code,"owned claim did not inspect actual StudioStore.legacyModels")
 def test_backup_and_stale_legacy_actions_check_owner(self):
  self.assertGreaterEqual(text(SRC+"StudioModelBackup.kt").count("StudioOwnedFixtureFactory.legacyWrite("),2)
  self.assertGreaterEqual(text(SRC+"StudioModelTransfer.kt").count("StudioOwnedFixtureFactory.legacyWrite("),2)
if __name__=="__main__":unittest.main()
