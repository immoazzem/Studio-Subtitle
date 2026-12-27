#!/usr/bin/env python3
"""Replay ONLY the shipping ARM64 compile commands for the two changed JNI bridges, syntax-only.
Short JNI exports don't encode argument types. Use any pre-existing release Ninja trees; no APK,
object, key or product source is touched. An obsolete ABI must fail for the correct symbol(s).
"""
import json
import os
from pathlib import Path
import shlex
import subprocess as sp
import tempfile

root=Path.cwd()
entries={
    "app/src/main/cpp/native_asr.cpp": [
        ("jfloatArray","NativeAsr_detectWithSettings","jlong,jfloatArray,jfloat,jfloat,jfloat"),
        ("jfloatArray","NativeAsr_chronosVadProbabilities","jlong,jfloatArray"),
    ],
    "app/src/main/cpp/translator/translate.cpp": [
        ("jlong","StudioTextTranslator_nativeOpenVerified","jstring,jint,jint"),
        ("jbyteArray","StudioTextTranslator_nativeTranslate","jlong,jbyteArray"),
    ],
}
ninja=Path(os.environ["ANDROID_HOME"])/"cmake/3.22.1/bin/ninja"
builds=[*Path("app/.cxx").glob("**/arm64-v8a/build.ninja"),
        Path("app/build/intermediates/studio-translator-cmake/build.ninja")]
commands={}
for build in builds:
    if not build.is_file(): continue
    rows=json.loads(sp.check_output([str(ninja),"-C",str(build.parent),"-t","compdb"],text=True))
    for row in rows:
        if "file" not in row: continue
        src=(Path(row["directory"])/row["file"]).resolve()
        if not src.is_relative_to(root): continue
        key=str(src.relative_to(root))
        if key not in entries: continue
        cmd=shlex.split(row["command"])
        if not any("aarch64" in a and "android" in a for a in cmd) or "-DNDEBUG" not in cmd: continue
        # A plain compiler call: do not reevaluate shell or launch a separate linker.
        assert Path(cmd[0]).name in ("clang++","clang") and "-c" in cmd,cmd
        assert str(src) in cmd or row["file"] in cmd,(src,cmd)
        args=[cmd[0]]
        it=iter(cmd[1:])
        for a in it:
            if a in ("-MD","-MMD","-c"): continue
            if a in ("-MF","-MT","-MQ","-o"): next(it);continue
            args.append(a)
        commands[key]=(Path(row["directory"]),args)
assert commands.keys()==entries.keys(),("Missing actual production compile commands",commands.keys(),builds)
with tempfile.TemporaryDirectory() as tmp:
    declarations=Path(tmp)/"expected-jni.hpp"
    for key,sigs in entries.items():
        cwd,args=commands[key]
        for missing in (True,False):
            suffix="" if missing else ",jobject"
            declarations.write_text("#include <jni.h>\n"+"".join(
                f'extern "C" JNIEXPORT {ret} JNICALL Java_com_studiosubtitle_{name}(JNIEnv*,jobject,{parms}{suffix});\n'
                for ret,name,parms in sigs))
            p=sp.run([*args,"-fsyntax-only","-include",str(declarations)],cwd=cwd,text=True,stdout=sp.PIPE,stderr=sp.STDOUT)
            if missing:
                assert p.returncode!=0 and all("Java_com_studiosubtitle_"+s[1] in p.stdout for s in sigs),p.stdout
                assert "conflicting types" in p.stdout or "conflicting declaration" in p.stdout,p.stdout
                print("CONTROL-ABI negative control: obsolete callback-less prototypes rejected for", [v[1] for v in sigs])
            else:
                assert p.returncode==0,p.stdout
                print("CONTROL-ABI exact prototype accepted by ARM64 production compiler:",[v[1] for v in sigs])
