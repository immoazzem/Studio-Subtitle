"""Kill only the disposable JVM that acknowledges the exact selector rename."""
from pathlib import Path
from xml.etree.ElementTree import parse
import json, os, signal, subprocess, time

tmp=Path(os.environ["RUNNER_TEMP"])
base=tmp/"pair-gates"
base.mkdir(mode=0o700)
klass="com.studiosubtitle.AtomicPairTest"
cmd=["bash","gradlew","-I",str(tmp/"parser.gradle"),"-PskipNative","--no-daemon",":app:testDebugUnitTest","--rerun","--tests"]
expected_new=["朝です。","𠮷 <&>","終わり。"]
old_edit=["以前の編集。","古い行。"]
old_raw=["元の認識。"]
def texts(file):
    return [c["text"] for c in json.loads(file.read_text())]
def raw_texts(file):
    return [b.splitlines()[2] for b in file.read_text().strip().split("\n\n")]
def read_xml(name):
    result=parse("app/build/test-results/testDebugUnitTest/TEST-"+klass+".xml").getroot()
    assert [int(result.get(k)) for k in ("tests","failures","errors","skipped")]==[1,0,0,0]
    assert result.find("testcase").get("name")==name
    return result.findtext("system-out","")
def evaluate(phase):
    root=base/phase;root.mkdir(mode=0o700);(root/"phase").write_text(phase)
    env=os.environ.copy();env["TRACK_GATE_ROOT"]=str(root)
    if phase=="normal":
        subprocess.run(cmd+[klass+".ordinarySuccessAndStoreContracts"],env=env,check=True,timeout=400)
        out=read_xml("ordinarySuccessAndStoreContracts")
        assert "CONTROL normal=3" in out
        print(out,flush=True);return
    writer_env=env.copy()
    writer_env["TRACK_GATE_POINT"]="after" if phase=="after" else "before"
    writer_env["LD_PRELOAD"]=str(tmp/"native/rename_gate.so")
    log=root/"writer.log"
    with log.open("w") as stream:
        writer=subprocess.Popen(cmd+[klass+".writer"],env=writer_env,stdout=stream,stderr=subprocess.STDOUT)
    until=time.monotonic()+510
    while not (root/"ack").is_file():
        if writer.poll() is not None or time.monotonic()>until:
            print(log.read_text()[-9000:],flush=True)
            raise RuntimeError(f"{phase}: no acknowledgement; writer exit={writer.poll()}")
        time.sleep(.08)
    pid=int((root/"ack").read_text());proc=Path("/proc")/str(pid)
    handle=os.pidfd_open(pid)
    try:
        assert b"GradleWorkerMain" in (proc/"cmdline").read_bytes()
        assert (proc/"cwd").resolve().is_relative_to(Path.cwd())
        files=root/"files/studio/projects";prior=root/"initial/studio/projects"
        head=files/"subject.ja-head"
        nextslot="a" if phase=="before" else "b"
        assert texts(files/f"subject.ja-{nextslot}.cues")==expected_new
        assert raw_texts(files/f"subject.ja-{nextslot}.raw-ja.srt")==expected_new
        assert texts(files/"subject.cues")==old_edit and raw_texts(files/"subject.raw-ja.srt")==old_raw
        if phase=="before":
            assert not (prior/"subject.ja-head").exists() and not head.exists()
        else:
            assert (prior/"subject.ja-head").read_bytes()==b"a"
            assert head.read_bytes()==(b"b" if phase=="after" else b"a")
            assert texts(files/"subject.ja-a.cues")==old_edit and raw_texts(files/"subject.ja-a.raw-ja.srt")==old_raw
        pending=files/"subject.ja-head.pending"
        if phase=="after": assert not pending.exists()
        else: assert pending.read_text()==nextslot
        print(f"ACK phase={phase} writer={pid} candidate={nextslot} candidate-edited=3 candidate-raw=3 selector={head.read_text() if head.exists() else 'legacy'}",flush=True)
        signal.pidfd_send_signal(handle,signal.SIGKILL)
    finally: os.close(handle)
    rc=writer.wait(timeout=100)
    assert rc!=0 and "non-zero exit value 137" in log.read_text(),log.read_text()[-3500:]
    print(f"KILLED phase={phase} signal=9 writer={pid} workerExit=137 gradleExit={rc}",flush=True)
    (root/"killed").write_text(str(pid))
    subprocess.run(cmd+[klass+".coldReader"],env=env,check=True,timeout=360)
    out=read_xml("coldReader")
    assert f"COLD phase={phase} writer={pid} reader=" in out
    print(out,flush=True)
for phase in ["before","beforeSelected","after","normal"]:
    evaluate(phase)
print("Three acknowledged writer kills; three fresh-JVM reopens and an uninterrupted control passed.")
