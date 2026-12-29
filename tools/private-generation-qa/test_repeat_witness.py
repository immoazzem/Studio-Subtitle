"""Real host publisher controls for the bounded repeat witness. No Android result inferred."""
import unittest
from test_repeat import RepeatControls, side, snapshot

class Witness(RepeatControls):
    def control(self,mode):
        self.first()
        base=snapshot(self.store)
        anchors=[snapshot(f) for f in self.mainpaths()[1:4]]
        quota=self.minimum(2)
        if mode=="trace-foreign":side(self.root,2).mkdir()
        result=self.rep("publish",2,quota,mode=mode,ok=False)
        trace=self.root/"qa-repeat-publish-1"
        self.assertTrue(trace.is_file(),"missing persistent post-click witness, lost on refusal")
        import repeat_witness as w
        parsed=w.parse_trace(trace.read_bytes())
        self.assertEqual((parsed.step,parsed.round),(1,2))
        self.assertEqual(base,snapshot(self.store))
        self.assertEqual(anchors,[snapshot(f) for f in self.mainpaths()[1:4]])
        return w,parsed,result.stdout,quota
    def test_late_usable_space_drop_identifies_tail_not_an_early_refusal(self):
        w,tr,result,quota=self.control("free-at-tail")
        self.assertIn("capacity changed",result)
        self.assertEqual(tr.failed,"CAPACITY_CHANGED")
        self.assertIn("PUB_STAGE_VERIFIED",tr.phases)
        self.assertNotIn("PUB_SWITCH_MOVED",tr.phases)
        self.assertEqual(tr.caps["TAIL"][0],quota)
        paths=[p for p in self.mainpaths() if p.exists()]
        rows={str(x.relative_to(self.root)):(x.stat().st_dev,x.stat().st_ino,x.stat().st_size,x.stat().st_blocks*512)
              for p in paths for x in [p,*(p.iterdir() if p.is_dir() else ())]}
        initial={k:v for k,v in rows.items() if not k.startswith("studio-repeat-qa-v1-2")}
        self.assertEqual(w.conclusion(tr,initial,rows),"VOLUME_FREE_SHORT_AT_TAIL")
        staged=sum(v[3] for k,v in rows.items() if k not in initial)
        allowance=tr.caps["QUOTE"][3]-(32<<20)
        self.assertEqual(tr.caps["TAIL"][2]+(32<<20)-quota,staged-allowance)
        self.assertEqual(staged,allowance)
        self.assertEqual(sum(k not in initial for k in rows),12)
        self.assertEqual(tr.caps["TAIL"][1],1)
        s=side(self.root,2)
        bodies={p.name:p.read_bytes() for p in s.iterdir()}
        self.assertEqual(w.side_shape(bodies,2),("PREDECESSOR","EXACT","EXACT","EXACT","OPERATION"))
        broken=dict(rows);k=next(k for k in broken if k.endswith("/pointer.next"))
        v=broken[k];broken[k]=(v[0],v[1]+1,v[2],v[3])
        self.assertEqual(w.conclusion(tr,initial,broken),"UNVERIFIED")
        bodies["pointer.next"]=b"unknown"
        self.assertEqual(w.side_shape(bodies,2)[3],"DIFFERENT")
    def test_refusal_after_outside_barrier_reports_final_not_earlier_usable_space(self):
        w,tr,result,quota=self.control("late-recheck")
        self.assertIn("capacity changed",result)
        self.assertIn("TAIL_GATE_PASSED",tr.phases);self.assertIn("RECHECK_GATE_BEGIN",tr.phases)
        self.assertNotIn("RECHECK_GATE_PASSED",tr.phases);self.assertNotIn("PUB_SWITCH_MOVED",tr.phases)
        self.assertGreater(tr.caps["TAIL"][1],32<<20);self.assertEqual(tr.caps["RECHECK"][1],1)
        rows={str(x.relative_to(self.root)):(x.stat().st_dev,x.stat().st_ino,x.stat().st_size,x.stat().st_blocks*512)
             for p in self.mainpaths() if p.exists() for x in (p,*(p.iterdir() if p.is_dir() else ()))}
        before={k:v for k,v in rows.items() if not k.startswith("studio-repeat-qa-v1-2")}
        self.assertEqual(w.conclusion(tr,before,rows),"VOLUME_FREE_SHORT_AT_TAIL")
        del tr.caps["RECHECK"]
        self.assertEqual(w.conclusion(tr,before,rows),"UNVERIFIED")
    def test_existing_namespace_never_misattributed_to_capacity_or_adopted(self):
        w,tr,result,_=self.control("trace-foreign")
        self.assertIn("never adopt an existing or out-of-order stage",result)
        self.assertNotIn("TAIL",tr.caps)
        self.assertEqual(w.conclusion(tr,{},{}),"REFUSED_EXISTING_STAGE_NOT_CAPACITY")
        self.assertEqual(list(side(self.root,2).iterdir()),[])
    def test_trace_observer_rejects_duplicate_inodes_or_incomplete_operation(self):
        import repeat_witness as w
        base=b"RUN 207 1 2\nPHASE CLICK\nITEM QUOTE store 3 9 1 4096\n"
        for cut in (base+b"ITEM QUOTE store 3 9 1 4096\n",base+b"ITEM QUOTE /data/other 3 8 1 4096\n",base+b"OUTCOME arbitrary-private-text\n"):
            with self.assertRaises(ValueError):w.parse_trace(cut)
        self.assertEqual(w.conclusion(w.parse_trace(base),{},{}),"UNVERIFIED")

class Boundary(unittest.TestCase):
    # Transport-only control. The real API 35 process must independently pass the same guards.
    def exercise(self,failure_pid):
        import contextlib
        from types import SimpleNamespace
        from unittest.mock import patch
        import reader_journey as reader
        events=[];pid="222";done=[False]
        def adb(cmd,p,**kw):
            if cmd=="cat":
                if p.endswith("step-0"):return SimpleNamespace(returncode=0,stdout=pid)
                if p.endswith("failed-1"):return SimpleNamespace(returncode=0,stdout=failure_pid)
                return SimpleNamespace(returncode=1,stdout="")
            self.assertEqual(cmd,"touch");events.append(("release",p))
        def finish(timeout):
            done[0]=True;return ("original settlement assertion",None)
        proc=SimpleNamespace(poll=lambda:1 if done[0] else None,communicate=finish,terminate=lambda:events.append(("stop",)))
        with contextlib.ExitStack() as ctx:
            for obj,name,f in [(reader.subprocess,"Popen",lambda *a,**kw:proc),
                    (reader.j.pipeline,"command",lambda n:["fixture"]),
                    (reader.j.cold,"wait_for",lambda label,f,timeout:f()),
                    (reader.j.cold,"package_pids",lambda:[pid]),
                    (reader.j,"absent",lambda path:None),(reader.j,"adb",adb)]:
                ctx.enter_context(patch.object(obj,name,f))
            with self.assertRaises(AssertionError) as err:
                reader.reader_case("single-click",[("repeat-step-0",lambda p:None),("repeat-step-1",lambda p:None)],set(),
                    alternatives={"repeat-step-1":("repeat-failed-1",lambda p:events.append(("read",p,not done[0])))})
        return events,str(err.exception)
    def test_live_refusal_is_read_before_release_and_original_failure_stays_red(self):
        events,err=self.exercise("222")
        self.assertIn("original settlement assertion",err)
        self.assertEqual(events,[("release","files/qa-reader-release-repeat-step-0"),("read","222",True),
                                 ("release","files/qa-reader-release-repeat-failed-1")])
    def test_stale_pid_never_releases_an_unrelated_failure_barrier(self):
        events,_=self.exercise("333")
        self.assertFalse(any(t[0]=="read" for t in events))
        self.assertNotIn(("release","files/qa-reader-release-repeat-failed-1"),events)

if __name__=="__main__":
    cases=[Witness(n) for n in Witness.__dict__ if n.startswith("test_")]
    r=unittest.TextTestRunner(verbosity=2).run(unittest.TestSuite([*cases,unittest.defaultTestLoader.loadTestsFromTestCase(Boundary)]))
    raise SystemExit(not r.wasSuccessful())
