"""Small, original structural fixtures. No trained parameters, clips, or transcripts."""
import json
from pathlib import Path
import struct
import subprocess
import sys
import tempfile
import unittest

import onnx
from onnx import TensorProto as T, helper as H

ROOT=Path(__file__).resolve().parent
# These are independent expectations from the official checkpoint header, not imports from the validator.
CONTRACT = {
    "encoder": ([("mel", T.FLOAT,[1,80,3000])],[("features", T.FLOAT,[1,1500,1280])]),
    "decoder": ([("tokens",T.INT64,[1,"prefix"]),("features", T.FLOAT,[1,1500,1280])],[("logits",T.FLOAT,[1,"prefix",51865])]),
    "alignment": ([("tokens",T.INT64,[1,"prefix"]),("features", T.FLOAT,[1,1500,1280])],[("qk",T.FLOAT,[23,"prefix",1500])])
}

def tensor(name, location, offset, length):
    t=T(name=name,data_type=T.FLOAT,dims=[1],data_location=T.EXTERNAL)
    for k,v in [("location",location),("offset",str(offset)),("length",str(length))]:
        t.external_data.add(key=k,value=v)
    return t

def save(root,role,*,location="weights.data",offset=0,length=4,width=1280,heads=23):
    def info(t):
        n,d,shape=t
        return H.make_tensor_value_info(n,d,[width if s==1280 else heads if s==23 else s for s in shape])
    ins,outs=CONTRACT[role]
    # Shapes alone are not evidence of ancestry: this is intentionally not a Whisper implementation.
    shape=[1 if s=="prefix" else width if s==1280 else heads if s==23 else s for s in outs[0][2]]
    shape_tensor=H.make_tensor("shape",T.INT64,[len(shape)],shape)
    node=H.make_node("Expand",["w","shape"],[outs[0][0]])
    graph=H.make_graph([node],role,[info(x) for x in ins],[info(x) for x in outs],[tensor("w",location,offset,length),shape_tensor])
    m=H.make_model(graph,opset_imports=[H.make_opsetid("",17)],ir_version=9)
    (root/(role+".onnx")).write_bytes(m.SerializeToString())

def fixture(root):
    for name in CONTRACT:save(root,name)
    (root/"weights.data").write_bytes(struct.pack("<f",5.0))

def cmd(*args):
    return subprocess.run([sys.executable,str(ROOT/"target_bundle.py"),*map(str,args)],capture_output=True,text=True)

def sparse_model(path,offset):
    graph=H.make_graph([H.make_node("Add",["x","w"],["y"])],"external_offset_scalar",
            [H.make_tensor_value_info("x",T.FLOAT,[1])],[H.make_tensor_value_info("y",T.FLOAT,[1])],
            [tensor("w","weights.data",offset,4)])
    path.write_bytes(H.make_model(graph,opset_imports=[H.make_opsetid("",17)],ir_version=9).SerializeToString())

class Contract(unittest.TestCase):
    def setUp(self):
        self.temp=self.enterContext(tempfile.TemporaryDirectory())
        self.root=Path(self.temp)/"graphs";self.root.mkdir();fixture(self.root)
        self.manifest=Path(self.temp)/"candidate.json"
    def good(self,*args):
        r=cmd(*args);self.assertEqual(r.returncode,0,r.stderr);return r.stdout
    def bad(self,match,*args):
        r=cmd(*args);self.assertNotEqual(r.returncode,0);self.assertIn(match,r.stderr)
    def test_prepare_verify_and_count_shared_sidecar_only_once(self):
        self.good("inspect",self.root,self.manifest)
        doc=json.loads(self.manifest.read_text())
        self.assertEqual(doc["status"],"untrusted-preparation-candidate")
        self.assertEqual(doc["target"],"large-v2")
        self.assertEqual(doc["external_bytes"],4)
        self.assertEqual(doc["stage_bytes"],sum(p.stat().st_size for p in self.root.iterdir()))
        self.assertEqual(set(doc["files"]),{"encoder.onnx","decoder.onnx","alignment.onnx","weights.data"})
        self.good("verify",self.root,self.manifest)
    def test_changed_sidecar_is_not_still_the_same_bundle(self):
        self.good("inspect",self.root,self.manifest)
        (self.root/"weights.data").write_bytes(struct.pack("<f",6.0))
        self.bad("differs", "verify",self.root,self.manifest)
    def test_wrong_tiny_width_or_head_count(self):
        for role,kwargs in [("encoder",{"width":384}),("alignment",{"heads":6})]:
            with self.subTest(role=role):
                save(self.root,role,**kwargs)
                self.bad("ABI","inspect",self.root,self.manifest)
                self.assertFalse(self.manifest.exists());save(self.root,role)
    def test_size_mismatch_missing_sidecar_and_bounds(self):
        save(self.root,"decoder",length=8)
        self.bad("tensor byte length","inspect",self.root,self.manifest)
        save(self.root,"decoder",offset=1<<31)
        self.bad("range","inspect",self.root,self.manifest)
        save(self.root,"decoder",location="absent.data")
        self.bad("sidecar","inspect",self.root,self.manifest)
    def test_unknown_nested_path_and_symbolic_link(self):
        dest=self.root/"weights.data"; dst=self.root/"archive";dst.mkdir()
        (dst/"w").write_bytes(dest.read_bytes());save(self.root,"decoder",location="archive/w")
        self.bad("sidecar name","inspect",self.root,self.manifest)
        save(self.root,"decoder");dest.unlink();dest.symlink_to(dst/"w")
        self.bad("regular","inspect",self.root,self.manifest)
    def test_reject_unregistered_extra_file(self):
        (self.root/"unaccounted.data").write_bytes(b"unused")
        self.bad("unreferenced","inspect",self.root,self.manifest)
    def test_boundary_uses_64_bit_offsets_in_real_onnxruntime(self):
        import numpy as np, onnxruntime as ort
        offset=(1<<31)+4096
        f=self.root/"weights.data"
        with f.open("wb") as stream:
            stream.seek(offset);stream.write(struct.pack("<f",5.0))
        for role in CONTRACT:save(self.root,role,offset=offset)
        self.good("inspect",self.root,self.manifest)
        doc=json.loads(self.manifest.read_text());self.assertEqual(doc["external_bytes"],offset+4)
        with tempfile.TemporaryDirectory() as d:
            p=Path(d)/"probe.onnx";sparse_model(p,offset)
            (p.parent/"weights.data").hardlink_to(f)
            s=ort.InferenceSession(str(p),providers=["CPUExecutionProvider"])
            y=s.run(["y"],{"x":np.array([2],dtype=np.float32)})[0]
            self.assertEqual(y.tolist(),[7.0])

if __name__=="__main__":unittest.main()
