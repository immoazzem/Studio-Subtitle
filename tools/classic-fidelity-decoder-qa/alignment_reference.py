"""Independent observability of the pinned official find_alignment (no substituted DTW or token map)."""
import base64, hashlib
from pathlib import Path
import numpy as np
import torch
import onnx

def export_alignment(model, dest):
    from whisper.model import disable_sdpa
    heads=[tuple(pair) for pair in model.alignment_heads.indices().T.tolist()]
    # Checked separately from the export: named multilingual Tiny vs constructor default.
    assert heads==[(2,2),(3,0),(3,2),(3,3),(3,4),(3,5)]
    class Selected(torch.nn.Module):
        def __init__(self,d):super().__init__();self.d=d
        def forward(self,tokens,features):
            raw={}
            hooks=[b.cross_attn.register_forward_hook(lambda _m,_i,o,l=l: raw.__setitem__(l,o[1]))
                   for l,b in enumerate(self.d.blocks)]
            try: self.d(tokens,features)
            finally:
                for h in hooks:h.remove()
            return torch.stack([raw[l][0,h] for l,h in heads])
    path=dest/'alignment.onnx'
    with torch.inference_mode(),disable_sdpa():
        torch.onnx.export(Selected(model.decoder).eval(),
            (torch.tensor([[50258,50266,50359,50363,1000,50257]]),torch.zeros(1,1500,384)),str(path),
            input_names=['tokens','features'],output_names=['qk'],dynamic_axes={'tokens':{1:'prefix'},'qk':{1:'prefix'}},
            opset_version=17,dynamo=False,external_data=False,do_constant_folding=True)
    g=onnx.load(path,load_external_data=False)
    assert not g.functions and all(a.domain in ('','ai.onnx') for a in g.opset_import)
    assert all(t.data_location!=onnx.TensorProto.EXTERNAL for t in g.graph.initializer)
    dims=g.graph.output[0].type.tensor_type.shape.dim
    for dim,val in [(dims[0],6),(dims[2],1500)]:
        assert dim.dim_param or dim.dim_value==val
        dim.ClearField('dim_param');dim.dim_value=val
    onnx.checker.check_model(g);onnx.save_model(g,path,save_as_external_data=False)
    with path.open('rb') as f:digest=hashlib.file_digest(f,'sha256').hexdigest()
    print('PINNED_NAMED_TINY_ALIGNMENT_GRAPH',path.stat().st_size,digest,heads,flush=True)

def compare_named(checkpoint, dest,source):
    import whisper
    from whisper import timing
    from whisper.tokenizer import get_tokenizer
    # Use the *official named loader*, not the bare constructor/local-file loader.
    import platform
    capability=torch.backends.cpu.get_cpu_capability()
    machine=platform.machine().lower()
    assert (machine,capability) in {('aarch64','DEFAULT'),('aarch64','SVE256'),('x86_64','AVX2'),('x86_64','AVX512')}
    (dest/'align-cpu.txt').write_text(machine+' '+capability+'\n')
    print('PINNED_ATEN_CONFIDENCE_CPU',machine,capability,torch.version.git_version,flush=True)
    assert torch.version.git_version=='70d99e998b4955e0049d13a98d77ae1b14db1f45'
    model=whisper.load_model('tiny',device='cpu',download_root=str(checkpoint.parent)).float().eval()
    tok=get_tokenizer(True,language='ja',task='transcribe',num_languages=model.num_languages)
    export_alignment(model,dest)
    # Copy the exact pinned multilingual byte ranks; Kotlin loads them independently of expected words.
    (dest/'multilingual.tiktoken').write_bytes((source/'whisper/assets/multilingual.tiktoken').read_bytes())
    for case in ['speech','quiet-prompt']:
        d=dest/case
        ids=list(map(int,(d/'beam-full.tsv').read_text().splitlines()[-1].split('\t')[1].split(',')))
        text=[v for v in ids if v<tok.eot]
        assert text
        mel=torch.from_numpy(np.fromfile(d/'mel.f32','<f4').reshape(80,3000))
        n=(d/'pcm.f32').stat().st_size//(4*160)
        # Observe time indices, matrix, and raw QKs from this exact unmodified call.
        raw={}; hooks=[b.cross_attn.register_forward_hook(lambda _m,_i,o,l=l:raw.__setitem__(l,o[1][0]))
                       for l,b in enumerate(model.decoder.blocks)]
        # These two reference seams are used only *after* independent full-window recognition
        # and alignment, to distinguish word-probability arithmetic from model numerics.
        def capture(path):
            def hook(_module,_inputs,output):
                output.detach().contiguous().numpy().astype('<f4').tofile(d/path)
            return hook
        hooks.extend([model.encoder.register_forward_hook(capture('align-encoded.f32')),
                      model.decoder.register_forward_hook(capture('align-logits.f32'))])
        orig=timing.dtw
        def observed(x):
            (-x).contiguous().numpy().astype('<f4').tofile(d/'align-matrix.f32')
            ret=orig(x)
            np.stack(ret,axis=1).astype('<i4').tofile(d/'align-path.i32')
            return ret
        timing.dtw=observed
        try:words=timing.find_alignment(model,tok,text,mel,n)
        finally:
            timing.dtw=orig
            for h in hooks:h.remove()
        # Native path reads expectations only AFTER completing its own search and alignment.
        np.stack([raw[l][h].contiguous().numpy() for l,h in model.alignment_heads.indices().T.tolist()]).astype('<f4').tofile(d/'align-qk.f32')
        (d/'align-words.tsv').write_text(''.join('\t'.join(map(str,(base64.b64encode(w.word.encode()).decode(),','.join(map(str,w.tokens)),
            round(w.start*50),round(w.end*50),w.probability)))+'\n' for w in words))
        assert [x for w in words for x in w.tokens]==text
        from wordpost_reference import actual
        actual(model,tok,mel,source,d,ids,n)
        print('OFFICIAL_FIND_ALIGNMENT',case,'heads',len(model.alignment_heads.values()),'frames',n//2,'text',len(text),'words',len(words),flush=True)
