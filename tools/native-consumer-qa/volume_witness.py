"""Independently validate the app's selected context and a real, separate POSIX reader.
Operator scope is the disposable package only. Raw errno is data, not an empty listing.
"""
from dataclasses import dataclass
import errno
import json
import re
from pathlib import PurePosixPath

SUFFIX="/Android/data/com.studiosubtitle/files"
EXT=r"/storage/(?:emulated/[0-9]+|[A-Za-z0-9-]{1,64})"
PRIV=r"/data/(?:user/[0-9]+|data)/com\.studiosubtitle/files"
HISTORICAL="/storage/emulated/0"+SUFFIX+"/studio-models"

@dataclass(frozen=True)
class Context:
    selected:str
    mounted:bool
    pid:int
    uid:int
    ids:tuple
    facts:dict

def coordinate(raw,pid,uid):
    assert raw and len(raw)<=2048
    d=json.loads(raw)
    assert set(d)==set("pid uid selected external files media volume primary emulated uuid dirDev dirIno fileDev fileIno".split())
    assert type(d["pid"]) is int and int(pid)==d["pid"]>0
    assert type(d["uid"]) is int and d["uid"]==uid>=10000
    f=d["files"];p=d["selected"];x=d["external"];v=d["volume"]
    assert re.fullmatch(PRIV,f) and isinstance(p,str) and len(p)<=300
    if x is None:
        assert p==f+"/studio/studio-models" and all(d[k] is None for k in ("media","volume","uuid","primary","emulated"))
        mounted=False
    else:
        assert re.fullmatch(EXT+re.escape(SUFFIX),x) and p==x+"/studio-models"
        assert d["media"] in ("unknown","removed","unmounted","checking","nofs","mounted","mounted_ro","shared","bad_removal","unmountable","ejecting")
        if v is None:
            assert d["primary"] in (True,False,None) and d["emulated"] in (True,False,None)
        else:
            assert re.fullmatch(EXT,v) and x==v+SUFFIX,"reported external base not on the reported volume"
            assert type(d["primary"]) is bool and type(d["emulated"]) is bool
        assert d["uuid"] is None or re.fullmatch(r"[A-Za-z0-9-]{1,64}",d["uuid"])
        mounted=v is not None and d["media"]=="mounted"
    assert str(PurePosixPath(p))==p and ".." not in PurePosixPath(p).parts
    ids=tuple(d[k] for k in ("dirDev","dirIno","fileDev","fileIno"))
    assert all(type(n) is int and n>0 for n in ids) and ids[:2]!=ids[2:]
    return Context(p,mounted,int(pid),uid,ids,d)

def positive(raw,c,original):
    assert len(original)==48
    m=re.fullmatch(r"OK ([1-9][0-9]*) ([1-9][0-9]*) ([1-9][0-9]*) ([1-9][0-9]*) ([1-9][0-9]*) ([1-9][0-9]*) 48 ([1-9][0-9]*) ([0-9a-f]{96})",raw.strip())
    assert m,"not a canonical positive read"
    reader,uid,*ids=map(int,m.groups()[:6])
    assert reader!=c.pid and uid==c.uid,"reader must be a separate ordinary app-UID process"
    assert tuple(ids)==c.ids and int(m[7])==errno.ENOENT,"positive read did not bind both original nodes and an actual negative lookup"
    assert bytes.fromhex(m[8])==original,"canary differs from original host bytes"
    return reader

def observation(code,out,err,c,original):
    assert not err.strip(),"device reader did not return an attributable syscall: "+err[:500]
    if code==0:
        positive(out,c,original)
        return True,"OK",0
    m=re.fullmatch(r"ERR (open-dir|fstat-dir|open-witness|fstat-witness|read-witness|recheck-witness|close-witness|fdopendir|readdir|negative-lookup|recheck-dir|closedir) ([1-9][0-9]*) ([1-9][0-9]*) ([1-9][0-9]*)",out.strip())
    assert code==41 and m,"unknown reader failure, not permission to treat anything as absent: "+out[:150]
    assert int(m[3])!=c.pid and int(m[4])==c.uid
    return False,m[1],int(m[2])
