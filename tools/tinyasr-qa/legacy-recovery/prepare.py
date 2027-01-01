#!/usr/bin/env python3
"""Compile the complete production StudioStore/related value objects, unchanged, on a host JVM.
Only framework plumbing is stubbed. AtomicFile is the verified upstream Android 9 source.
Usage: python3 prepare.py <project> <AtomicFile.java> <empty-output-directory>.
"""
import hashlib
from pathlib import Path
import sys

root,aosp,out=map(Path,sys.argv[1:])
assert not out.exists()
out.mkdir(parents=True)
p=root/"app/src/main/java/com/studiosubtitle"
text=(p/"StudioJobs.kt").read_text()
def part(a,b):
    assert text.count(a)==text.count(b)==1,(a,b)
    return text[text.index(a):text.index(b)]
imports="\n".join(line for line in text.splitlines() if line.startswith(("import android.content.Context","import android.net.Uri","import android.provider.","import android.util.AtomicFile","import java.","import org.json.")))
def write(path,body):
    dest=out/path
    dest.parent.mkdir(parents=True,exist_ok=True)
    dest.write_text(body)
write("kt/Store.kt","package com.studiosubtitle\n"+imports+"\n"+part("enum class StudioMode","data class StudioPick")+part("private fun sha256(","class StudioViewModel("))
for name in ("Subtitle.kt","StudioEnglishTrack.kt"):
    write("kt/"+name,(p/name).read_text())
src=aosp.read_bytes()
assert hashlib.sha1(b"blob "+str(len(src)).encode()+b"\0"+src).hexdigest()=="cf7ed9b0566dd22dc14314e206861f4e1f5ed059","unexpected platform source"
write("java/android/util/AtomicFile.java",src.decode())
write("java/android/content/Context.java",'''package android.content;
import java.io.File;
public class Context {
 private final File root; public Context(File root){this.root=root;}
 public File getFilesDir(){return new File(root,"files");}
 public File getExternalFilesDir(String ignored){return new File(root,"external");}
 public ContentResolver getContentResolver(){throw new UnsupportedOperationException("No provider in this host test");}
}''')
write("java/android/content/ContentResolver.java",'''package android.content;
import android.net.Uri;import java.io.*;import java.nio.channels.*;
public abstract class ContentResolver {
 public interface Cursor extends Closeable { boolean moveToFirst(); boolean isNull(int i); String getString(int i); }
 public interface Asset extends Closeable { long getLength(); long getStartOffset(); FileInputStream createInputStream(); }
 public abstract Cursor query(Uri u,String[] projection,String selection,String[] args,String sort);
 public abstract Asset openAssetFileDescriptor(Uri u,String mode);
}''')
write("java/android/net/Uri.java","package android.net; public final class Uri {}")
write("java/android/provider/OpenableColumns.java",'package android.provider; public final class OpenableColumns {public static final String DISPLAY_NAME="display_name",SIZE="size";}')
write("java/android/provider/DocumentsContract.java",'package android.provider; public final class DocumentsContract {public static final class Document {public static final String COLUMN_LAST_MODIFIED="last_modified";}}')
write("java/android/os/SystemClock.java","package android.os; public class SystemClock {public static long uptimeMillis(){return System.nanoTime()/1000000L;}}")
write("java/android/os/FileUtils.java",'''package android.os;
import java.io.*; import java.util.concurrent.*;
public class FileUtils {
 public static final int S_IRWXU=0700,S_IRWXG=0070,S_IXOTH=1;
 public static int setPermissions(String path,int mode,int uid,int gid){throw new AssertionError("unexpected permission operation");}
 public static volatile String writer=null;
 public static final CountDownLatch atSync=new CountDownLatch(1), resume=new CountDownLatch(1);
 public static boolean sync(FileOutputStream s) {
   if(Thread.currentThread().getName().equals(writer)){
     atSync.countDown();
     try {if(!resume.await(20,TimeUnit.SECONDS))throw new AssertionError("test did not resume writer");}
     catch(InterruptedException e){throw new AssertionError(e);}
   }
   try{s.getFD().sync();return true;} catch(IOException e){return false;}
 }
}''')
write("java/android/util/Log.java",'package android.util; public class Log {public static int w(String tag,String msg){throw new AssertionError(msg);} public static int w(String tag,String msg,Throwable e){throw new AssertionError(msg,e);}}')
write("java/android/util/ExceptionUtils.java",'package android.util; public class ExceptionUtils {public static RuntimeException propagate(Throwable t){return new RuntimeException(t);}}')
write("java/libcore/io/IoUtils.java","package libcore.io; import java.io.*; public class IoUtils {public static void closeQuietly(AutoCloseable a){try{if(a!=null)a.close();}catch(Exception ignored){}}}")
write("java/com/android/internal/logging/EventLogTags.java",'package com.android.internal.logging; public class EventLogTags {public static void writeCommitSysConfigFile(String tag,long ms){throw new AssertionError("unexpected event logger");}}')
print("Prepared verbatim StudioStore, value objects and upstream AtomicFile:",hashlib.sha256((out/"kt/Store.kt").read_bytes()).hexdigest(),flush=True)
