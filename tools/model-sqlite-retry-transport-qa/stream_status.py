"""One real child, one binary stream, one independent read-only source. Never reconnects."""
import hashlib, os, selectors, subprocess, time

def observe(argv, source, expected, pin, timeout=120):
    h=hashlib.sha256(); n=nd=0; first=None; sample=bytearray(); expired=False
    t=time.monotonic(); deadline=t+timeout
    with subprocess.Popen(argv,stdin=subprocess.DEVNULL,stdout=subprocess.PIPE,stderr=subprocess.PIPE) as p:
        with selectors.DefaultSelector() as sel:
            for f in (p.stdout,p.stderr): sel.register(f,selectors.EVENT_READ)
            try:
                while sel.get_map():
                    left=deadline-time.monotonic()
                    if left<=0: raise subprocess.TimeoutExpired(argv,timeout)
                    for key,_ in sel.select(left):
                        f=key.fileobj
                        data=os.read(f.fileno(),65536)
                        if not data:
                            sel.unregister(f)
                        elif f is p.stderr:
                            nd+=len(data); sample.extend(data[:512-len(sample)])
                        else:
                            oracle=source.read(len(data))
                            if data!=oracle and first is None:
                                first=n+next((i for i,(a,b) in enumerate(zip(data,oracle)) if a!=b),min(len(data),len(oracle)))
                            h.update(data); n+=len(data)
                p.wait(timeout=max(0,deadline-time.monotonic()))
            except subprocess.TimeoutExpired:
                expired=True
            finally:
                if p.poll() is None: p.kill()
                p.wait()
    errors=[]
    if expired: errors.append("reader timeout")
    if p.returncode!=0: errors.append("reader status")
    if nd: errors.append("reader stderr")
    if n!=expected: errors.append("short or excess output")
    if first is not None: errors.append("source mismatch")
    if source.read(1): errors.append("source not exhausted")
    if h.hexdigest()!=pin: errors.append("digest")
    return dict(received=n,equal_prefix=n if first is None else first,first_diff=first,
                sha256=h.hexdigest(),rc=p.returncode,stderr_bytes=nd,
                stderr_sample=sample.decode("utf-8","replace"),elapsed_ms=round(1000*(time.monotonic()-t)),
                errors=errors)
