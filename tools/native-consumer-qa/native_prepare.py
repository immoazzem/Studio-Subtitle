#!/usr/bin/env python3
"""Exact public/disposable experiment only. Only the fixed debug loopback origin, no external model origins or uploads."""
import argparse, hashlib, io, os, re, shutil, subprocess, sys, tarfile
from pathlib import Path
from zipfile import ZipFile
from fixture import generate
Q=Path(__file__).resolve().parent
ROOT=Q.parents[1]
sys.path.insert(0,str(ROOT/"tools/private-generation-qa"))
import journey_preflight as guard
import linkfree_prepare as qualified
sys.path.insert(0,str(ROOT/"tools/owner-retirement-qa"))
import retirement_overlay as retirement
old=qualified.reader.prior.previous
REF="refs/heads/qa/rolling-successor-preparing-crash"
BASE="261846f0f3b0af0e80f0178e1e101fa855061820"
MAIN=Path("app/src/main/java/com/studiosubtitle")
DEBUG=Path("app/src/debug/java/com/studiosubtitle")
TEST=Path("app/src/androidTest/java/com/studiosubtitle")
CASES=("volumeWitnessAtPipelinePause","resumeHttpAndKillTerminalCopy","recoverAndStopRealDetector","prepareRetirementAndWait","commitRetirementAndWait","coldRetiredThenProvider","continueRetiredSuccessorAfterKill")
def source():
    guard.REF=REF;guard.BASE=BASE;guard.source()
    old.BASE=BASE
def rep(s,a,b):
    if s.count(a)!=1: raise ValueError("ambiguous disposable overlay: "+a[:70])
    return s.replace(a,b)
def change(path,a,b):
    path.write_text(rep(path.read_text(),a,b))
def trace_writer(s):
    # Read-only hooks observe the ORIGINAL critical section and kernel operations.
    # No second descriptor is opened on an ACTIVE conflict.
    s=rep(s,"    BoundModelJob(Path root,UUID owner,Spec spec)","    private long qaAttempt;private String qaRole;\n    BoundModelJob(Path root,UUID owner,Spec spec)")
    s=rep(s,'            must(!ACTIVE.contains(lockPath),"writer busy");',
        '            qaRole=QaJobTrace.role();qaAttempt=QaJobTrace.trying(owner,qaRole);\n'
        '            if(ACTIVE.contains(lockPath))QaJobTrace.busy(owner,qaAttempt,qaRole,lockPath);\n'
        '            must(!ACTIVE.contains(lockPath),"writer busy");')
    s=rep(s,"ACTIVE.add(lockPath);registered=true;","ACTIVE.add(lockPath);registered=true;\n                QaJobTrace.acquired(owner,qaAttempt,qaRole,lockPath);")
    return rep(s,"holder.close();ACTIVE.remove(lockPath);registered=false;","holder.close();ACTIVE.remove(lockPath);registered=false;\n            QaJobTrace.released(owner,qaAttempt,qaRole,lockPath);")
def trace_final_refresh(s):
    # Do not change which state is published, when it is published or which refresh runs.
    return rep(s,"                refresh()\n            }\n        }\n        if (background) StudioBackgroundService",
        "                QaCleanupTrace.aroundFinalRefresh { refresh() }\n            }\n        }\n        if (background) StudioBackgroundService")
def successor_admission(s):
    return rep(s,"    fun acquireOwned(",'''    // The committed retirement and exact issued row bind the already-owned
    // observer lease under admission, without a new enqueue callback.
    internal fun qaPreviewPreparing(lease:QaSuccessorContinuation.Lease):QaSuccessorContinuation.Grant {
        inDefaultProcess()
        var grant:QaSuccessorContinuation.Grant?=null
        slot.qaRetiredProvider({ grant=QaSuccessorContinuation.previewPreparing(ctx,models,lease) }, { Unit })
        return checkNotNull(grant)
    }
    internal fun qaRetiredColdSuccessor(lease:QaSuccessorContinuation.Lease):QaSuccessorContinuation.Grant {
        inDefaultProcess()
        var grant:QaSuccessorContinuation.Grant?=null
        slot.qaRetiredProvider({ grant=QaSuccessorContinuation.bind(ctx,models,lease) }, { Unit })
        return checkNotNull(grant)
    }
    fun acquireOwned(''')
def successor_observation(s):
    # Execute at the accepted binder return inside the real original handoff.
    # Only the throwaway, synthetic successor invokes this one-shot nonreturning gate.
    s=rep(s,"            val id = downloads.enqueue(request)",
        "            val id = downloads.enqueue(request)\n            if(qaProvider(model))QaPreparingBoundary.afterEnqueue(id,token)")
    s=rep(s,"        continueOnly: Boolean,\n","        continueOnly: Boolean,\n        qaColdSuccessor: Boolean = false,\n")
    s=rep(s,"        if (continueOnly) StudioOwnedFixtureFactory.legacyWrite(context, directory) { Unit }",
        '''        val qaLease=if(qaColdSuccessor) {
            if(!continueOnly || models.size!=1 || !qaProvider(models.single()) || replace.isNotEmpty())
                throw ExclusiveTransferSlot.Held("Only an exact issued neutral successor can be observed")
            QaSuccessorContinuation.enter()
        } else null
        try {
        val qaGrant=qaLease?.let{admission.qaRetiredColdSuccessor(it)}
        if(qaLease==null && continueOnly) StudioOwnedFixtureFactory.legacyWrite(context, directory) { Unit }''')
    s=rep(s,"            try { observe(model, checkTransfer, report) }",
        "            try { observe(model, checkTransfer, report, qaLease=qaLease, qaGrant=qaGrant) }")
    s=rep(s,"        issues.first?.let { throw it }\n    }\n\n    private suspend fun observe",
        "        issues.first?.let { throw it }\n        } finally { if(qaLease!=null)QaSuccessorContinuation.leave(qaLease) }\n    }\n\n    private suspend fun observe")
    s=rep(s,"                                completedAtStopId: Long? = null) {",
        "                                completedAtStopId: Long? = null, qaLease:QaSuccessorContinuation.Lease?=null, qaGrant:QaSuccessorContinuation.Grant?=null) {")
    s=rep(s,"        val id = trackedId(model)\n        check(completedAtStopId",
        '''        fun qaCurrent() {
            if(qaLease!=null)QaSuccessorContinuation.checkCurrent(context,directory,qaLease,checkNotNull(qaGrant))
        }
        qaCurrent()
        val id = qaGrant?.id ?: trackedId(model)
        if(qaGrant!=null && preferences.getLong(model.name,-1L)!=id)
            throw ExclusiveTransferSlot.Held("The issued neutral successor no longer matches")
        check(completedAtStopId''')
    # Interpose no cleanup on candidate mismatch/failure; existing behavior for
    # ordinary noncandidate paths is strictly untouched. Verify current identity
    # at every observation and at the final prepublication boundary.
    a=s.index("    private suspend fun observe("); b=s.index("    private fun label(",a)
    body=s[a:b].replace("finishFailure(model, id, checkStop, ","failed(").replace("finishFailure(model, id, checkStop,\n","failed(\n")
    body=rep(body,"        if (id == AWAITING_ANDROID_ID)",'''        fun failed(reason:String) {
            if(qaGrant!=null)throw ExclusiveTransferSlot.Held(reason)
            finishFailure(model,id,checkStop,reason)
        }
        if (id == AWAITING_ANDROID_ID)''')
    body=rep(body,"            val row = lookup(id) ?:","            qaCurrent()\n            val row = lookup(id) ?:")
    body=rep(body,"                            if (!publish(destination))","                            qaCurrent()\n                            if (!publish(destination))")
    return s[:a]+body+s[b:]
def successor_watcher(s):
    # Only the cold restoration catalog and restore-only fetch choice are
    # injected. Actual Activity, ViewModel init, watcher, progress and UI remain.
    s=rep(s,"        val catalog = downloadCatalog()\n        try {","        try {\n            val catalog = qaRestoreCatalog()")
    s=rep(s,"    private fun downloadCatalog() = studioBackupCatalog()",
        '''    private fun qaRestoreCatalog() = if(QaSuccessorContinuation.selected(ctx))
        listOf(QaSuccessorContinuation.model) else downloadCatalog()
    private fun downloadCatalog() = studioBackupCatalog()''')
    s=rep(s,"        } else if (restore) downloadCatalog() else files","        } else if (restore) qaRestoreCatalog() else files")
    return rep(s,"transfers.fetch(authorized, continueOnly = observeOnly, replace = if (observeOnly) emptyMap() else replace,",
        '''transfers.fetch(authorized, continueOnly = observeOnly,
                            qaColdSuccessor = restore && observeOnly && control.ticket==null &&
                                authorized==listOf(QaSuccessorContinuation.model) && QaSuccessorContinuation.selected(ctx),
                            replace = if (observeOnly) emptyMap() else replace,''')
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
def chunks_api(chunks):
    change(chunks,"final long count;final String tag,stream;","final long count,original;final String tag,stream,originalSum;")
    change(chunks,"Receipt(long n,String t,String id){count=n;tag=t;stream=id;}",
        "Receipt(long n,String t,String id,long first,String firstHash){count=n;tag=t;stream=id;original=first;originalSum=firstHash;}")
    change(chunks,"return new Receipt(count,tag,stream);","return new Receipt(count,tag,stream,original,osum);")
    change(chunks,"static void copyTerminal(BoundModelJob job,UUID g,BoundModelJob.Spec spec,OutputStream out)",
        "static Receipt copyTerminal(BoundModelJob job,UUID g,BoundModelJob.Spec spec,OutputStream out)")
    change(chunks,"verify(db,g,spec,true,null,out);\n                db.setTransactionSuccessful();",
        "Receipt receipt=verify(db,g,spec,true,null,out);\n                db.setTransactionSuccessful();\n                return receipt;")
def prepare(target):
    source()
    tmp=Path(os.environ["RUNNER_TEMP"]).resolve()
    assert target.resolve()==tmp/"studio-http-native-bridge" and not target.exists()
    target.mkdir()
    archive=old.git(ROOT,"archive","--format=tar","HEAD")
    with tarfile.open(fileobj=io.BytesIO(archive),mode="r:") as tf: tf.extractall(target,filter="data")
    old.rewrite(target,old.git(ROOT,"show",f"{BASE}:{old.JOBS}").decode());old.disable_extra_origins(ROOT,target)
    manifest=target/"app/src/debug/AndroidManifest.xml"
    assert manifest.read_text()==old.DEBUG_MANIFEST
    assert (target/old.CONFIG).read_text()==old.NETWORK
    assert 'android.permission.INTERNET' in (target/"app/src/main/AndroidManifest.xml").read_text()
    # Retain the existing debug allowlist; do not add a permission. All other
    # model origins are rewritten to unserved loopback addresses.
    # This component exists only in the locally assembled throwaway debug APK. It never
    # starts the default process / edits model storage and requests no Android permission.
    change(manifest,'android:networkSecurityConfig="@xml/qa_pipeline_owned_network"/>',
        'android:networkSecurityConfig="@xml/qa_pipeline_owned_network"><receiver android:name=".StageWitnessReceiver" android:exported="true" android:process=":stagewitness"/></application>')
    data,unused=generate(tmp/"whisperseg-qa")
    digest=lambda b:hashlib.sha256(b).hexdigest()
    def pin(path,key,b,url="http://127.0.0.1:9/unreachable"):
        s=path.read_text()
        s,n=re.subn(key+r'"http://127\.0\.0\.1:37371/blocked/[^"]+",\s*\d+,\s*"[a-f0-9]{64}"',lambda m:m[1]+'"'+url+'", '+str(len(b))+', "'+digest(b)+'"',s)
        assert n==1,path
        path.write_text(s)
    pin(target/MAIN/"StudioJobs.kt",r'(val whisperSeg = Model\("whisperseg-ja-asmr\.onnx",\s*)',data,"http://127.0.0.1:37372/model")
    pin(target/MAIN/"StudioPresets.kt",r'(private fun animeModel\(\) = StudioModels\.Model\(\s*"ggml-anime-whisper-q5_0\.bin",\s*)',unused)
    assert len(data)==24607
    worker=target/DEBUG/"OwnedFixtureWorker.java"
    change(worker,'new BoundModelJob.Spec("qa-owned-original.bin",URL,OwnedFixtureHeaders.TOTAL,',
        'new BoundModelJob.Spec("whisperseg-ja-asmr.onnx",URL,OwnedFixtureHeaders.TOTAL,')
    change(worker,'6f9073902d18081233fe8745c5bb0ae12411ab08988e79dbdd74a4913ed49e1b',digest(data))
    chunks_api(target/DEBUG/"OwnedFixtureChunks.java")
    jobs=target/MAIN/"StudioJobs.kt"
    change(jobs,"private fun speechState(pin: StudioModels.Model) = StudioSpeechFiles.state(store.modelLocations(listOf(pin)),pin)",
        "private fun speechState(pin: StudioModels.Model) = if(pin === StudioModels.whisperSeg) QaNativeLease.state(ctx) else StudioSpeechFiles.state(store.modelLocations(listOf(pin)),pin)")
    jobs.write_text(successor_watcher(trace_final_refresh(jobs.read_text())))
    lock=target/MAIN/"BoundModelJob.java"
    lock.write_text(trace_writer(lock.read_text()))
    # The prior unrelated candidate/settlement adapter is not this lineage.
    # Only this debug UI's Start/Pause/Resume actions remain reachable.
    factory=target/DEBUG/"StudioOwnedFixtureFactory.kt"
    change(factory,'''            if (owned is StudioOwnedFixtureController) when (panel.heading) {
                "Verified QA model", "QA candidate staged" ->
                    Button(onClick = owned::publishFixture, enabled = available) { Text("Publish QA fixture") }
                "QA fixture published; owner held" ->
                    Button(onClick = owned::settleFixture, enabled = available) { Text("Settle QA fixture") }
            }
''',"")
    # Never place generated detector bytes in an APK source asset or app storage.
    (target/DEBUG/"QaModelCatalog.kt").write_text("package com.studiosubtitle\ninternal object QaModelCatalog { const val SIZE: Long = "+str(len(data))+"L; const val SHA = \""+digest(data)+"\" }\n")
    for src,dst in ((Q/"QaNativeLease.kt",DEBUG),(Q/"QaSqlTerminal.java",DEBUG),(Q/"QaJobTrace.java",DEBUG),(Q/"QaCleanupTrace.kt",DEBUG),(Q/"QaSuccessorContinuation.kt",DEBUG),(Q/"QaPreparingBoundary.kt",DEBUG),(Q/"QaOrtRunWitness.kt",DEBUG),(Q/"NativeConsumerJourneyTest.kt",TEST),(Q/"VolumeWitness.kt",TEST),(Q/"StageWitnessReceiver.kt",DEBUG),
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
    qret=ROOT/"tools/owner-retirement-qa"
    for name in ("OwnerRetirement.java","QaOwnerHandoff.java"):
        out=target/DEBUG/name
        assert not out.exists()
        shutil.copyfile(qret/name,out)
    change(target/DEBUG/"QualifiedCreation.java",'n.equals("studio-model-owner-v1")||',
        'n.equals("studio-model-owner-v1")||n.equals("studio-transfer-retire-permit")||n.equals("studio-transfer-retire-decision")||')
    for name,fn in (("ExclusiveTransferSlot.java",retirement.admission_slot),
            ("StudioModelTransfer.kt",retirement.transfer),("StudioModelAdmission.kt",retirement.model_admission)):
        path=target/MAIN/name
        path.write_text(fn(path.read_text()))

    path=target/MAIN/"StudioModelAdmission.kt";path.write_text(successor_admission(path.read_text()))
    path=target/MAIN/"StudioModelTransfer.kt";path.write_text(successor_observation(path.read_text()))
    path=target/MAIN/"WhisperSegRuntime.kt";path.write_text(runtime(path.read_text()))
    path=target/MAIN/"StudioSpeechFiles.kt";path.write_text(speech(path.read_text()))
def apk(app,tests):
    source()
    def dex(z):
        names=[n for n in z.namelist() if re.fullmatch(r"classes(?:[0-9]+)?\.dex",n)]
        assert names
        return guard.dex_definitions(z,names),b"".join(z.read(n) for n in names)
    fixture=(Path(os.environ["RUNNER_TEMP"])/"whisperseg-qa"/"detector.onnx").read_bytes()
    assert len(fixture)==24607
    model_pin=hashlib.sha256(fixture).hexdigest().encode()
    def no_embedded_detector(z):
        # Detector can only originate at the host's HTTP endpoint, not assets,
        # raw resources or an earlier installed model. Reject the entire bytes
        # anywhere in either archive, and any substantial run of its unique docstring.
        assert not any(n.lower().endswith(".onnx") or "qa-native-terminal" in n for n in z.namelist())
        for item in z.infolist():
            if item.is_dir():continue
            raw=z.read(item)
            assert fixture not in raw and b"neutral-http-v1 "*128 not in raw,item.filename
    with ZipFile(app) as z:
        definitions,data=dex(z)
        for n in ("StageWitnessReceiver","QaJobTrace","QaCleanupTrace","QaSuccessorContinuation","QaPreparingBoundary","QaNativeLease","QaSqlTerminal","OwnerRetirement","QaOwnerHandoff","QaOrtRunWitness","OwnedFixtureWorker","OwnedFixtureChunks","RollingBanks$NativeLease","WhisperSegRuntime","StudioSpeechFiles"):
            assert ("Lcom/studiosubtitle/"+n+";").encode() in definitions
        for needle in old.all_model_needles(ROOT): assert needle not in data,"live catalog origin in APK"
        assert b"http://127.0.0.1:37372/model" in data and model_pin in data
        no_embedded_detector(z)
        assert "res/xml/qa_pipeline_owned_network.xml" in z.namelist()
        assert all("lib/x86_64/"+name in z.namelist() for name in ("libonnxruntime.so","libstudiosubtitle_jni.so","libqa_creationprobe.so","libqa_lockprobe.so","libqa_volumeprobe.so"))
        assert not any(n.startswith("lib/arm64-v8a/") for n in z.namelist())
    with ZipFile(tests) as z:
        no_embedded_detector(z)
        defs,data=dex(z);assert b"Lcom/studiosubtitle/NativeConsumerJourneyTest;" in defs
        assert b"Lcom/studiosubtitle/VolumeWitness;" in defs
        assert all(n.encode() in data for n in CASES)
        for needle in old.all_model_needles(ROOT): assert needle not in data,"live catalog origin in test APK"
    print("Disposable x86_64 DEX, exact loopback pin, no embedded detector, JNI and seven selected instrumentation entry points verified.",flush=True)
if __name__=="__main__":
    if sys.argv[1:]==["source"]: source()
    elif len(sys.argv)==3 and sys.argv[1]=="build": prepare(Path(sys.argv[2]))
    elif len(sys.argv)==4 and sys.argv[1]=="apk": apk(*sys.argv[2:])
    else: raise SystemExit("unknown phase")
