"""Supervise only the JVM that acknowledges this private per-run fixture boundary."""
from pathlib import Path
from xml.etree.ElementTree import parse
import json, os, signal, subprocess, sys, time

root=Path(os.environ["TRACK_GATE_ROOT"])
root.mkdir(mode=0o700)
klass="com.studiosubtitle.TinyTrackBoundaryTest"
cmd=["bash","gradlew","-I",os.environ["RUNNER_TEMP"]+"/parser.gradle","-PskipNative","--no-daemon",":app:testDebugUnitTest","--tests"]
w=subprocess.Popen(cmd+[klass+".writer"])
end=time.monotonic()+660
while not (root/"ack").is_file():
    if w.poll() is not None: raise RuntimeError(f"writer exited before boundary: {w.returncode}")
    if time.monotonic()>end: raise TimeoutError("no boundary acknowledgement")
    time.sleep(.1)
pid=int((root/"ack").read_text())
p=Path("/proc")/str(pid)
fd=os.pidfd_open(pid)
try:
    assert b"GradleWorkerMain" in (p/"cmdline").read_bytes() and (p/"cwd").resolve().is_relative_to(Path.cwd())
    # The target produced the run-specific ack and still holds the same PID handle.
    before=root/"initial"/"studio"/"projects"
    at=root/"files"/"studio"/"projects"
    assert not (at/"subject.raw-ja.srt.host-stage").exists()
    assert (at/"subject.raw-ja.srt").read_bytes()==(before/"subject.raw-ja.srt").read_bytes()
    old=json.loads((before/"subject.cues").read_text())
    new=json.loads((at/"subject.cues").read_text())
    assert len(old)==2 and [c["text"] for c in new]==["朝です。","𠮷 <&>","終わり。"]
    print(f"ACK writer={pid} edited=2->3 raw=unchanged rawStage=absent",flush=True)
    signal.pidfd_send_signal(fd,signal.SIGKILL)
finally: os.close(fd)
exitcode=w.wait(timeout=90)
assert exitcode!=0,exitcode
print(f"KILLED signal=9 writer={pid} gradleExit={exitcode}",flush=True)
(root/"killed").write_text(str(pid))
subprocess.run(cmd+[klass+".coldReader"],check=True,timeout=300)
r=parse("app/build/test-results/testDebugUnitTest/TEST-"+klass+".xml").getroot()
out=r.findtext("system-out","")
assert [int(r.get(k)) for k in ("tests","failures","errors","skipped")]==[1,0,0,0]
assert r.find("testcase").get("name")=="coldReader"
assert f"COLD_MIX writer={pid} reader=" in out and "edited=new:3 raw=old:1 saved=true error=none" in out
print(out)
print("REPRODUCED: cross-file atomicity invariant is RED; diagnostic reader 1/1.")
