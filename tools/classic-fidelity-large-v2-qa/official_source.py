"""Independently verify the expected large-v2 ABI without downloading parameters.
The HTTP mode refuses full responses and reads a 16 KiB ZIP header. Optional local
checkpoint mode hashes the complete file against the pinned OpenAI model catalogue.
Neither mode proves that any candidate ONNX graph was exported from those weights.
"""
import argparse
import ast
import base64
import gzip
import hashlib
import json
from pathlib import Path
import pickletools
import re
import struct
import sys
import urllib.request as http
import urllib.parse
from target_bundle import DIMS, HEADS, REV, check

HF_REV="ae4642769ce2ad8fc292556ccea8e901f1530655"
N=16*1024
TOTAL=3086999982
def bounded(u,cap):
    with http.urlopen(http.Request(u,headers={"Accept-Encoding":"identity"}),timeout=45) as r:
        check(r.status==200,"metadata request failed");data=r.read(cap+1)
        check(len(data)<=cap,"oversize metadata");return data
def archive_dimensions(raw):
    try:
        check(len(raw)<=N and raw[:4]==b"PK\x03\x04" and len(raw)>=30,"not a bounded ZIP header")
        method=struct.unpack_from("<H",raw,8)[0];names,extra=struct.unpack_from("<HH",raw,26)
        start=30+names+extra;check(method==0 and raw[30:30+names]==b"archive/data.pkl" and start<len(raw),"unexpected metadata member")
        tokens=[];saw_dims=False
        for op,arg,_ in pickletools.genops(raw[start:]):
            if op.name=="SETITEMS":break
            if op.name in ("BINUNICODE","SHORT_BINUNICODE"):
                if not saw_dims:
                    check(arg=="dims","expected dims as first checkpoint key");saw_dims=True
                else:tokens.append(arg)
            elif op.name in ("BININT1","BININT2","BININT"):tokens.append(arg)
            else:check(op.name in ("PROTO","EMPTY_DICT","BINPUT","LONG_BINPUT","MARK"),"unexpected metadata opcode")
            check(len(tokens)<=2*len(DIMS),"wrong dimension count")
        else:raise ValueError("missing dimensions")
        check(saw_dims and len(tokens)==2*len(DIMS),"incomplete dimensions")
        dims=dict(zip(tokens[::2],tokens[1::2]))
        check(dims==DIMS,"not the pinned large-v2 dimensions");return dims
    except (struct.error,IndexError,TypeError,UnicodeError) as e:raise ValueError("invalid checkpoint header") from e
def main():
    p=argparse.ArgumentParser(description=__doc__);p.add_argument("--local-checkpoint",type=Path,
        help="optional existing official large-v2 checkpoint; additionally verify its full digest (no download)")
    args=p.parse_args()
    source=bounded(f"https://raw.githubusercontent.com/openai/whisper/{REV}/whisper/__init__.py",50000)
    constants={n.targets[0].id:ast.literal_eval(n.value) for n in ast.parse(source).body if isinstance(n,ast.Assign)
               and isinstance(n.targets[0],ast.Name) and n.targets[0].id in ("_MODELS","_ALIGNMENT_HEADS")}
    u=constants["_MODELS"]["large-v2"];parsed=urllib.parse.urlsplit(u);parts=parsed.path.split("/")
    check(parsed.scheme=="https" and parsed.hostname=="openaipublic.azureedge.net" and parts[-1]=="large-v2.pt"
          and re.fullmatch(r"[0-9a-f]{64}",parts[-2]) is not None,"unexpected official model reference")
    mask=gzip.decompress(base64.b85decode(constants["_ALIGNMENT_HEADS"]["large-v2"]))
    check(len(mask)==32*20 and set(mask)=={0,1} and tuple(divmod(i,20) for i,x in enumerate(mask) if x)==HEADS,"named alignment mask differs")
    if args.local_checkpoint:
        with args.local_checkpoint.open("rb") as f:
            check(args.local_checkpoint.stat().st_size==TOTAL,"wrong checkpoint size")
            archive_dimensions(f.read(N));f.seek(0)
            check(hashlib.file_digest(f,"sha256").hexdigest()==parts[-2],"wrong checkpoint digest")
        print("Full local checkpoint matches the official catalogue; sparse/header inspection was not used as proof of identity.")
    else:
        # Refuse a range-ignoring service before consuming the body.
        with http.urlopen(http.Request(u,headers={"Range":f"bytes=0-{N-1}","Accept-Encoding":"identity"}),timeout=45) as r:
            check(r.status==206 and r.headers.get("Content-Range")==f"bytes 0-{N-1}/{TOTAL}","missing exact bounded range")
            check(r.headers.get("Content-Encoding","identity")=="identity","unexpected encoded model response")
            data=r.read(N+1);check(len(data)==N,"unexpected range length");archive_dimensions(data)
        print("Official checkpoint: 16 KiB bounded metadata; 3,086,999,982-byte declared object. Full-file digest not checked.")
    cfg=json.loads(bounded(f"https://huggingface.co/openai/whisper-large-v2/resolve/{HF_REV}/config.json",100000))
    fields={"num_mel_bins":"n_mels","d_model":"n_audio_state","encoder_layers":"n_audio_layer","decoder_layers":"n_text_layer",
            "encoder_attention_heads":"n_audio_head","decoder_attention_heads":"n_text_head","vocab_size":"n_vocab",
            "max_source_positions":"n_audio_ctx","max_target_positions":"n_text_ctx"}
    check(all(cfg[k]==DIMS[v] for k,v in fields.items()) and cfg["d_model"]==DIMS["n_text_state"],"OpenAI published config differs")
    print("10 dimensions match the independently pinned OpenAI config; 23 named alignment heads match.")
if __name__=="__main__":
    try:main()
    except Exception as e:
        # Network exception messages may embed the model URL/digest. Never log either here.
        message=str(e) if isinstance(e,ValueError) else type(e).__name__
        print("Source verification stopped:",message,file=sys.stderr);sys.exit(1)
