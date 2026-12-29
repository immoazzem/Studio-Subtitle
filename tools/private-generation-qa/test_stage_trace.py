"""Host checks for bounded publication and retirement diagnostics. No real model or Android.
Compile the unchanged prior behavior plus diagnostic hooks; separate fault-injected copy
models AccessDenied at exactly the metadata-link operation, not an Android diagnosis."""
import subprocess,tempfile,unittest
from pathlib import Path
from test_generation import GenerationTest,HERE,JOB,OLD,BODY,compiler

PHASES=("PUB_ENTRY","PUB_LOCKED","PUB_OBSERVE_BEGIN","PUB_OBSERVED_BASE",
 "PUB_SOURCE_RECHECK","PUB_CAPACITY","PUB_CANDIDATE_BEGIN","PUB_CANDIDATE_VERIFIED",
 "PUB_OPERATION_BEGIN","PUB_OPERATION_WRITTEN","PUB_READY_BEGIN","PUB_READY_WRITTEN",
 "PUB_LINK_BEGIN","PUB_LINK_CREATED","PUB_ISSUANCE_BEGIN","PUB_ISSUANCE_WRITTEN",
 "PUB_POINTER_NEXT_BEGIN","PUB_POINTER_NEXT_WRITTEN","PUB_STAGE_SYNC_BEGIN","PUB_STAGE_SYNCED",
 "PUB_STAGE_VERIFY_BEGIN","PUB_STAGE_VERIFIED","PUB_WAIT_BEGIN","PUB_WAIT_RETURN",
 "PUB_FINAL_VERIFY_BEGIN","PUB_FINAL_VERIFY_OK","PUB_FINAL_SOURCE_RECHECK",
 "PUB_SWITCH_BEGIN","PUB_SWITCH_MOVED","PUB_SWITCH_SYNCED","PUB_COMMITTED")

class TraceControls(GenerationTest):
    @classmethod
    def setUpClass(cls):
        super().setUpClass()
        cls.injection=tempfile.TemporaryDirectory()
        root=Path(cls.injection.name)
        s=(HERE/'PrivateGenerations.java').read_text()
        link='Files.createLink(dir.resolve(WITNESS),dir.resolve(READY));'
        assert s.count(link)==1
        # Harness-only one-call mutation; no alternative app path/permission is introduced.
        (root/'PrivateGenerations.java').write_text(s.replace(link,
          'if(Boolean.getBoolean("test.qa.link.deny"))throw new java.nio.file.AccessDeniedException("synthetic metadata link");\n                '+link))
        subprocess.run([*compiler(),"-source","17","-target","17","-Xlint:all,-options","-Werror","-d",str(root),
                        str(root/"PrivateGenerations.java"),str(HERE/"GenerationHost.java")],check=True)
    @classmethod
    def tearDownClass(cls):
        cls.injection.cleanup();super().tearDownClass()
    def invoke(self,action,*,deny=False,mode="trace",code=0):
        c=self.cmd(action,mode)
        if deny:
            c[1:1]=['-Dtest.qa.link.deny=true'];c[c.index('-cp')+1]=self.injection.name
        r=subprocess.run(c,capture_output=True,text=True,timeout=15)
        self.assertEqual(r.returncode,code,(r.stdout,r.stderr))
        phases=tuple(x.removeprefix("STORE=") for x in r.stderr.splitlines())
        self.assertTrue(all(x.startswith('STORE=') for x in r.stderr.splitlines()))
        return phases
    def test_exact_stage_trace_on_success(self):
        self.runop("base")
        seen=self.invoke("publish");self.assertEqual(seen,PHASES)
        self.assertEqual(self.runop("read")[0],"COMMITTED")
    def test_link_denial_has_single_precise_boundary_and_retains_old(self):
        self.runop('base');before=self.snap()
        seen=self.invoke("publish",deny=True,code=9)
        self.assertEqual(seen,PHASES[:PHASES.index("PUB_LINK_BEGIN")+1]+("PUB_LINK_DENIED","PUB_FAILED"))
        final=self.snap()
        self.assertTrue(all(final[k]==v for k,v in before.items()))
        extra=set(final)-set(before);candidate=[x for x in extra if x.startswith('g-')]
        self.assertEqual(len(candidate),1);self.assertEqual(extra,{candidate[0],"operation","retire.ready"})
        self.assertEqual(final[candidate[0]][0],BODY)
        for op in ('read','publish','retire'):
            self.runop(op,hold=True);self.assertEqual(self.snap(),final)
    def test_partial_input_distinguished_from_link_denial(self):
        self.runop('base');(self.root/'source').write_bytes(BODY[:-1]);before=self.snap()
        seen=self.invoke('publish',code=9)
        self.assertEqual(seen,PHASES[:PHASES.index("PUB_CANDIDATE_BEGIN")+1]+("PUB_FAILED",))
        self.assertTrue(all(self.snap()[k]==v for k,v in before.items()))
    def test_trace_sink_failure_cannot_change_publication(self):
        self.runop('base')
        self.assertEqual(self.invoke('publish',mode='trace-throws'),())
        self.assertEqual(self.runop('read')[0],"COMMITTED")
    def test_failed_retirement_reports_predecessor_retained(self):
        self.runop('base');self.runop('publish');self.runop('settle');before=self.snap()
        self.assertEqual(self.invoke('retire',mode='deny-unlink-trace',code=9),
          ("RET_ENTRY","RET_LOCKED","RET_OBSERVED_SETTLED","RET_EXCLUSIVE_BEGIN","RET_EXCLUSIVE_ACQUIRED",
           "RET_INTENT_AUTHORITY","RET_INTENT_MOVE","RET_INTENT_SYNCED","RET_INTENT_VERIFIED",
           "RET_UNLINK_AUTHORITY","RET_FAILED"))
        after=self.snap();self.assertEqual(after.pop("retire.intent"),before.pop("retire.ready"))
        self.assertEqual(before,after);self.assertEqual(self.runop('read')[0],"RETIRE_INTENT")

if __name__=="__main__":
    names=[x for x in unittest.defaultTestLoader.getTestCaseNames(TraceControls) if x in TraceControls.__dict__]
    outcome=unittest.TextTestRunner(verbosity=2).run(unittest.TestSuite(TraceControls(n) for n in names))
    raise SystemExit(0 if outcome.wasSuccessful() else 1)
