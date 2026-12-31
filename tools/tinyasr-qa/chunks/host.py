"""Only a fixed disposable test fixture. adb transports individual bounded frames; no network listener."""
import base64
import hashlib
import json
import re
import secrets
import subprocess
import sys

SIZE = 2 * 1024**2 + 37
CHUNK = 8192
COUNT = (SIZE + CHUNK - 1) // CHUNK
PKG = "com.studiosubtitle"
KEY = b"INSTRUMENTATION_STATUS: qa_frame="

def need(ok, msg):
    if not ok:
        raise ValueError(msg)

def oracle(seed, offset, n):
    return bytes((seed + 31*j + j//7 + 13*(j//8192) + j//65537) % 256 for j in range(offset,offset+n))

class Verify:
    def __init__(self, seed, session, source, directory, uid):
        self.seed, self.session, self.source, self.directory, self.uid = seed, session, source, directory, uid
        self.n = self.seq = 0
        self.sha = hashlib.sha256()
        self.state = "initial"

    def feed(self, f):
        need(f["session"] == self.session, "stale session")
        need(f["id"] == self.source, "changed inode")
        kind = f["kind"]
        if kind == "open":
            need(self.state == "initial" and f["dir"] == self.directory and f["uid"] == self.uid, "open identity/order")
            self.state = "open"
        elif kind == "chunk":
            need(self.state == "open" and self.n < SIZE, "unexpected data")
            need((f["seq"],f["offset"]) == (self.seq,self.n), "frame sequence or offset")
            length = min(CHUNK, SIZE-self.n)
            need(len(f["data"]) == 4*((length+2)//3), "frame size")
            data = base64.b64decode(f["data"],validate=True)
            need(len(data) == length and data == oracle(self.seed,self.n,length), "frame bytes")
            self.sha.update(data); self.n += length; self.seq += 1
        elif kind == "closed":
            need(self.state == "open" and (self.n,self.seq) == (SIZE,COUNT), "incomplete stream")
            need(f["dir"] == self.directory and f["childExit"] == 0, "close")
            self.state = "closed"
        else:
            raise ValueError("unknown frame")

    def finish(self):
        need(self.state == "closed","missing close")
        return self.sha.hexdigest()

def step(method, args, consume):
    cmd = ["timeout","-k","5s","180s","adb","shell","-T","am","instrument","-w","-r","-e","class",
           PKG+".TinyChunkTest#"+method]
    for k,v in args.items(): cmd += ["-e",k,str(v)]
    cmd.append(PKG+".test/androidx.test.runner.AndroidJUnitRunner")
    with subprocess.Popen(cmd,stdout=subprocess.PIPE,stderr=subprocess.STDOUT) as p:
        try:
            seen = used = 0; junit = final = False; diagnostic = []
            while True:
                raw = p.stdout.readline(16385)
                if not raw: break
                used += len(raw)
                need(len(raw) <= 16384 and used < 5*1024**2,"bounded adb output")
                line = raw.rstrip(b"\r\n")
                if line.startswith(KEY):
                    seen += 1; need(seen<=COUNT+2,"surplus frames")
                    consume(json.loads(line[len(KEY):]))
                else:
                    junit |= b"OK (1 test)" in line
                    final |= line == b"INSTRUMENTATION_CODE: -1"
                    diagnostic=(diagnostic+[line[:320].decode(errors="replace")])[-20:]
            need(p.wait()==0 and junit and final,method+" "+str(diagnostic))
            return seen
        finally:
            if p.poll() is None: p.kill()
            p.wait()

def device():
    seed=1+secrets.randbelow(250); session=secrets.token_hex(12)
    w=[]
    need(step("writeFixture",dict(seed=seed,session=session),w.append)==1,"writer frames")
    w=w[0]; src=w["id"]; directory=w["dir"]; uid=w["uid"]
    need(w["kind"]=="written" and w["session"]==session,"writer")
    dev,ino,n=map(int,src.split(":"))
    need(ino>0 and n==SIZE and re.fullmatch(r"[0-9]+:[0-9]+:[0-9]+",directory),"writer id")
    bad=[]; wrong=f"{dev}:{ino+1}:{n}"
    need(step("rejectWrongIdentity",dict(session=session,id=wrong),bad.append)==1,"wrong identity returned bytes")
    need(bad[0]==dict(kind="refused",session=session,id=src,dir=directory,childExit=43),"identity refusal")
    v=Verify(seed,session,src,directory,uid)
    need(step("readFixture",dict(session=session,id=src),v.feed)==COUNT+2,"frame count")
    sha=v.finish()
    print(f"HOST_BYTE_MATCH size={v.n} frames={v.seq} chunk={CHUNK} tail={SIZE%CHUNK} sha256={sha} dir={directory} opened={src} uid={uid} writerPid={w['pid']} closed=1 wrongIdentityExit=43 wrongIdentityBytes=0",flush=True)

def controls():
    seed=11; session="test"; src="43:7:"+str(SIZE); d="43:6:0"; uid=11
    def f(kind,**kw): return dict(kind=kind,session=session,id=src,**kw)
    def start():
        v=Verify(seed,session,src,d,uid)
        v.feed(f("open",dir=d,uid=uid))
        return v
    def chunk(seq):
        off=seq*CHUNK
        b=oracle(seed,off,min(CHUNK,SIZE-off))
        return f("chunk",seq=seq,offset=off,data=base64.b64encode(b).decode())
    close=f("closed",dir=d,childExit=0)
    positive=start()
    for seq in range(COUNT): positive.feed(chunk(seq))
    positive.feed(close)
    need(positive.finish()==hashlib.sha256(oracle(seed,0,SIZE)).hexdigest(),"positive")
    a=chunk(0); b=chunk(1)
    wrong=[("reorder",[b]),("repeat",[a,a]),("offset",[dict(a,offset=1)]),
           ("short",[dict(a,data=a["data"][:-4])]),("changed bytes",[dict(a,data=b["data"])]),
           ("changed inode",[dict(a,id="43:8:"+str(SIZE))]),("stale",[dict(a,session="old")]),
           ("early close",[a,close]),("no close",[])]
    for label,frames in wrong:
        v=start()
        try:
            for x in frames: v.feed(x)
            if label=="no close": v.finish()
        except ValueError: continue
        raise AssertionError("accepted: "+label)
    print("10 stream controls: full and 9 negatives (order, repeat, offset, short, changed bytes, inode, stale session, early close, missing close)")
if __name__=="__main__":
    (controls if sys.argv[1:]==["controls"] else device)()
