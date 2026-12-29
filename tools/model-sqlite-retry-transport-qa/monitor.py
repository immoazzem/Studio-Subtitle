"""Read-only, sampled runner/emulator/ADB diagnostics. No restart, recovery, or setting changes."""
import datetime, json, os, subprocess, threading, time
from pathlib import Path

def fields(path):
    try:
        return dict(line.replace(":"," ").split(None,1) for line in Path(path).read_text().splitlines() if len(line.replace(":"," ").split(None,1))==2)
    except OSError:
        return {}

def cg():
    root=Path("/sys/fs/cgroup"); locations=[root]
    try:
        for line in Path("/proc/self/cgroup").read_text().splitlines():
            if line.startswith("0::"):
                path=(root/line[3:].lstrip("/")).resolve()
                if path.is_relative_to(root) and path not in locations:
                    locations.append(path)
    except OSError:
        pass
    out={}
    for path in locations:
        events=fields(path/"memory.events")
        m={k:events.get(k) for k in ("high","max","oom","oom_kill","oom_group_kill")}
        for k in ("memory.current","memory.max"):
            try: m[k]= (path/k).read_text().strip()
            except OSError: m[k]=None
        out[str(path)]=m
    return out

def emulators():
    found=[]
    for path in Path("/proc").glob("[0-9]*"):
        try:
            comm=(path/"comm").read_text().strip()
            if comm!="emulator" and not comm.startswith("qemu-system"): continue
            f=(path/"stat").read_text().rsplit(")",1)[1].split()
            m=fields(path/"status")
            found.append(dict(pid=int(path.name),comm=comm,state=f[0],start_ticks=f[19],rss=m.get("VmRSS"),hwm=m.get("VmHWM")))
        except (OSError,IndexError):
            pass # exited between enumeration and stat; a later snapshot may confirm this
    return sorted(found,key=lambda p:p["pid"])

def adbstate():
    serial=os.getenv("ANDROID_SERIAL")
    cmd=["adb"]+(["-s",serial] if serial else [])+["get-state"]
    try:
        p=subprocess.run(cmd,stdin=subprocess.DEVNULL,capture_output=True,timeout=2)
        return dict(rc=p.returncode,out=p.stdout[:128].decode(errors="replace").strip(),
                    err=p.stderr[:256].decode(errors="replace"),stderr_bytes=len(p.stderr))
    except (subprocess.TimeoutExpired,OSError) as e:
        return dict(rc=None,out="",err=str(e),stderr_bytes=None)

def sample(label):
    mem=fields("/proc/meminfo")
    try:
        end=(Path(os.environ["RUNNER_TEMP"])/"qa-emulator-exit").read_text().strip()
    except (OSError,KeyError):
        end=None
    rec=dict(label=label,utc=datetime.datetime.now(datetime.timezone.utc).isoformat(),
             clock_ms=round(time.monotonic()*1000),available=mem.get("MemAvailable"),
             total=mem.get("MemTotal"),host_oom_kill=fields("/proc/vmstat").get("oom_kill"),
             cgroup=cg(),emulator=emulators(),launcher_exit=end,adb=adbstate())
    print("RUNNER-SAMPLE",json.dumps(rec,sort_keys=True),flush=True)
    return rec

def stable(a,b):
    # Require real snapshots of the same non-zombie emulator and independent ADB readiness.
    def live(r):
        rows=[e for e in r["emulator"] if e["comm"].startswith("qemu-system")] or r["emulator"]
        return {(e["pid"],e["start_ticks"]) for e in rows if e["state"] not in ("X","Z") and e["rss"]}
    def ready(r):
        x=r["adb"]
        return bool(r["total"] and r["available"]) and x["rc"]==0 and x["out"]=="device" and x["stderr_bytes"]==0 and r["launcher_exit"] is None
    return bool(live(a)&live(b)) and ready(a) and ready(b)

class Watch:
    def __enter__(self):
        self.done=threading.Event()
        def loop():
            while not self.done.wait(1): sample("heartbeat")
        self.t=threading.Thread(target=loop,daemon=True)
        self.t.start()
        return self
    def __exit__(self,*_):
        self.done.set(); self.t.join(5)

if __name__=="__main__":
    sample("workflow exit before cleanup")
