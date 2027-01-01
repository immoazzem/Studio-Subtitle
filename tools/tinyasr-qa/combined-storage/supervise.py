"""Fresh local child processes only. The observer pauses the real libc selector rename."""
from pathlib import Path
import json, os, signal, subprocess, sys, time

out, nine, fifteen, observer = sys.argv[1:]
root = Path(out).resolve()
main = "com.studiosubtitle.CombinedColdKt"
def java(cp, role, phase, work):
    return ["java", "-cp", cp, main, role, phase, str(work)]
def read_cues(f):
    return [c["text"] for c in json.loads(f.read_text())]
def read_raw(f):
    return [c.splitlines()[2] for c in f.read_text().strip().split("\n\n")]
for phase, point, expected_head in (("legacyBefore","before",None),("selectedBefore","before","a"),("selectedAfter","after","b")):
    work=root/phase; work.mkdir(mode=0o700)
    subprocess.run(java(nine,"seed",phase,work),check=True,timeout=30)
    disk=work/"files/studio/projects"
    assert not (disk/"subject.json").exists() and (disk/"subject.json.bak").is_file()
    for suffix in (".cues",".en.cues",".raw-ja.srt"): assert (disk/("subject"+suffix+".bak")).is_file()
    committed_english=(disk/"subject.en.cues.bak").read_bytes()
    neighbor=(disk/"neighbor.cues").read_bytes()
    metadata=(disk/"subject.json.bak").read_bytes()
    env={**os.environ, "LD_PRELOAD":observer, "TRACK_GATE_ROOT":str(work), "TRACK_GATE_POINT":point}
    proc=subprocess.Popen(java(fifteen,"writer",phase,work),env=env)
    try:
        deadline=time.monotonic()+25
        while not (work/"ack").is_file():
            assert proc.poll() is None and time.monotonic()<deadline, (phase,proc.poll())
            time.sleep(.01)
        pid=int((work/"ack").read_text()); assert pid==proc.pid and pid!=os.getpid()
        # The handle is tied to the child we launched even on PID reuse. Nothing else is signalled.
        fd=os.pidfd_open(pid)
        try:
            cmdline=(Path("/proc")/str(pid)/"cmdline").read_bytes()
            assert (main.encode()+b"\0writer\0"+phase.encode()+b"\0"+str(work).encode()+b"\0") in cmdline
            tag="a" if phase=="legacyBefore" else "b"
            assert read_cues(disk/f"subject.ja-{tag}.cues")==["New edited A.","New edited B."]
            assert read_raw(disk/f"subject.ja-{tag}.raw-ja.srt")==["New raw A.","New raw B.","New raw C."]
            head=disk/"subject.ja-head"; pending=disk/"subject.ja-head.pending"
            assert (head.read_text() if head.exists() else None)==expected_head
            assert (not pending.exists()) if point=="after" else pending.read_text()==tag
            print(f"ACK-JOIN phase={phase} writer={pid} candidate={tag} selected={expected_head or 'legacy'}",flush=True)
            signal.pidfd_send_signal(fd,signal.SIGKILL)
        finally: os.close(fd)
        assert proc.wait(timeout=10)==-signal.SIGKILL
    finally:
        if proc.poll() is None: proc.kill();proc.wait(timeout=10)
    cold=subprocess.run(java(fifteen,"reader",phase,work),check=True,timeout=30,capture_output=True,text=True)
    assert f"COLD-JOIN phase={phase} reader=" in cold.stdout
    rid=int(cold.stdout.split(" reader=")[1].split()[0]);assert rid!=pid
    assert (disk/"subject.en.cues").read_bytes()==committed_english
    assert (disk/"neighbor.cues").read_bytes()==neighbor and (disk/"subject.json").read_bytes()==metadata
    print(f"KILLED-JOIN phase={phase} writer={pid} signal=9",flush=True)
    print(cold.stdout.strip(),flush=True)
print("JOINED RESULT: 3 acknowledged writer SIGKILLs, 3 different cold reader JVMs passed.",flush=True)
