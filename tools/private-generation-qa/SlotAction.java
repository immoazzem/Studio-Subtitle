package com.studiosubtitle;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Process;
import android.os.SystemClock;
import android.util.AtomicFile;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.UUID;

/** Disposable Pipeline actions; no production entry, network, migration or automatic cleanup. */
final class SlotAction {
    static final String[] LABELS={"Check slot budget","Enroll second in slot","Open slot reader","Publish third in slot","Retire prior in slot","Close slot reader","Retire prior in slot"};
    static String label(int i){return i<LABELS.length?LABELS[i]:"Slot proof complete";}
    final Context ctx;final SharedPreferences prefs;int expected;
    PrivateGenerations.ReadLease<RepeatFixture.Handle> held;
    SlotAction(Context c,SharedPreferences p){ctx=c;prefs=p;}
    boolean enabled(){return prefs.getBoolean("qa_slot_controls",false);}
    static void need(boolean b,String msg)throws IOException{if(!b)throw new IOException(msg);}
    interface Run {void act(SlotLineage s)throws IOException;}
    private static String legacy(LegacyInput old,Path original)throws IOException{
        old.recheck();Path m=original.resolve("writer.lock");
        try {
            android.system.StructStat lock=android.system.Os.lstat(m.toString());
            need(lock.st_nlink==1&&lock.st_uid==Process.myUid()&&android.system.OsConstants.S_ISREG(lock.st_mode)&&lock.st_size==0,"unknown original legacy mutex");
            return QualifiedCreation.stable(original.resolve("legacy.bin"))+"\n"+QualifiedCreation.stable(original.resolve("legacy.receipt"))+"\n"+
                    lock.st_dev+" "+lock.st_ino+" "+lock.st_ctim.tv_sec+" "+lock.st_ctim.tv_nsec+"\n"+OwnedFixturePublication.OLD+"\n";
        }catch(android.system.ErrnoException e){throw new IOException("unqualified original legacy mutex",e);}
    }
    // Called only by instrumentation immediately after seeding the foundation, before
    // the initial Download tap, while original admission is still held. No backfill.
    static void seedOriginal(Path root)throws IOException{
        Path original=root.resolve(OwnedFixturePublication.LEGACY_DIR),creation=root.resolve(OwnedFixturePublication.DIR).resolve("base.creation");
        try(LegacyInput old=LegacyInput.open(original,OwnedFixturePublication.LEGACY_ID,OwnedFixturePublication.SIZE,OwnedFixturePublication.OLD,Long.MAX_VALUE,new LegacyAndroid())){
            SlotSeed.fresh(root,creation,QualifiedCreation::stable,()->legacy(old,original));
        }
    }
    static void with(Context ctx,UUID g,Run operation)throws IOException{
        OwnedFixturePublication.repeat(ctx.getNoBackupFilesDir().toPath(),g,q->{
            Path original=q.root.resolve(OwnedFixturePublication.LEGACY_DIR),creation=q.root.resolve(OwnedFixturePublication.DIR).resolve("base.creation");
            q.selected.add(q.root.resolve(SlotSeed.NAME)); // original input remains charged
            try(LegacyInput old=LegacyInput.open(original,OwnedFixturePublication.LEGACY_ID,OwnedFixturePublication.SIZE,OwnedFixturePublication.OLD,Long.MAX_VALUE,q.fd)){
                SlotLineage s=new SlotLineage(q,()->SlotSeed.verify(q.root,creation,QualifiedCreation::stable,()->legacy(old,original)));
                operation.act(s);old.recheck();
            }
        });
    }
    private void stage(String tag)throws IOException{
        if(!tag.equals("STAGED"))return;
        File signal=new File(ctx.getFilesDir(),"qa-reader-barrier-slot-staged"),release=new File(ctx.getFilesDir(),"qa-reader-release-slot-staged");
        need(!release.exists()&&signal.createNewFile(),"stale slot barrier");
        try(FileOutputStream out=new FileOutputStream(signal)){out.write((Process.myPid()+"\n").getBytes(StandardCharsets.US_ASCII));out.getFD().sync();}
        long end=SystemClock.elapsedRealtime()+120000;
        while(!release.isFile()){need(SystemClock.elapsedRealtime()<end,"slot barrier timed out");SystemClock.sleep(50);}
    }
    synchronized void tap(int i)throws IOException{
        need(i==expected&&enabled()&&i>=0&&i<LABELS.length&&prefs.getBoolean("selected",false)&&Application.getProcessName().equals(ctx.getApplicationInfo().processName),"not current explicit slot action");
        OwnedFixtureWorker.requireSupported(Build.VERSION.SDK_INT);
        String raw=prefs.getString("generation",null);need(raw!=null,"no original request");UUID g=UUID.fromString(raw);need(g.toString().equals(raw),"unqualified original request");
        final String[] result={null};
        with(ctx,g,s->{
            SlotLineage.Budget b=s.quote();String state,pin="-";
            switch(i){
                case 0:
                    try{s.enroll(b.min-1);throw new IOException("short quota admitted");}
                    catch(IOException e){need("slot capacity hold".equals(e.getMessage()),"not exact software quota refusal");}
                    state="LOW";break;
                case 1:
                    s.enroll(b.min);need(s.inspect()==PrivateGenerations.State.BASE,"no committed first");
                    state="ENROLLED";break;
                case 2:
                    need(held==null,"slot reader already open");held=s.open();pin=held.value().digest;
                    need(RepeatFixture.SECOND.equals(pin),"wrong selected second");state="OPEN";break;
                case 3:
                    need(held!=null,"slot old reader missing");s.boundary=this::stage;s.third(b.min);
                    held.value().recheck();try(PrivateGenerations.ReadLease<RepeatFixture.Handle> current=s.open()){pin=current.value().digest;}
                    need(RepeatFixture.THIRD.equals(pin)&&s.inspect()==PrivateGenerations.State.SETTLED,"wrong selected third");state="SETTLED";break;
                case 4:
                    need(held!=null,"slot old reader missing");
                    try{s.retire(b.min);throw new IOException("retired live reader");}
                    catch(PrivateGenerations.ReadersBusy ok){held.value().recheck();pin=held.value().digest;}
                    state="BUSY";break;
                case 5:
                    need(held!=null,"slot old reader missing");held.value().recheck();pin=held.value().digest;held.close();held=null;
                    need(s.inspect()==PrivateGenerations.State.SETTLED,"closing promoted retirement");state="CLOSED";break;
                case 6:
                    need(held==null,"slot old reader still held");s.retire(b.min);need(s.inspect()==PrivateGenerations.State.RETIRED,"not retired");
                    try(PrivateGenerations.ReadLease<RepeatFixture.Handle> current=s.open()){pin=current.value().digest;}
                    state="RETIRED";break;
                default:throw new IOException("unknown slot action");
            }
            SlotLineage.Budget after=s.quote();
            result[0]=Process.myPid()+" "+i+" "+state+" "+b.min+" "+b.retained+" "+b.peak+" "+b.used+" "+after.used+" "+pin+"\n";
        });
        need(result[0]!=null,"missing slot result");AtomicFile f=new AtomicFile(new File(ctx.getFilesDir(),"qa-slot-result"));FileOutputStream out=f.startWrite();
        try{out.write(result[0].getBytes(StandardCharsets.US_ASCII));f.finishWrite(out);}catch(IOException e){f.failWrite(out);throw e;}
        expected++;
    }
}
