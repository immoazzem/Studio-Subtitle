#!/usr/bin/env python3
"""Supply only annotations, logger and the verified unmodified Android 15 AtomicFile for the host reader."""
from pathlib import Path
import hashlib,sys
source,out=map(Path,sys.argv[1:]);data=source.read_bytes()
assert hashlib.sha1(b"blob "+str(len(data)).encode()+b"\0"+data).hexdigest()=="36800eac254d79cfce7f52604029024f1c6e8649"
assert not out.exists();out.mkdir(parents=True)
def put(path,body):
    dst=out/path;dst.parent.mkdir(parents=True,exist_ok=True);dst.write_text(body)
put("android/util/AtomicFile.java",data.decode())
for n,b in {"CurrentTimeMillisLong":"","NonNull":"","Nullable":"","SuppressLint":"String[] value();","SystemApi":"enum Client{MODULE_LIBRARIES}; Client client();"}.items():
    put("android/annotation/"+n+".java","package android.annotation; public @interface "+n+"{"+b+"}")
put("android/ravenwood/annotation/RavenwoodKeepWholeClass.java","package android.ravenwood.annotation; public @interface RavenwoodKeepWholeClass{}")
put("android/ravenwood/annotation/RavenwoodThrow.java","package android.ravenwood.annotation; public @interface RavenwoodThrow{Class<?> blockedBy();}")
put("android/util/SystemConfigFileCommitEventLogger.java",'package android.util;public class SystemConfigFileCommitEventLogger{public SystemConfigFileCommitEventLogger(String x){throw new AssertionError("unused");}public void setStartTime(long l){} public void onStartWrite(){} public void onFinishWrite(){}}')
put("android/util/Log.java","package android.util;public class Log{public static int e(String t,String m){throw new AssertionError(m);} public static int e(String t,String m,Throwable e){throw new AssertionError(m,e);}}")
