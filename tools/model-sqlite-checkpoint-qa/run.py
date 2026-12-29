"""Outside-the-app peer, private DB readback, literal process kill, normal Pipeline. Only disposable API 35."""
import hashlib, importlib.util, os, re, sqlite3, subprocess, tempfile
from pathlib import Path
def module(name,path):
    s=importlib.util.spec_from_file_location(name,path);m=importlib.util.module_from_spec(s);s.loader.exec_module(m);return m
b=module("bound","tools/model-bound-generation-qa/run.py");old=b.old;prior=b.prior;cold=b.cold
BODY=old.BODY
def command(case,ui=False):
    a=b.command(case,ui)
    if not ui:a[-2]=a[-2].replace("BoundPauseJourney","SqlJourney")
    return a
def run(case,ui=False):
    r=subprocess.run(command(case,ui),text=True,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,timeout=240)
    print(case,r.stdout,flush=True);assert r.returncode==0 and re.search(r"^OK \(1 test\)\s*$",r.stdout,re.M),case
def snapshot(d,g,terminal):
    names=set(cold.adb("shell","run-as",cold.PACKAGE,"ls","-1",d).stdout.splitlines())
    assert names=={"writer.lock","chunks.sqlite"},names
    blob=prior.read(d+"/chunks.sqlite")
    with tempfile.TemporaryDirectory() as x:
        f=Path(x)/"seen.db";f.write_bytes(blob)
        with sqlite3.connect(f.as_uri()+"?mode=ro&immutable=1",uri=True) as c:
            assert c.execute("PRAGMA integrity_check").fetchall()==[("ok",)]
            [(identity,stream,tag,n,psum,phase)]=c.execute("SELECT identity,stream,tag,prefix,psum,phase FROM receipt").fetchall()
            spec="\n".join([g,"qa-owned-original.bin",hashlib.sha256(b"http://127.0.0.1:37372/model").hexdigest(),"24607",old.PIN])
            assert identity==spec and len(stream)==36 and tag==old.TAG and n==old.N and psum==hashlib.sha256(BODY[:n]).hexdigest() and phase==int(terminal)+1
            parts=[];off=0
            for pos,kind,token,body,proof in c.execute("SELECT pos,kind,stream,body,proof FROM chunk ORDER BY pos"):
                assert pos==off and token==stream and 0<len(body)<=4096
                assert kind==("P" if pos<n else "R") and not (pos<n<pos+len(body))
                assert proof==hashlib.sha256((spec+"\n"+stream+"\n"+kind+"\n"+str(pos)+"\n").encode("ascii")+body).hexdigest()
                parts.append(body);off+=len(body)
            value=b"".join(parts);assert value==(BODY if terminal else BODY[:n])
            print("independent readback",("verified" if terminal else "paused"),"rows",len(parts),"original bytes",off,"db bytes",len(blob),"sha",hashlib.sha256(value).hexdigest(),flush=True)
    return blob
def main():
    assert os.getenv("GITHUB_ACTIONS")=="true" and os.getenv("GITHUB_REF")=="refs/heads/qa/model-sqlite-chunk-checkpoint"
    assert any(cold.adb("shell","getprop",k).stdout.strip()=="1" for k in ("ro.kernel.qemu","ro.boot.qemu"))
    assert cold.adb("shell","getprop","ro.build.version.sdk").stdout.strip()=="35" and cold.adb("shell","getprop","ro.product.cpu.abi").stdout.strip()=="x86_64"
    def reset():assert cold.adb("shell","pm","clear",cold.PACKAGE).stdout.strip()=="Success"
    reset();run("neutralAndroidProviderReadyBeforeProductJourneys",True)
    reset();run("normalLegacyWinsAndStopKeepsVerifiedSibling",True)
    reset();run("measureOriginalLinkFailure")
    reset()
    with old.OriginContext() as peer,prior.reverse(37372,peer.server.server_port):
        marker="no_backup/studio-model-owner-v1";live=subprocess.Popen(command("acknowledgeAndWaitForExternalKill"),stdout=subprocess.PIPE,stderr=subprocess.STDOUT,text=True)
        try:
            def ack():
                if live.poll() is not None:raise AssertionError("ended before Pause: "+live.communicate()[0])
                r=cold.adb("shell","run-as",cold.PACKAGE,"cat","files/sql-ack",check=False)
                m=re.fullmatch(r"([1-9][0-9]*) ([a-f0-9-]{36})",r.stdout.strip())
                return m.groups() if r.returncode==0 and m and cold.package_pids()==[m[1]] else None
            pid,g=cold.wait_for("committed + closed acknowledged generation/pid",ack,75);d="no_backup/studio-model-job-"+g
            m=prior.read(marker);assert m.startswith(("STUDIO_MODEL_OWNER 2\n"+g+"\nqa-owned-original.bin\n").encode()) and m.endswith((old.PIN+"\n").encode())
            record=snapshot(d,g,False);assert peer.closed.wait(8) and peer.requests==[old.FIRST] and peer.offered==[old.N]
            assert live.poll() is None and cold.package_pids()==[pid];cold.adb("shell","run-as",cold.PACKAGE,"kill","-9",pid)
            cold.wait_for("observed acknowledged PID gone",lambda:pid not in cold.package_pids())
            out=live.communicate(timeout=30)[0];print("external SIGKILL",pid,g,out,flush=True)
            assert re.search(r"shortMsg\s*=\s*Process crashed",out,re.I) and not re.search(r"^OK \(",out,re.M)
        finally:
            if live.poll() is None:live.terminate();live.communicate(timeout=15)
        for case,ui in [("coldReadAndRefuseDecoyForeignOwnerAndShortBudget",False),("boundOwnerBlocksActualPipeline",True)]:
            run(case,ui);assert snapshot(d,g,False)==record and prior.read(marker)==m and peer.requests==[old.FIRST]
        peer.range_tag='"stale"';run("staleResponseRefused");assert snapshot(d,g,False)==record and prior.read(marker)==m and peer.requests==[old.FIRST,old.RANGE]
        peer.range_tag=old.TAG;old.BODY=BODY[:-1]+bytes([BODY[-1]^1])
        try:run("badSuffixRollsBack")
        finally:old.BODY=BODY
        snapshot(d,g,False);assert prior.read(marker)==m and peer.requests==[old.FIRST,old.RANGE,old.RANGE]
        run("explicitCorrectRangeVerifiesButDoesNotRelease")
        done=snapshot(d,g,True);assert prior.read(marker)==m and peer.requests==[old.FIRST]+[old.RANGE]*3
        run("boundOwnerBlocksActualPipeline",True);assert snapshot(d,g,True)==done and prior.read(marker)==m
        run("corruptCommittedChunkHoldsThenOnlyRestoredRealJobReleases");assert snapshot(d,g,True)==done
        assert cold.adb("shell","run-as",cold.PACKAGE,"test","-e",marker,check=False).returncode==1
        run("boundOwnerReleasedThenActualPipeline",True);assert snapshot(d,g,True)==done
        # Separate isolated scenario after the complete no-reset recovery journey, not a repair or a new model transfer.
        reset()
        cmd=["adb","shell","-T","run-as",cold.PACKAGE,"sh","-c","'cat > files/prior-completed.sqlite'"]
        # pm clear may start with no files/ directory. Make only our own disposable fixture directory.
        cold.adb("shell","run-as",cold.PACKAGE,"mkdir","-p","files")
        subprocess.run(cmd,input=done,check=True,timeout=20)
        assert prior.read("files/prior-completed.sqlite")==done
        run("genuinePreviouslyCompletedDatabaseCannotCompleteNextOwner");run("boundOwnerBlocksActualPipeline",True)
        assert peer.requests==[old.FIRST]+[old.RANGE]*3
        print("REQUESTS",peer.requests,"independent original=24607 prefix=8193 suffix=16414 pin="+old.PIN,flush=True)
if __name__=="__main__":main()
