import base64
import copy
import json
import unittest
from heldout_evidence import compare, project, project_summary, reference

def b64(x):return base64.b64encode(x.encode()).decode()

TEXT="neutral"
TSV="\n".join([
    "CASE\tneutral-heldout-94s", "SCENE\t0\t0.125\t5\t2000\t80000",
    "GROUP\t0.25\t1.25\t4000\t20000\tfixture",
    f"RAW\t0\t0\t0.1\t0.8\t-0.2\t{b64(TEXT)}\t7,8\t2",
    f"WORD\t0.1\t0.25\t0.9\t{b64('a')}",f"WORD\t0.3\t0.8\t0.8\t{b64('b')}",
    "ENDGROUP","FILTERS\t0\t0",f"CUE\t475\t1175\t{b64(TEXT)}","END"])
DOC={"format":1,"engine":"fidelity-tiny-aggressive","export":False,"sourceSamples":1512000,"scenes":1,
     "sceneSpans":[{"start":.125,"end":5,"firstSample":2000,"lastSample":80000}],
     "rawGroups":[{"scene":0,"sceneAsrOffset":.125,"groupOffset":.25,"groupEnd":1.25,"segments":[
         {"id":0,"seek":0,"groupStart":.1,"groupEnd":.8,"text":TEXT,"tokens":[7,8],"avgLogprob":-.2,
          "words":[{"start":.1,"end":.25,"text":"a","probability":.9},{"start":.3,"end":.8,"text":"b","probability":.8}]}
     ]}],"cues":[{"startMs":475,"endMs":1175,"text":TEXT}],"logprobRejected":0,"nonverbalRejected":0}

class HeldoutEvidenceTest(unittest.TestCase):
    def check(self,edit=None):
        doc=copy.deepcopy(DOC)
        if edit:edit(doc)
        return compare(project_summary(reference(TSV)),project_summary(project(doc)),pinned=False)
    def test_independent_encodings_agree(self):
        self.assertEqual(self.check(),[0.,0.])
    def test_same_count_swapped_tokens_are_not_accepted(self):
        with self.assertRaisesRegex(ValueError,"tokens: exact"):
            self.check(lambda d:d["rawGroups"][0]["segments"][0]["tokens"].reverse())
    def test_even_submillisecond_word_shift_fails(self):
        with self.assertRaisesRegex(ValueError,"words: exact"):
            self.check(lambda d:d["rawGroups"][0]["segments"][0]["words"][1].update(start=.300001))
    def test_wrong_word_text_or_cue_clock_fails(self):
        with self.assertRaisesRegex(ValueError,"words: exact"):
            self.check(lambda d:d["rawGroups"][0]["segments"][0]["words"][0].update(text="b"))
        with self.assertRaisesRegex(ValueError,"cues: exact"):
            self.check(lambda d:d["cues"][0].update(startMs=476))
    def test_wrong_scene_origin_detected(self):
        with self.assertRaisesRegex(ValueError,"origin"):
            self.check(lambda d:d["rawGroups"][0].update(sceneAsrOffset=0))
    def test_confidence_unchanged_tolerance(self):
        self.check(lambda d:d["rawGroups"][0]["segments"][0]["words"][0].update(probability=.90009))
        with self.assertRaisesRegex(ValueError,"exceeds"):
            self.check(lambda d:d["rawGroups"][0]["segments"][0]["words"][0].update(probability=.90011))
    def test_evidence_does_not_contain_fixture_text(self):
        self.assertNotIn(TEXT,json.dumps(project_summary(project(DOC))))
    def test_proof_is_nonvacuous_and_case_must_end(self):
        with self.assertRaisesRegex(ValueError,"prior held-out"):
            s=project_summary(project(DOC));compare(s,s)
        with self.assertRaisesRegex(ValueError,"incomplete"):
            reference(TSV.rsplit("END",1)[0])

if __name__=="__main__":unittest.main()
