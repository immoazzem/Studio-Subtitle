"""Run once after verified persistent cache completes. No model download in this script."""
import os,subprocess,sys,resource,time
from pathlib import Path
if sys.flags.optimize: raise SystemExit("Assertions required")
root=Path(__file__).resolve().parent
os.chdir(root)
cache=root.parent/"large-v2-f0fe81560cb8b68660e564f55dd99207059c092e"
assert (cache/"model.bin").is_file() and (cache/"model.bin").stat().st_size==3086912962, "Model cache incomplete"
assert not (root/"corrected-multi").exists(), "Existing outcome: inspect instead of repeat benchmark"
subprocess.run(["sha256sum","-c","SHA256SUMS"],check=True)
link=root/"model"
if not link.exists():link.symlink_to(cache,target_is_directory=True)
assert link.resolve()==cache.resolve()
env=os.environ.copy();env["LD_LIBRARY_PATH"]=str(root/"lib");env["PYTHONPATH"]=str(root/"pydeps");env["UCX_LOG_LEVEL"]="error"
cmd=["java","-Djava.library.path="+str(root),"-Xmx768m","-cp","actual-native-cli.jar:app.jar:kotlin-stdlib-2.0.21.jar","com.studiosubtitle.ActualNativeMultiCli",str(cache),"neutral-ja.f32","multi","corrected-multi"]
t=time.monotonic()
with open("corrected-multi.log","x") as f:
 try:p=subprocess.run(cmd,stdout=f,stderr=subprocess.STDOUT,env=env,timeout=300);rc=p.returncode
 except subprocess.TimeoutExpired:rc=124
 print("PROCESS_EXIT",rc,"WALL_SECONDS",round(time.monotonic()-t,3),"PEAK_RSS_KIB",resource.getrusage(resource.RUSAGE_CHILDREN).ru_maxrss,file=f)
print(Path("corrected-multi.log").read_text())
if Path("corrected-multi/actual.srt").exists():
 assert rc==0
 subprocess.run([sys.executable,"verify_actual_native_timeline.py","multi","corrected-multi"],env=env,check=True)
elif Path("corrected-multi/window-1.cta2").exists():
 subprocess.run([sys.executable,"verify_actual_native_timeline.py","multi","corrected-multi","--prefix-only"],env=env,check=True)
raise SystemExit(rc)
