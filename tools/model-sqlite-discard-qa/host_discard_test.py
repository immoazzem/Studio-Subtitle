"""Local actual lock + filesystem controls. Baseline is the real unmodified predecessor.
The substitute adapter is strictly host-only. No emulator/SQLite behavior is claimed here."""
from pathlib import Path
import hashlib, subprocess, sys, tempfile
HERE=Path(__file__).resolve().parent
REPO=HERE.parents[1]
APP=REPO/"app/src/main/java/com/studiosubtitle"
def run(root,mode):
    src=root/("src-"+mode);out=root/("cls-"+mode);data=root/("data-"+mode)
    src.mkdir();out.mkdir();data.mkdir()
    orig=(APP/"ExclusiveTransferSlot.java").read_text()
    (src/"BoundModelJob.java").write_bytes((APP/"BoundModelJob.java").read_bytes())
    (src/"HostDiscard.java").write_bytes((HERE/"HostDiscard.java").read_bytes())
    if mode=="after":
        marker="    /** No caller-supplied verifier"
        assert orig.count(marker)==1
        orig=orig.replace(marker,(HERE/"slot-method.java.txt").read_text()+"\n"+marker,1)
        (src/"QaDiscard.java").write_bytes((HERE/"QaDiscard.java").read_bytes())
        (src/"DiscardPlatform.java").write_bytes((HERE/"HostPlatform.java.txt").read_bytes())
    (src/"ExclusiveTransferSlot.java").write_text(orig)
    subprocess.run(["java","-m","jdk.compiler/com.sun.tools.javac.Main","-d",str(out),*[str(p) for p in src.glob("*.java")]],check=True)
    p=subprocess.run(["java","-cp",str(out),"com.studiosubtitle.HostDiscard",str(data),str(root/"input"),mode],capture_output=True,text=True)
    if mode=="before":
        assert p.returncode!=0 and "java.lang.AssertionError: predecessor did not settle the interrupted retry" in p.stderr,(p.stdout,p.stderr)
        print("RED CONTROL: real predecessor refused release; intended settlement assertion failed.",flush=True)
    else:
        print(p.stdout,end="")
        if p.returncode:sys.stderr.write(p.stderr);raise SystemExit(p.returncode)
        assert "HOST DISCARD:" in p.stdout
def main():
    with tempfile.TemporaryDirectory() as t:
        r=Path(t);i=r/"input";i.mkdir()
        with (i/"qa-candidate.bin").open("wb") as a,(i/"qa-explicit-retry.bin").open("wb") as b:
            for pos in range(0,8<<20,65536):
                buf=hashlib.shake_256(b"studio-sqlite-scale-v1/"+str(pos).encode()).digest(65536)
                a.write(buf)
                if pos<4<<20:b.write(buf)
        (i/"chunks.sqlite").write_bytes(b"host-adapter-only\n")
        run(r,"before")
        if "--baseline-only" not in sys.argv:run(r,"after")
if __name__=="__main__": main()
