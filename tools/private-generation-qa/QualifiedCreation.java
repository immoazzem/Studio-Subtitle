package com.studiosubtitle;

import android.os.Process;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;
import android.system.ErrnoException;
import java.io.IOException;
import java.nio.file.Path;

/** A disposable read-only creation tuple, never authority on its own. The fixed
 * private store's durable receipts establish identity. No mutex file is ever
 * opened here; losing any required kernel field means HOLD. */
final class QualifiedCreation {
    private QualifiedCreation(){}
    private static final String UUID="[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";
    private static native long[] snapshot(String path);
    private static boolean ready;

    private static synchronized void load()throws IOException {
        if(ready)return;
        try{System.loadLibrary("qa_creationprobe");ready=true;}
        catch(LinkageError|RuntimeException e){throw new IOException("qualified creation probe unavailable",e);}
    }
    /** Path shape is fixed by this QA adapter, not supplied by preferences,
     * URI, marker contents, nor a scanner. Return only the expected no_backup root. */
    static Path rootFor(Path p)throws IOException{
        if(p==null||!p.isAbsolute()||!p.equals(p.normalize())||p.getParent()==null||
                p.getParent().getFileName()==null)
            throw new IOException("not an exact QA path");
        Path parent=p.getParent(), root;
        String n=p.getFileName().toString(), d=parent.getFileName().toString();
        if((d.equals("studio-private-generations-v1")||d.equals("studio-repeat-qa-v1-2")||d.equals("studio-repeat-qa-v1-3")) &&
                (n.matches("g-"+UUID+"\\.bin")||n.equals("retire.ready")||n.equals("retire.intent")||n.equals("retired"))){
            root=parent.getParent();
        }else if(d.equals("studio-private-generations-v1")&&n.equals("base.creation")){
            root=parent.getParent();
        }else if(d.equals("studio-slot-qa-v1") && (n.matches("g-"+UUID+"\\.bin") ||
                java.util.Arrays.asList("base.owner","base.creation","active","pointer.next","operation","settled",
                    "retire.issuance","retire.ready","retire.intent","retired").contains(n))){
            root=parent.getParent();
        }else if(d.equals("studio-epoch-banks") && java.util.Arrays.asList("bank0","bank1","page0","page1","intent","permit").contains(n)){
            root=parent.getParent();
        }else if(n.equals("studio-epoch-enrollment")){
            root=parent;
        }else if(d.equals("studio-private-legacy-v1")&&(n.equals("legacy.bin")||n.equals("legacy.receipt"))){
            root=parent.getParent();
        }else if(n.equals("studio-slot-qa-first")||n.equals("studio-slot-qa-switch")||n.equals("studio-slot-qa-origin")){
            root=parent;
        }else if(d.matches("studio-model-job-"+UUID)&&n.equals("chunks.sqlite")){
            root=parent.getParent();
        }else if(n.equals("studio-model-owner-v1")||n.matches("studio-private-settled-"+UUID)){
            root=parent;
        }else throw new IOException("not an eligible QA object");
        if(root==null||!root.toString().matches("/data/(data|user/[0-9]+)/com\\.studiosubtitle/no_backup"))
            throw new IOException("not the private fixture root");
        return root;
    }
    private static void privateDir(Path p)throws IOException{
        try{
            StructStat s=Os.lstat(p.toString());
            if(!OsConstants.S_ISDIR(s.st_mode)||s.st_uid!=Process.myUid())
                throw new IOException("private fixture directory unavailable");
        }catch(ErrnoException e){throw new IOException("private fixture directory unavailable",e);}
    }
    static String stable(Path p)throws IOException {
        Path root=rootFor(p);
        if(Process.myUid()<10000)throw new IOException("not an ordinary fixture UID");
        privateDir(root);if(!p.getParent().equals(root))privateDir(p.getParent());
        load();
        long[] v;
        try{v=snapshot(p.toString());}
        catch(LinkageError|RuntimeException e){throw new IOException("qualified creation probe failed",e);}
        if(v==null||v.length!=7||v[0]<=0||v[1]<=0||v[2]<=0||
                v[3]<=0||v[3]>=1000000000L||v[4]<=0||v[4]>0xffffffffL||
                v[5]!=Process.myUid()||v[6]<=0||v[6]>0xffffffffL)
            throw new IOException("unqualified creation identity");
        privateDir(root);if(!p.getParent().equals(root))privateDir(p.getParent());
        return v[0]+" "+v[1]+" "+v[2]+" "+v[3]+" "+v[4]+" "+v[5]+" "+v[6];
    }
}
