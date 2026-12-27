"""Drive authentic opaque result getters -> Python Session._read_result without a model or ML stack."""
import ast
import ctypes as C
import dataclasses
import hashlib
import subprocess
import sys
from pathlib import Path
from types import ModuleType, SimpleNamespace
from typing import List, Optional, Tuple

def blob(root, filename, sha):
    raw = (root / filename).read_bytes()
    assert hashlib.sha1(b"blob " + str(len(raw)).encode() + b"\0" + raw).hexdigest() == sha
    return raw.decode()

def get_reader(root):
    native = blob(root, "crispasr_c_api.cpp", "1ad7b03830cff5fec11cd6d32cacdbe5f87541d3")
    py = blob(root, "_binding.py", "7b1811831a7fb0cd2d493a4ffbb0e5da6b2e9419")
    def block(begin, end):
        i = native.index(begin)
        return native[i:native.index(end, i)]
    # Build the pinned C ABI's structures, word builder and getters. Only filling/clearing an
    # already decoded result is synthetic. Neither the word records nor the Python result are invented.
    cpp = ('#include <cstdint>\n#include <vector>\n#include <string>\n#include <utility>\n'
           '#define CA_EXPORT extern "C"\n' + block("struct crispasr_session_seg {", "struct crispasr_session {")
           + block("struct crispasr_session_result {", "// #533:")
           + "using ca_token_record = crispasr_session_seg::token;\n"
           + block("static std::vector<crispasr_session_seg::word> emit_words_from_tokens(", "// Match the CLI")
           + block("CA_EXPORT int crispasr_session_result_n_segments(", "CA_EXPORT void crispasr_free_aligner_cache(")
           + """
static crispasr_session_result held;
CA_EXPORT void* start_record(const char* label) {
    held.segments.clear();
    auto& seg = held.segments.emplace_back(); seg.text = label; seg.t0=0; seg.t1=68;
    return &held;
}
CA_EXPORT void add_token(const char* bytes, int64_t a, int64_t b) {
    held.segments[0].tokens.push_back({bytes, a, b, 1.0f, {}});
}
CA_EXPORT void finish_record() {
    auto& seg=held.segments[0]; seg.words=emit_words_from_tokens(seg.tokens);
}
""")
    libfile = root / "binding-fixture.so"
    subprocess.run(["c++","-std=c++17","-shared","-O2","-fPIC","-x","c++","-","-o",str(libfile)],
                   input=cpp, text=True, check=True)
    lib = C.CDLL(str(libfile))
    def signature(name, result, *types):
        fn = getattr(lib, name)
        fn.argtypes, fn.restype = types, result
    p, i, n, s = C.c_void_p, C.c_int, C.c_int64, C.c_char_p
    signature("start_record",p,s); signature("add_token",None,s,n,n); signature("finish_record",None)
    def result(name, restype, *params):
        signature("crispasr_session_result_" + name, restype, p, *params)
    result("n_segments",i)
    for name in ("text","t0","t1","speaker"):
        result("segment_"+name,s if name in ("text","speaker") else n,i)
    for item in ("word","token"):
        result("n_"+item+"s",i,i)
        for name,type_ in (("text",s),("t0",n),("t1",n),("p",C.c_float)):
            result(item+"_"+name,type_,i,i)
    ns = ModuleType("qa_crisp_session")
    sys.modules[ns.__name__] = ns
    ns.__dict__.update(dataclass=dataclasses.dataclass, field=dataclasses.field, List=List, Optional=Optional, Tuple=Tuple)
    tree = ast.parse(py)
    classes = [n for n in tree.body if getattr(n,"name",None) in ("TokenAlternative","SessionWord","SessionToken","SessionSegment")]
    [cls] = [n for n in tree.body if getattr(n,"name",None) == "Session"]
    [method] = [n for n in cls.body if getattr(n,"name",None) == "_read_result"]
    assert len(classes)==4
    tree.body = classes + [method]
    exec(compile(tree,"pinned CrispASR _binding.py","exec"), ns.__dict__)
    session = SimpleNamespace(_lib=lib,raise_callback_error=lambda: None)
    def read(label, records):
        result = lib.start_record(label.encode())
        for a,b,t in records: lib.add_token(t,a,b)
        lib.finish_record()
        return ns._read_result(session,result)
    # ABI-only: these pairs are not claimed to be produced by ordinary Whisper inference.
    for a,b in ((-1,10),(20,19),(10,-1),(10,10)):
        one, = read("A",[(a,b,b"A")])
        expected = (0.1,0.1) if a==b==10 else (None,None)
        assert (one.words[0].start,one.words[0].end)==(one.tokens[0].start,one.tokens[0].end)==expected
    return read
