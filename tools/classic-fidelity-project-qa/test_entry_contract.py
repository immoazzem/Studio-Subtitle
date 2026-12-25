"""Static entry/gate guard; Android instrumentation is separate, not inferred from this test."""
import pathlib, unittest
ROOT=pathlib.Path(__file__).resolve().parents[2]
JAVA=pathlib.Path('java/com/studiosubtitle')
def src(kind,file):return (ROOT/'app/src'/kind/JAVA/(file+'.kt')).read_text()
class AndroidEntryTest(unittest.TestCase):
    def test_project_and_editor_tools_both_offer_the_new_debug_job(self):
        ui=src('main','MainActivity')
        self.assertGreaterEqual(ui.count('StudioFidelityProjectAction('),2)
        self.assertIn('startClassicFidelityTinyQa',ui)
    def test_view_model_job_not_preset_or_export(self):
        jobs=src('main','StudioJobs')
        self.assertIn('fun startClassicFidelityTinyQa()',jobs)
        body=jobs.split('fun startClassicFidelityTinyQa()',1)[1].split('\n    internal fun ',1)[0]
        for expect in ['FLAG_DEBUGGABLE','runWork(','pausable = true','store.fingerprint','readWavWindow','StudioFidelityProjectBridge.run','gate.commit']:
            self.assertIn(expect,body)
        for forbidden in ['saveRawJapanese','saveCues(','saveEnglish(','export(','download(']:
            self.assertNotIn(forbidden,body)
if __name__=='__main__':unittest.main()
