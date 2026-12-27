"""Add observation/barriers only to the disposable x86_64 test build. No trained ASR weights."""
from pathlib import Path
import hashlib, os, re
assert os.environ.get('GITHUB_ACTIONS') == 'true' and os.environ.get('GITHUB_REF') in ('refs/heads/qa/native-whisper-stop','refs/heads/qa/cumulative-project-release-gate')
dep=Path('third_party/crispasr')
def change(path, old, new):
    s=path.read_text()
    assert s.count(old)==1, (str(path),old[:80],s.count(old))
    path.write_text(s.replace(old,new))
fixture=dep/'models/for-tests-ggml-tiny.bin'
assert fixture.stat().st_size==575451
assert hashlib.sha256(fixture.read_bytes()).hexdigest()=='c486fb9f14a28b1c1dc252741a431646cc573450c900b9d9c406e10294aa01e6'
kt=Path('app/src/main/java/com/studiosubtitle/StudioJobs.kt')
s=kt.read_text()
rx=r'(val speech = Model\("whisper-turbo-q8\.bin",\s*)"https://huggingface\.co/[^"]+",\s*\d+, "[a-f0-9]{64}"\)'
s,n=re.subn(rx,lambda m:m[1]+'"https://fixture.invalid/empty-whisper", 575451, "c486fb9f14a28b1c1dc252741a431646cc573450c900b9d9c406e10294aa01e6")',s)
assert n==1
kt.write_text(s)
def prepend(p, s): p.write_text(s+'\n'+p.read_text())
api=dep/'src/crispasr_c_api.cpp'
prepend(api,'extern "C" void ssqa_enter(void); extern "C" void ssqa_exit(int);')
call='whisper_full(s->whisper_ctx, wparams, pcm, n_samples)'
change(api,'if ('+call+' != 0) {','ssqa_enter();\n        const int observed_whisper_status = '+call+';\n        ssqa_exit(observed_whisper_status);\n        if (observed_whisper_status != 0) {')
cpu=dep/'ggml/src/ggml-cpu/ggml-cpu.c'
prepend(cpu,'void ssqa_node(int); void ssqa_aborted(void);')
check='        if (state->ith == 0 && cplan->abort_callback &&'
change(cpu,check,'        if (state->ith == 0) ssqa_node(params.nth);\n'+check)
flag='            tp->ec    = GGML_STATUS_ABORTED;'
change(cpu,flag,flag+'\n            ssqa_aborted();')
# Observe real backend callback/data transitions, not a mock of the callback or its result.
backend=dep/'ggml/src/ggml-cpu/ggml-cpu.cpp'
prepend(backend,'extern "C" void ssqa_backend_binding(int,int,int);')
assignment='    ctx->abort_callback = abort_callback;\n    ctx->abort_callback_data = abort_callback_data;'
change(backend,assignment,
    '    const bool before_clear = ctx->abort_callback == nullptr && ctx->abort_callback_data == nullptr;\n'+assignment+
    '\n    ssqa_backend_binding(abort_callback != nullptr, before_clear, ctx->abort_callback == nullptr && ctx->abort_callback_data == nullptr);')
native=Path('app/src/main/cpp/native_asr.cpp')
prepend(native,'extern "C" void ssqa_closed(void);')
key='Java_com_studiosubtitle_NativeAsr_closeWhisper(JNIEnv*, jobject, jlong handle) {\n    if (handle) crispasr_session_close(from_handle<crispasr_session>(handle));'
change(native,key,key+'\n    if (handle) ssqa_closed();')
cm=Path('app/src/main/cpp/CMakeLists.txt')
with cm.open('a') as f: f.write('\ntarget_sources(studiosubtitle_jni PRIVATE "'+str(Path('tools/native-stop-qa/probe.c').resolve())+'")\n')
print('No callbacks, status codes, model results, or control decisions are manufactured by the probes.')
