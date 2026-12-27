#!/usr/bin/env python3
"""Instrument only a disposable CI checkout. No shipped debug-only gate or alternative decoder."""
import hashlib
import os
from pathlib import Path

if os.getenv('GITHUB_ACTIONS') != 'true' or os.getenv('GITHUB_REF') not in {
    'refs/heads/qa/hymt-native-load-control', 'refs/heads/qa/cumulative-controlled-export-readiness',
}:
    raise SystemExit('This staging helper is confined to the two named isolated public QA branches.')
def change(text, old, new):
    assert text.count(old)==1,old
    return text.replace(old,new)
fixture=Path(os.environ['RUNNER_TEMP'])/'fixture.gguf'
data=fixture.read_bytes()
assert data[:8]==b'GGUF\x03\0\0\0' and 16384 <= len(data) <= 524288
pin=Path('app/src/main/java/com/studiosubtitle/StudioTranslationModel.kt')
s=pin.read_text()
for old,new in [('https://huggingface.co/tencent/Hy-MT2-1.8B-GGUF/resolve/6c541cd9ceb0f6ae60efb2c29fb597a498203db1/Hy-MT2-1.8B-Q4_K_M.gguf',
                 'https://fixture.invalid/neutral-hunyuan.gguf'),('1133080448',str(len(data))),
                ('dc5f44fcf1fa496ee7ad725982c0c8c553a4de00259b53af84c4b89fb0c06699',hashlib.sha256(data).hexdigest())]:
    s=change(s,old,new)
pin.write_text(s)
header='#include "'+str(Path('tools/hymt-load-qa/observe.hpp').resolve())+'"\n'
loader=Path('third_party/llama.cpp/src/llama-model-loader.cpp')
s=loader.read_text()
s=change(s,'        size_done += n_size;','        size_done += n_size;\n        hyqa::tensor(size_done,n_size);')
loader.write_text(header+s)
jni=Path('app/src/main/cpp/translator/translate.cpp')
s=jni.read_text()
for old,new in [
    ('if (input) std::fclose(input);','if (input) std::fclose(input); hyqa::mark("closed",1);'),
    ('session->model = llama_model_load_from_file_ptr(session->input, model_params);',
     'session->model = llama_model_load_from_file_ptr(session->input, model_params);\n        hyqa::mark("loader-return", session->model != nullptr);'),
    ('session->ctx = llama_init_from_model(session->model, context);',
     'session->ctx = llama_init_from_model(session->model, context);\n        hyqa::mark("context", session->ctx != nullptr);'),
    ('throw std::runtime_error("Local translation prompt processing failed.");',
     'throw std::runtime_error("Local translation prompt processing failed.");\n            hyqa::mark("prompt",std::min(128,nt-from));'),
    ('throw std::runtime_error("Local translation generation failed.");',
     'throw std::runtime_error("Local translation generation failed.");\n            hyqa::mark("generated",i+1);')
]:
    s=change(s,old,new)
jni.write_text(header+s)
print('Disposable fixture:',len(data),'bytes, SHA-256',hashlib.sha256(data).hexdigest())
