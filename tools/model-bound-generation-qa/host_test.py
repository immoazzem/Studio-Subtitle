"""Real separate JVMs and a real controlled socket, using the same transfer adapter as Android."""
import fcntl, importlib.util, os, re, subprocess, tempfile, sys
from pathlib import Path
def load(name,path):
    spec=importlib.util.spec_from_file_location(name,path);m=importlib.util.module_from_spec(spec);spec.loader.exec_module(m);return m
old=load("old","tools/model-pause-receipt-qa/test_pause.py")
with tempfile.TemporaryDirectory() as tmp, old.OriginContext() as origin:
    root=Path(tmp)
    def cmd(action,*args):
        return ['java','-cp',os.environ['STUDIO_BOUND_CLASSES'],'com.studiosubtitle.HostProbe',action,tmp,origin.url,*args]
    def once(action,g,success=None):
        p=subprocess.run(cmd(action,g),text=True,capture_output=True,timeout=12)
        if success is None: assert p.returncode==2 and p.stdout.startswith("REFUSED "), (p.stdout,p.stderr)
        else: assert (p.returncode,p.stdout.strip())==(0,success),(p.stdout,p.stderr)
    live=old.Live(cmd('capture'))
    try:
        line=live.lines.get(timeout=10);g=re.fullmatch(r'OWNER ([a-f0-9-]{36})',line).group(1)
        live.until('STAGED 8193');d=root/('studio-model-job-'+g)
        # Verify from a separate OS process that the rejected same-JVM release didn't
        # silently drop the active kernel lock by closing another fd for its inode.
        with (d/'writer.lock').open('r+b') as f:
            try:fcntl.lockf(f,fcntl.LOCK_EX|fcntl.LOCK_NB)
            except BlockingIOError:pass
            else:raise AssertionError("same-process refusal lost the real kernel lock")
        once('legacy',g);once('release',g);live.send('PAUSE');live.until('PAUSED 8193')
        assert origin.closed.wait(8) and origin.requests==[old.FIRST]
        marker=(root/'studio-model-owner-v1').read_bytes();receipt=(d/'receipt').read_bytes()
        assert (d/'prefix.part').read_bytes()==old.BODY[:old.N];live.kill();assert live.proc.returncode<0
        with (d/'writer.lock').open('r+b') as f:fcntl.lockf(f,fcntl.LOCK_EX|fcntl.LOCK_NB)
        once('inspect',g,'PAUSED 8193');once('release',g);once('legacy',g)
        assert origin.requests==[old.FIRST] and (d/'receipt').read_bytes()==receipt
        origin.range_tag='"qa-stale"';once('resume',g);assert (d/'prefix.part').read_bytes()==old.BODY[:old.N] and (d/'receipt').read_bytes()==receipt
        origin.range_tag=old.TAG;once('resume',g,'VERIFIED 24607')
        assert (d/'candidate.bin').read_bytes()==old.BODY and (root/'studio-model-owner-v1').read_bytes()==marker;once('legacy',g)
        once('release',g,'RELEASED');once('legacy',g,'LEGACY');once('resume',g)
        assert origin.requests==[old.FIRST,old.RANGE,old.RANGE]
        print('HOST PASS: actual first GET 8193, closed while remainder withheld, SIGKILL, cold no GET, stale response preserved, exact range restored 24607, legacy blocked until actual terminal release.')
    finally:
        if live.proc.poll() is None:live.kill()
