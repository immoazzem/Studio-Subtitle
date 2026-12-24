#!/usr/bin/env python3
"""Parity check of exact default raw-generation configuration against pinned upstream source/tokenizer.
Pass local faster-whisper tokenizer.py, transcribe.py, model config.json, model tokenizer.json, native source.
Runs no ASR and downloads nothing.
"""
import ast
import hashlib
import importlib.util
import json
from pathlib import Path
import re
import sys

import tokenizers

t, transcribe, config, model_tokens, cpp=map(Path,sys.argv[1:])
assert hashlib.sha256(t.read_bytes()).hexdigest()=="614a96b6a9660096e4f4e9fbe8860cd75ad250dce8e85a847998a3d6d48165d2"
assert hashlib.sha256(transcribe.read_bytes()).hexdigest()=="5d5ffb00018561d3d529b2c72e1d9f5fff055bea725f3cccc7c6c67f5cc8ffe4"
assert hashlib.sha256(config.read_bytes()).hexdigest()=="d86b7a7664a12559d644aa210a32ce9a7e03913e794b7ea4fb7182de69e273a7"
assert hashlib.sha256(model_tokens.read_bytes()).hexdigest()=="fb7b63191e9bb045082c79fd742a3106a12c99513ab30df4a0d47fa6cb6fd0ab"
spec=importlib.util.spec_from_file_location("pinned_tokenizer",t)
mod=importlib.util.module_from_spec(spec)
spec.loader.exec_module(mod)
tokenizer=mod.Tokenizer(tokenizers.Tokenizer.from_file(str(model_tokens)),True,task="transcribe",language="ja")
tree=ast.parse(transcribe.read_bytes())
fn=next(n for n in tree.body if getattr(n,"name","")=="get_suppressed_tokens")
from typing import Tuple,List,Optional
ns=dict(Tokenizer=mod.Tokenizer,Tuple=Tuple,List=List,Optional=Optional)
exec(compile(ast.Module(body=[fn],type_ignores=[]),"upstream get_suppressed_tokens","exec"),ns)
want=list(ns["get_suppressed_tokens"](tokenizer,[-1]))
assert want==json.loads(config.read_bytes())["suppress_ids"]
src=cpp.read_text()
actual=list(map(int,re.search(r"o\.suppress_tokens=\{(.*?)\};",src,re.S)[1].replace("\n","").split(",")))
prompt=list(map(int,re.search(r"prompts\(in\.size\(\),\{(.*?)\}\);",src)[1].split(",")))
assert actual==want,(actual,want)
assert prompt==tokenizer.sot_sequence
print(f"Matched {len(want)} exact suppressed IDs and prompt {prompt}")
