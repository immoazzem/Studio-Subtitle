"""End-to-end QA. No model weights downloaded; official Whisper modules constructed from a synthetic checkpoint."""
import argparse, hashlib, json, os, shutil, subprocess, sys, tempfile, unittest
from pathlib import Path

HERE = Path(__file__).resolve().parent
CLI = HERE / "convert_checkpoint.py"
SOURCE = Path(os.environ.get("WHISPER_SOURCE", ".verified-upstream")).resolve()
D = dict(n_mels=4,n_audio_ctx=12,n_audio_state=12,n_audio_head=3,n_audio_layer=2,
         n_vocab=40,n_text_ctx=12,n_text_state=12,n_text_head=3,n_text_layer=2)
HEADS = [(0,0),(1,2)]

def sha(p):
    with p.open("rb") as f: return hashlib.file_digest(f, "sha256").hexdigest()

def call(*args):
    return subprocess.run([sys.executable,str(CLI),*map(str,args)], capture_output=True, text=True)

class Entry(unittest.TestCase):
    def test_00_conversion_entry_exists(self):
        self.assertTrue(CLI.is_file(), "missing the offline authenticated checkpoint-to-graph conversion entry")

@unittest.skipUnless(CLI.is_file(),"contract not implemented yet")
class Convert(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        sys.path.insert(0,str(SOURCE))
        import torch
        from whisper.model import ModelDimensions, Whisper
        import numpy as np
        torch.manual_seed(21)
        cls.model=Whisper(ModelDimensions(**D)).eval().float()
        with torch.no_grad(): cls.model.decoder.positional_embedding.normal_(std=.1)
        cls.tmp=tempfile.TemporaryDirectory()
        cls.root=Path(cls.tmp.name)
        cls.ck=cls.root/"source.pt"
        torch.save({"dims":D,"model_state_dict":cls.model.state_dict()},cls.ck)
        cls.common=["--source",SOURCE,"--checkpoint",cls.ck,"--profile","qa-synthetic","--fixture-sha256",sha(cls.ck)]
        cls.out=cls.root/"result"
        res=call("build",*cls.common,"--output",cls.out)
        if res.returncode: raise AssertionError("build failed: "+res.stderr[-1600:])
        cls.man=json.loads((cls.out/"provenance.json").read_text())
    @classmethod
    def tearDownClass(cls):
        cls.tmp.cleanup()
    def test_provenance_from_real_checkpoint_and_streamed_models(self):
        p=self.man
        self.assertEqual(p["profile"],"qa-synthetic")
        self.assertEqual(p["checkpoint"]["sha256"],sha(self.ck))
        self.assertEqual(p["checkpoint"]["bytes"],self.ck.stat().st_size)
        self.assertEqual(p["alignment_heads"],[list(h) for h in HEADS])
        self.assertEqual(p["dimensions"],D)
        self.assertFalse(p["production_accepted"])
        import onnx
        for role in ("encoder","decoder","alignment"):
            g=onnx.load(self.out/"graphs"/(role+".onnx"),load_external_data=False)
            self.assertTrue(g.graph.initializer)
            self.assertTrue(all(t.data_location==onnx.TensorProto.EXTERNAL for t in g.graph.initializer))
            self.assertEqual(p["files"][role+".onnx"]["sha256"],sha(self.out/"graphs"/(role+".onnx")))
        for name,info in p["files"].items():
            self.assertEqual(info["sha256"],sha(self.out/"graphs"/name))
    def test_alignment_reuses_decoder_parameter_spans(self):
        import onnx
        def inventory(role):
            g=onnx.load(self.out/"graphs"/(role+".onnx"),load_external_data=False)
            return {x.name:{i.key:i.value for i in x.external_data} for x in g.graph.initializer}
        dec,al=inventory("decoder"),inventory("alignment")
        self.assertTrue(al)
        self.assertTrue(set(al)<=set(dec))
        self.assertEqual({k:dec[k] for k in al}, al,
                         "the alignment graph reserialized decoder weights instead of referencing identical spans")
        self.assertEqual([p.name for p in (self.out/"graphs").glob("*.bin")],["weights.bin"])
        allspans=[v for role in ("encoder","decoder","alignment") for v in inventory(role).values()]
        unique={(v["location"],int(v["offset"]),int(v["length"])) for v in allspans}
        stored=sum(n for _,_,n in unique); unshared=sum(int(v["length"]) for v in allspans)
        self.assertEqual(stored,(self.out/"graphs"/"weights.bin").stat().st_size)
        self.assertGreater(unshared,stored)
        print("Synthetic parameter bytes: stored once",stored,"separate graphs",unshared,"saved",unshared-stored)
    def test_same_length_false_official_checkpoint_is_rejected(self):
        fake=self.root/"not-publisher-tiny.pt"
        with fake.open("wb") as f: f.truncate(75572083)
        out=self.root/"not-official"
        r=call("build","--profile","tiny","--checkpoint",fake,"--source",SOURCE,"--output",out)
        self.assertNotEqual(r.returncode,0)
        self.assertIn("does not match requested identity",r.stderr)
        self.assertFalse(out.exists())
    def test_all_three_graphs_vs_independent_eager_for_distinct_prefix_lengths(self):
        import numpy as np, torch, onnxruntime as ort
        from whisper.model import disable_sdpa
        ort.disable_telemetry_events()
        so=ort.SessionOptions(); so.intra_op_num_threads=1; so.inter_op_num_threads=1
        sessions={r:ort.InferenceSession(str(self.out/"graphs"/(r+".onnx")),so,providers=["CPUExecutionProvider"]) for r in ("encoder","decoder","alignment")}
        torch.set_num_threads(1)
        rng=np.random.default_rng(903)
        errs=dict(encoder=0.,decoder=0.,alignment=0.)
        with torch.inference_mode():
            for i,n in enumerate((1,5,11)):
                mel=rng.normal(0,.5,(1,4,24)).astype("float32")
                tokens=rng.integers(0,40,size=(1,n),dtype="int64")
                enc=self.model.encoder(torch.from_numpy(mel))
                e=sessions["encoder"].run(None,{"mel":mel})[0]
                errs["encoder"]=max(errs["encoder"],float(np.max(np.abs(e-enc.numpy()))))
                np.testing.assert_allclose(e,enc.numpy(),atol=1e-5,rtol=1e-5)
                tok=torch.from_numpy(tokens)
                expected_logits=self.model.decoder(tok,enc).numpy()
                # Capture actual per-layer scores straight from the publisher implementation, not the export wrapper.
                obs={}
                hooks=[self.model.decoder.blocks[l].cross_attn.register_forward_hook(
                    lambda m,a,out,k=l: obs.__setitem__(k,out[1].clone())) for l in (0,1)]
                try:
                    with disable_sdpa(): self.model.decoder(tok,enc)
                finally:
                    for h in hooks: h.remove()
                q=torch.stack([obs[l][0,h] for l,h in HEADS]).numpy()
                for role,expected,tol in (("decoder",expected_logits,4e-5),("alignment",q,1e-5)):
                    val=sessions[role].run(None,{"features":e, "tokens":tokens})[0]
                    self.assertEqual(val.shape,expected.shape)
                    errs[role]=max(errs[role],float(np.max(np.abs(val-expected))))
                    np.testing.assert_allclose(val,expected,atol=tol,rtol=1e-5)
        print("Independent synthetic cascade: 3 signals, prefixes 1/5/11; max absolute errors",errs,flush=True)
    def test_independent_cli_rebuild_fresh_process_and_tamper(self):
        ok=call("verify",*self.common,"--output",self.out)
        self.assertEqual(ok.returncode,0,ok.stderr[-1000:])
        altered=self.root/"altered";shutil.copytree(self.out,altered)
        p=next((altered/"graphs").glob("*.bin"))
        with p.open("r+b") as f:
            f.seek(9);b=f.read(1);f.seek(9);f.write(bytes([b[0]^1]))
        # Editing the self-authored manifest to match tampered data must not make verification pass.
        doc=json.loads((altered/"provenance.json").read_text())
        doc["files"][p.name]["sha256"]=sha(p)
        (altered/"provenance.json").write_text(json.dumps(doc))
        bad=call("verify",*self.common,"--output",altered)
        self.assertNotEqual(bad.returncode,0)
        self.assertIn("rebuild differs",bad.stderr)
    def test_wrong_identity_and_profile_rejected_before_export(self):
        for profile,opts in [("qa-synthetic",["--fixture-sha256","0"*64]),("large-v2",[]),("tiny",[]),("large-v2",["--fixture-sha256",sha(self.ck)])]:
            with self.subTest(profile=profile,opts=bool(opts)):
                p=self.root/"not-produced"
                r=call("build","--profile",profile,"--checkpoint",self.ck,"--source",SOURCE,"--output",p,*opts)
                self.assertNotEqual(r.returncode,0)
                self.assertFalse(p.exists())
if __name__=="__main__": unittest.main()
