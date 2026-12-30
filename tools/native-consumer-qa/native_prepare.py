#!/usr/bin/env python3
"""Exact public/disposable experiment only. No model origin, no Internet permission, no uploads."""
import argparse, hashlib, io, os, re, shutil, subprocess, sys, tarfile
from pathlib import Path
from zipfile import ZipFile
from fixture import generate
Q=Path(__file__).resolve().parent
ROOT=Q.parents[1]
sys.path.insert(0,str(ROOT/"tools/private-generation-qa"))
import journey_preflight as guard
import linkfree_prepare as qualified
old=qualified.reader.prior.previous
REF="refs/heads/qa/rolling-native-consumer"
BASE="6a3499ae42b1f7b67d5c99160c2d1b75051e066c"
MAIN=Path("app/src/main/java/com/studiosubtitle")
DEBUG=Path("app/src/debug/java/com/studiosubtitle")
TEST=Path("app/src/androidTest/java/com/studiosubtitle")
CASES=("killWriterDuringTerminalCopy","recoverAndStopRealDetector","killReaderInNative","coldReopenThenReplace")
def source():
    guard.REF=REF;guard.BASE=BASE;guard.source()
    old.BASE=BASE
def rep(s,a,b):
    if s.count(a)!=1: raise ValueError("ambiguous disposable overlay: "+a[:70])
    return s.replace(a,b)
def change(path,a,b):
    path.write_text(rep(path.read_text(),a,b))
def speech(src):
    s=rep(src,"val dir=leaseDir(cache);val held=ArrayList<Held>()","val dir=leaseDir(cache);val held=ArrayList<Held>()\n        var rolling = false")
    pos='                for(location in locations(primary,legacy,pin)) {'
    s=rep(s,pos,'''                if(pin === StudioModels.whisperSeg) {
                    check(!rolling)
                    val fd=QaNativeLease.claim(cache,pin)
                    rolling=true
                    Os.symlink("/proc/self/fd/"+fd.fd,File(dir,pin.name).path)
                    continue
                }
'''+pos)
    s=rep(s,"val current={ check();held.forEach{it.current()} }","val current={ check();held.forEach{it.current()};if(rolling) QaNativeLease.current() }")
    return rep(s,"try { cleanup(dir) } finally { held.asReversed().forEach{it.close()} }",
        "try { cleanup(dir) } finally { try { held.asReversed().forEach{it.close()} } finally { if(rolling) QaNativeLease.finish() } }")
def runtime(src):
    # The two deliberate gates surround, but never substitute or catch, actual OrtSession.close().
    # If createSession or close throws with unknown native state there is no positive acknowledgment.
    s=rep(src,"    private val outputName: String,","    private val outputName: String,\n    private val nativeToken: Any,")
    s=rep(s,"            val session = OrtSession.SessionOptions().use", "            val nativeToken = QaNativeLease.entering(model)\n            val session = OrtSession.SessionOptions().use")
    s=rep(s,"WhisperSegRuntime(env, session, input.key, output.key)","WhisperSegRuntime(env, session, input.key, output.key, nativeToken)")
    # A successfully created but shape-incompatible session takes its genuine disposal route, too.
    s=rep(s,"                session.close()\n                throw error","                QaNativeLease.beforeClose(nativeToken)\n                session.close()\n                QaNativeLease.afterClose(nativeToken)\n                throw error")
    s=rep(s,"override fun close() = session.close()","override fun close() {\n        QaNativeLease.beforeClose(nativeToken)\n        session.close()\n        QaNativeLease.afterClose(nativeToken)\n    }")
    expr="session.run(mapOf(inputName to tensor), setOf(outputName), options)"
    s=rep(s,expr,"QaOrtRunWitness.observe { "+expr+" }")
    return rep(s,"FloatArray(outputFrames).also { values.get(it) }","FloatArray(outputFrames).also { values.get(it); QaOrtRunWitness.logits(it) }")
def prepare(target):
    source()
    tmp=Path(os.environ["RUNNER_TEMP"]).resolve()
    assert target.resolve()==tmp/"studio-native-consumer" and not target.exists()
    target.mkdir()
    archive=old.git(ROOT,"archive","--format=tar","HEAD")
    with tarfile.open(fileobj=io.BytesIO(archive),mode="r:") as tf: tf.extractall(target,filter="data")
    old.rewrite(target,old.git(ROOT,"show",f"{BASE}:{old.JOBS}").decode());old.disable_extra_origins(ROOT,target)
    manifest=target/"app/src/debug/AndroidManifest.xml"
    assert manifest.read_text()==old.DEBUG_MANIFEST
    manifest.write_text('<manifest xmlns:android="http://schemas.android.com/apk/res/android" xmlns:tools="http://schemas.android.com/tools"><uses-permission android:name="android.permission.INTERNET" tools:node="remove"/></manifest>\n')
    data,unused=generate(tmp/"whisperseg-qa")
    digest=lambda b:hashlib.sha256(b).hexdigest()
    def pin(path,key,b):
        s=path.read_text()
        s,n=re.subn(key+r'"http://127\.0\.0\.1:37371/blocked/[^"]+",\s*\d+,\s*"[a-f0-9]{64}"',lambda m:m[1]+'"http://127.0.0.1:9/unreachable", '+str(len(b))+', "'+digest(b)+'"',s)
        assert n==1,path
        path.write_text(s)
    pin(target/MAIN/"StudioJobs.kt",r'(val whisperSeg = Model\("whisperseg-ja-asmr\.onnx",\s*)',data)
    pin(target/MAIN/"StudioPresets.kt",r'(private fun animeModel\(\) = StudioModels\.Model\(\s*"ggml-anime-whisper-q5_0\.bin",\s*)',unused)
    assets=target/"app/src/debug/assets"
    assets.mkdir(exist_ok=True)
    (assets/"qa-native-terminal.onnx").write_bytes(data)
    (target/DEBUG/"QaModelCatalog.kt").write_text("package com.studiosubtitle\ninternal object QaModelCatalog { const val SIZE: Long = "+str(len(data))+"L; const val SHA = \""+digest(data)+"\" }\n")
    for src,dst in ((Q/"QaNativeLease.kt",DEBUG),(Q/"QaOrtRunWitness.kt",DEBUG),(Q/"NativeConsumerJourneyTest.kt",TEST),
                    (ROOT/"core/rolling-ownership/RollingBanks.java",DEBUG)):
        destination=target/dst/src.name
        assert not destination.exists()
        shutil.copyfile(src,destination)
    # Retain the exact prior Android borrowed-fd stream without copying the older test's selection machinery.
    prior=(ROOT/"tools/private-generation-qa/QaReadSelection.kt").read_text()
    assert prior.count("/** Unlisted logical asset.")==1
    (target/DEBUG/"QaFdInput.kt").write_text(prior.split("/** Unlisted logical asset.")[0])
    change(target/"app/build.gradle.kts","    namespace = \"com.studiosubtitle\"","    namespace = \"com.studiosubtitle\"\n    packaging { jniLibs.useLegacyPackaging = true }")
    qualified.build_helper(target)
    change(target/DEBUG/"QualifiedCreation.java",'n.equals("studio-epoch-enrollment")','(n.equals("studio-epoch-enrollment")||n.equals("qa-native-terminal"))')
    path=target/MAIN/"WhisperSegRuntime.kt";path.write_text(runtime(path.read_text()))
    path=target/MAIN/"StudioSpeechFiles.kt";path.write_text(speech(path.read_text()))
def apk(app,tests):
    source()
    def dex(z):
        names=[n for n in z.namelist() if re.fullmatch(r"classes(?:[0-9]+)?\.dex",n)]
        assert names
        return guard.dex_definitions(z,names),b"".join(z.read(n) for n in names)
    with ZipFile(app) as z:
        definitions,data=dex(z)
        for n in ("QaNativeLease","QaOrtRunWitness","RollingBanks$NativeLease","WhisperSegRuntime","StudioSpeechFiles"):
            assert ("Lcom/studiosubtitle/"+n+";").encode() in definitions
        for needle in old.all_model_needles(ROOT): assert needle not in data,"live catalog origin in APK"
        fixture=Path(os.environ["RUNNER_TEMP"])/"whisperseg-qa"/"detector.onnx"
        assert z.read("assets/qa-native-terminal.onnx")==fixture.read_bytes()
        assert all("lib/x86_64/"+name in z.namelist() for name in ("libonnxruntime.so","libstudiosubtitle_jni.so","libqa_creationprobe.so","libqa_lockprobe.so"))
        assert not any(n.startswith("lib/arm64-v8a/") for n in z.namelist())
    with ZipFile(tests) as z:
        defs,data=dex(z);assert b"Lcom/studiosubtitle/NativeConsumerJourneyTest;" in defs
        assert all(n.encode() in data for n in CASES)
    print("Disposable x86_64 DEX, no real model origins, fixture pins, JNI and four instrumentation entry points verified.",flush=True)
if __name__=="__main__":
    if sys.argv[1:]==["source"]: source()
    elif len(sys.argv)==3 and sys.argv[1]=="build": prepare(Path(sys.argv[2]))
    elif len(sys.argv)==4 and sys.argv[1]=="apk": apk(*sys.argv[2:])
    else: raise SystemExit("unknown phase")
