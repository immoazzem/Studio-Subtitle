package com.studiosubtitle;

import android.os.Process;
import android.util.Log;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Diagnostic metadata only. Events inside BoundModelJob.ACTIVE observe the real decisions;
 * this index is not queried for admission, does not open any file, and never releases a lock. */
final class QaJobTrace {
    private static final ThreadLocal<String> ROLE = new ThreadLocal<>();
    private static final Map<Path,Long> OWNERS = new HashMap<>();
    private static long attempts, sequence;
    static String role() { String r=ROLE.get();return r==null?"other":r; }
    static String setRole(String next) { String old=role(); if ("other".equals(next)) ROLE.remove(); else ROLE.set(next); return old; }
    static synchronized long count() { return sequence; }
    private static void event(UUID job,long attempt,String role,String action,long owner) {
        Log.i("QaJobTrace", (++sequence)+" "+Process.myPid()+" "+Process.myTid()+" "+Thread.currentThread().getId()
                +" "+attempt+" "+role+" "+action+" "+job+" "+owner);
    }
    static synchronized long trying(UUID job,String role) {
        long n=++attempts;event(job,n,role,"TRY",0);return n;
    }
    static synchronized void busy(UUID job,long attempt,String role,Path path) {
        Long actual=OWNERS.get(path); event(job,attempt,role,"BUSY",actual==null?0:actual);
    }
    static synchronized void acquired(UUID job,long attempt,String role,Path path) {
        OWNERS.put(path,attempt);event(job,attempt,role,"ACQUIRE",0);
    }
    static synchronized void released(UUID job,long attempt,String role,Path path) {
        OWNERS.remove(path);event(job,attempt,role,"RELEASE",0);
    }
    private QaJobTrace(){}
}
