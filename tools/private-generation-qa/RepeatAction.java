package com.studiosubtitle;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Process;
import android.util.AtomicFile;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Sequence is fixed by this diagnostic, not a caller-selected path or job.
 * Each individual action requires an explicit button tap. No cold auto-resume/cleanup. */
final class RepeatAction {
    static final String[] LABELS={"Check low budget 2","Publish fixture 2","Retire fixture 2","Close old reader 2","Retire fixture 2",
        "Check low budget 3","Publish fixture 3","Retire fixture 3","Close old reader 3","Retire fixture 3","Check round limit"};
    final Context ctx;final SharedPreferences prefs;int expected=0;
    PrivateGenerations.ReadLease<RepeatFixture.Handle> held;
    RepeatAction(Context ctx,SharedPreferences prefs){this.ctx=ctx;this.prefs=prefs;}
    boolean enabled(){return prefs.getBoolean("qa_repeat_controls",false);}
    private static void need(boolean b,String msg)throws IOException{if(!b)throw new IOException(msg);}
    static String label(int i){return i>=0&&i<LABELS.length?LABELS[i]:"Repeat proof complete";}
    RepeatTrace beginTrace(int step){return RepeatTrace.open(ctx.getFilesDir().toPath(),Process.myPid(),step);}
    private void outsideStage(int step)throws IOException{
        need(step==1||step==6,"wrong stage barrier");
        File dir=ctx.getFilesDir();
        File show=new File(dir,"qa-reader-barrier-repeat-staged-"+step);
        File release=new File(dir,"qa-reader-release-repeat-staged-"+step);
        need(!release.exists()&&show.createNewFile(),"previous stage barrier");
        try(FileOutputStream out=new FileOutputStream(show)){
            out.write((Process.myPid()+"\n").getBytes(StandardCharsets.US_ASCII));out.getFD().sync();
        }
        long end=android.os.SystemClock.elapsedRealtime()+120_000L;
        while(!release.isFile()){
            need(android.os.SystemClock.elapsedRealtime()<end,"stage observation timed out");
            try{Thread.sleep(50);}catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException("stage observation interrupted",e);}
        }
    }
    synchronized void tap(int step,RepeatTrace trace)throws IOException{
        trace.phase("WORKER_ENTER");
        need(enabled()&&step==expected&&step<LABELS.length,"no current explicit repeat action");
        need(Application.getProcessName().equals(ctx.getApplicationInfo().processName)&&prefs.getBoolean("selected",false),"wrong fixture process");
        OwnedFixtureWorker.requireSupported(Build.VERSION.SDK_INT);
        String raw=prefs.getString("generation",null);need(raw!=null,"missing original job");UUID g=UUID.fromString(raw);
        need(g.toString().equals(raw),"noncanonical original job");
        int n=step<5?2:3;
        final String[] result={null};
        try{
            OwnedFixturePublication.repeat(ctx.getNoBackupFilesDir().toPath(),g,trace,q->{
                RepeatFixture.Budget b=q.budget(n);
                String state,digest="-";int k=step%5;
                if(step==10){
                    try(PrivateGenerations.ReadLease<RepeatFixture.Handle> unexpected=q.publish(4,Long.MAX_VALUE)){unexpected.value().recheck();throw new IOException("unexpected fourth registration");}
                    catch(IOException refused){need("two-round experiment limit".equals(refused.getMessage()),"not exact round cap");}
                    state="LIMIT";digest=q.verify(n);
                }else if(k==0){
                    need(held==null,"unreleased reader");
                    try(PrivateGenerations.ReadLease<RepeatFixture.Handle> unexpected=q.publish(n,b.minimum-1)){unexpected.value().recheck();throw new IOException("unexpected low-space registration");}
                    catch(IOException refused){need("capacity hold before registration".equals(refused.getMessage()),"not exact capacity refusal");}
                    state="LOW";
                }else if(k==1){
                    need(held==null,"unreleased reader");q.outsideStage=()->outsideStage(step);trace.cap("CALL",b.minimum,b.usable,b.retained,b.needed,b.unit);held=q.publish(n,b.minimum);
                    need("SETTLED".equals(q.inspect(n)),"not settled");state="SETTLED";digest=q.verify(n);
                }else if(k==2){
                    need(held!=null,"no real reader for contention");
                    try{q.retire(n);throw new IOException("wrong retirement with live reader");}
                    catch(PrivateGenerations.ReadersBusy busy){state="BUSY";}
                    held.value().recheck();digest=held.value().digest;
                }else if(k==3){
                    need(held!=null,"no real reader to close");held.value().recheck();digest=held.value().digest;held.close();held=null;
                    need("SETTLED".equals(q.inspect(n)),"closing reader changed retirement");state="CLOSED";
                }else{
                    need(held==null,"old reader still open");q.retire(n);state=q.inspect(n);digest=q.verify(n);
                    need("RETIRED".equals(state),"not retired");
                }
                long after=q.budget(n).retained;
                result[0]=Process.myPid()+" "+step+" "+state+" "+n+" "+b.retained+" "+b.needed+" "+b.minimum+" "+b.usable+" "+b.unit+" "+after+" "+digest+"\n";
            });
        }catch(IOException|RuntimeException e){
            if(held!=null)try{held.close();held=null;}catch(IOException f){e.addSuppressed(f);}throw e;
        }
        need(result[0]!=null,"no checked result");
        AtomicFile report=new AtomicFile(new File(ctx.getFilesDir(),"qa-repeat-result"));
        FileOutputStream stream=report.startWrite();
        try{stream.write(result[0].getBytes(StandardCharsets.US_ASCII));report.finishWrite(stream);}
        catch(IOException e){report.failWrite(stream);throw e;}
        trace.phase("RESULT_SYNCED");expected++;
    }
}
