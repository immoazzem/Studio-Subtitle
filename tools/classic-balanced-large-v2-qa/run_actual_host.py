import os,sys,time,subprocess,resource
from pathlib import Path
mode=sys.argv[1];assert mode in ("short","multi")
root="actual-native-"+mode
assert not Path(root).exists()
env=os.environ.copy();env["LD_LIBRARY_PATH"]=str(Path("../studio-cta2-qa/wheels/ctranslate2.libs").resolve());env["UCX_LOG_LEVEL"]="error"
lib=str(Path("../studio-persistent-qa/real").resolve())
cmd=["java",f"-Djava.library.path={lib}","-Xmx768m","-cp","actual-native-cli.jar:final.jar:../studio-long-qa/compiler/*","com.studiosubtitle.ActualNativeMultiCli","model","neutral-ja.f32",mode,root]
start=time.monotonic()
with open(root+".log","w") as f:
    p=subprocess.run(cmd,stdout=f,stderr=subprocess.STDOUT,env=env,timeout=230)
    print("PROCESS_EXIT",p.returncode,"WALL_SECONDS",round(time.monotonic()-start,3),"PEAK_RSS_KIB",resource.getrusage(resource.RUSAGE_CHILDREN).ru_maxrss,file=f)
print(Path(root+".log").read_text())
raise SystemExit(p.returncode)
