"""Original generated ONNX control: real, finite CPU work. Contains no trained weights."""
from pathlib import Path
import hashlib, wave

def generate(out: Path):
    from onnx import TensorProto as T, checker, helper as h
    out.mkdir()
    vi=h.make_tensor_value_info
    tensor=lambda n,k,v:h.make_tensor(n,k,[],[v])
    body=h.make_graph([
        h.make_node("Identity",["cond_in"],["cond_out"]),
        h.make_node("Add",["state_in","delta"],["state_out"]),
    ],"lease-loop",[vi("iteration",T.INT64,[]),vi("cond_in",T.BOOL,[]),vi("state_in",T.FLOAT,[1,1500])],
      [vi("cond_out",T.BOOL,[]),vi("state_out",T.FLOAT,[1,1500])])
    graph=h.make_graph([
        h.make_node("ReduceMean",["mel"],["mean"],keepdims=0),h.make_node("Sub",["mean","bias"],["seed"]),
        h.make_node("Expand",["seed","dims"],["initial"]),
        h.make_node("Loop",["trips","yes","initial"],["logits"],body=body),
    ],"lease-detector",[vi("mel",T.FLOAT,[1,80,3000])],[vi("logits",T.FLOAT,[1,1500])],
      [tensor("trips",T.INT64,4000000),tensor("yes",T.BOOL,True),
       tensor("bias",T.FLOAT,40.0),tensor("delta",T.FLOAT,0.0000001),
       h.make_tensor("dims",T.INT64,[2],[1,1500])])
    model=h.make_model(graph,producer_name="studio-lease-test",ir_version=9,opset_imports=[h.make_opsetid("",13)])
    # Pad only the legal ONNX ModelProto doc string, not the tensor graph or
    # weights. Keep the actual HTTP protocol/store extent of the prior fixture.
    target=24607
    motif="neutral-http-v1 "
    padding=(motif*((target+len(motif)-1)//len(motif)))[:target]
    for _ in range(8):
        model.doc_string=padding
        data=model.SerializeToString()
        if len(data)==target:break
        n=len(padding)+target-len(data)
        assert 0<n<=target
        padding=(motif*((n+len(motif)-1)//len(motif)))[:n]
    else:raise AssertionError("cannot pin serialized ONNX extent")
    checker.check_model(model,full_check=True)
    data=model.SerializeToString()
    assert len(data)==target
    (out/"detector.onnx").write_bytes(data)
    unused=b"Unused generator; the neutral graph produces only no-speech."
    (out/"unused-generator").write_bytes(unused)
    with wave.open(str(out/"silence.wav"),"wb") as wav:
        wav.setparams((1,2,16000,0,"NONE","not compressed"));wav.writeframes(bytes(32000))
    print("Generated checked neutral graph",len(data),"bytes",hashlib.sha256(data).hexdigest(),flush=True)
    return data, unused
