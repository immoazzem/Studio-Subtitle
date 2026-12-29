"""Build only two exact production classes and the standalone QA entry point in a fresh work area.
No inherited overlays, app sources, APKs, credentials, or runners are created by this preparer."""
import argparse, hashlib, os, shutil, subprocess
from pathlib import Path
HERE=Path(__file__).resolve().parent
REPO=HERE.parents[1]
REF="refs/heads/qa/model-capacity-volume"
APP="d1bf52695c35f190069018f14bf2548414bfe17a"
PKG="app/src/main/java/com/studiosubtitle"
PINNED={"ExclusiveTransferSlot.java":"6f49d759a95cfe9f7789641731594fe59dc3ddb9",
        "BoundModelJob.java":"b7297ffc7faf7fd3a9e46fd99fb22917b800c7ed"}
def allow(actions,repo,ref,private):
    return actions=="true" and repo=="immoazzem/Studio-Subtitle" and ref==REF and private=="false"
def git(*args):
    return subprocess.check_output(["git","-C",str(REPO),*args],text=True).strip()
def checks():
    base=["true","immoazzem/Studio-Subtitle",REF,"false"]
    if not allow(*base): raise RuntimeError("exact ref rejected")
    count=1
    for idx,wrong in ((0,""),(0,"false"),(1,"someone/Studio-Subtitle"),(2,""),(2,"refs/heads/main"),
                      (2,REF+"-other"),(2,"refs/pull/1/merge"),(3,"true"),(3,"")):
        args=base[:];args[idx]=wrong
        if allow(*args):raise RuntimeError("unsafe Actions ref admitted")
        count+=1
    print("PREPARATION_GUARD_CHECKS",count,flush=True)
def build(out,local):
    checks()
    if os.getenv("GITHUB_ACTIONS") is not None or not local:
        if local or not allow(os.getenv("GITHUB_ACTIONS"),os.getenv("GITHUB_REPOSITORY"),os.getenv("GITHUB_REF"),os.getenv("IS_PRIVATE")):
            raise RuntimeError("ref is not the single public QA workflow")
    if git("rev-parse","HEAD:app")!=APP or git("status","--porcelain","--","app"):raise RuntimeError("app tree changed")
    files=[]
    for name,blob in PINNED.items():
        p=REPO/PKG/name
        if git("hash-object",str(p))!=blob:raise RuntimeError("changed tracked input "+name)
        files.append(p)
    out=out.resolve()
    if out==REPO or REPO in out.parents or out.exists():raise RuntimeError("need a fresh work area outside checkout")
    out.mkdir(mode=0o700);classes=out/"classes";classes.mkdir()
    javac=[shutil.which("javac")] if shutil.which("javac") else ["java","-m","jdk.compiler/com.sun.tools.javac.Main"]
    flags=["--release","11"] if shutil.which("javac") else ["-source","11","-target","11"]
    subprocess.run([*javac,*flags,"-d",str(classes),*map(str,files),str(HERE/"CapacityJourney.java")],check=True)
    subprocess.run(["cc","-std=c11","-O2","-Wall","-Wextra","-Werror",str(HERE/"fsprobe.c"),"-o",str(out/"probe")],check=True)
    # The emulator x86_64 kernel accepts a standalone static Linux executable. No host
    # shared library, NDK or Android SDK API is required by this syscall/errno probe.
    subprocess.run(["cc","-std=c11","-O2","-Wall","-Wextra","-Werror","-static","-DCAPACITY_ANDROID_SHELL",
                    str(HERE/"fsprobe.c"),"-o",str(out/"probe-android")],check=True)
    shutil.copyfile(HERE/"journey.sh",out/"journey.sh");(out/"volume").mkdir()
    subprocess.run(["sh","-n",str(out/"journey.sh")],check=True)
    off=subprocess.run([str(out/"probe"),"inspect"],cwd=out,capture_output=True,text=True)
    if off.returncode!=2 or "not a dedicated tmpfs device" not in off.stderr:raise RuntimeError("ordinary volume not refused: "+repr(off))
    print("UNQUALIFIED_VOLUME_REJECTED",off.stderr.strip(),flush=True)
    for x in [*files,HERE/"CapacityJourney.java",HERE/"fsprobe.c",classes/"com/studiosubtitle/CapacityJourney.class"]:
        print("PREFLIGHT",x.name,x.stat().st_size,hashlib.sha256(x.read_bytes()).hexdigest(),flush=True)
if __name__=="__main__":
    ap=argparse.ArgumentParser();ap.add_argument("out",type=Path);ap.add_argument("--local",action="store_true");a=ap.parse_args()
    build(a.out,a.local)
