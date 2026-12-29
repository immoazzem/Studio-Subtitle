package com.studiosubtitle;

import android.content.Context;
import android.os.Build;
import android.os.Process;
import android.os.SystemClock;
import android.system.*;
import android.util.Log;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.*;
import org.junit.runner.RunWith;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import static org.junit.Assert.*;
import static java.nio.file.StandardOpenOption.*;
import static java.nio.file.StandardCopyOption.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Loaded only from the disposable instrumentation APK, executed as target app UID. */
@RunWith(AndroidJUnit4.class)
public class LinkFreeJourney {
    // Linux UAPI XATTR_CREATE = 1; the constant itself is hidden on Android.
    // Os.getxattr/setxattr are PUBLIC from API 26. No JNI/reflection/private API.
    private static final int CREATE_XATTR=1;
    private static final String NAME="user."+LinkFreeGate.ATTR, LOG="LinkFreeQA";
    private Path base,work;
    private LinkFreeGate gate;
    private UUID generation;
    private static IOException denied(String operation,ErrnoException e){
        Log.i(LOG,"XATTR "+operation+" errno="+e.errno);
        return new IOException(operation+" errno="+e.errno,e);
    }
    private static final LinkFreeGate.Meta META=new LinkFreeGate.Meta(){
        public long[] identity(Path p)throws IOException{
            try{StructStat s=Os.lstat(p.toString());if(!OsConstants.S_ISREG(s.st_mode))throw new IOException("not regular");
                return new long[]{s.st_dev,s.st_ino,s.st_nlink};
            }catch(ErrnoException e){throw denied("lstat",e);}
        }
        public byte[] tag(Path p)throws IOException{
            try{return Os.getxattr(p.toString(),NAME);}catch(ErrnoException e){throw denied("get",e);}
        }
        public void createTag(Path p,byte[] v)throws IOException{
            try{Os.setxattr(p.toString(),NAME,v,CREATE_XATTR);}catch(ErrnoException e){throw denied("create",e);}
        }
    };
    @Before public void contract()throws Exception{
        var ins=InstrumentationRegistry.getInstrumentation();
        Context ctx=ins.getTargetContext();
        Assume.assumeTrue("Isolated public emulator only","xattr-v1".equals(InstrumentationRegistry.getArguments().getString("xattrProbe")));
        assertEquals(35,Build.VERSION.SDK_INT);assertEquals("x86_64",Build.SUPPORTED_ABIS[0]);
        assertEquals("com.studiosubtitle",ctx.getPackageName());assertEquals(ctx.getApplicationInfo().uid,Process.myUid());
        assertTrue("actual application UID",Process.myUid()>=10000);
        assertTrue((ctx.getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE)!=0);
        assertEquals(ctx.getApplicationInfo().processName,android.app.Application.getProcessName());
        base=ctx.getNoBackupFilesDir().toPath().resolve("qa-linkfree-v1");
        if(!Files.exists(base,NOFOLLOW_LINKS))Files.createDirectory(base);
        assertTrue(Files.isDirectory(base,NOFOLLOW_LINKS));
        Log.i(LOG,"APP uid="+Process.myUid()+" pid="+Process.myPid()+" api=35 abi=x86_64");
    }
    private void open(String name,boolean fresh)throws IOException{
        if(!Set.of("main","unreceipted","reuse").contains(name))throw new IOException("unknown fixed case");
        work=base.resolve(name);
        if(fresh)Files.createDirectory(work);else assertTrue(Files.isDirectory(work,NOFOLLOW_LINKS));
        gate=new LinkFreeGate(work,META);
    }
    private UUID id()throws IOException{
        List<String> owner=Files.readAllLines(work.resolve(LinkFreeGate.MARKER));
        assertEquals("STUDIO_MODEL_OWNER 2",owner.get(0));return UUID.fromString(owner.get(1));
    }
    private void stamp(String step)throws IOException{
        Path file=base.resolve(step+".pid");
        try(var out=java.nio.channels.FileChannel.open(file,CREATE_NEW,WRITE,NOFOLLOW_LINKS)){
            out.write(java.nio.ByteBuffer.wrap(Integer.toString(Process.myPid()).getBytes(java.nio.charset.StandardCharsets.US_ASCII)));
            out.force(true);
        }
        Log.i(LOG,"BARRIER="+step+" pid="+Process.myPid());
    }
    private void waitKill(String step)throws IOException{
        stamp(step);
        long deadline=SystemClock.elapsedRealtime()+90_000;
        while(SystemClock.elapsedRealtime()<deadline)SystemClock.sleep(50);
        throw new IOException("host failed to kill acknowledged process");
    }
    private Path slot(String name){return work.resolve(LinkFreeGate.DIR).resolve(name);}
    private void expectRefusal(String label,Attempt a)throws Exception{
        try{a.run();fail("accepted "+label);}catch(IOException expected){Log.i(LOG,"REFUSE "+label);}
    }
    interface Attempt{void run()throws Exception;}
    @Test public void interruptedBeforeReceipt()throws Exception{
        open("unreceipted",true);
        gate.initialise(phase->{Log.i(LOG,"PHASE="+phase);if(phase.equals("PRE_RECEIPT"))waitKill("noReceipt");});
        fail("not interrupted");
    }
    @Test public void coldUnreceipted()throws Exception{
        open("unreceipted",false);UUID g=id();
        byte[] owner=Files.readAllBytes(work.resolve(LinkFreeGate.MARKER));
        expectRefusal("unreceipted inspect",()->gate.inspect(g));expectRefusal("unreceipted publish",()->gate.publish(g,p->{}));
        expectRefusal("unreceipted settle",()->gate.settle(g));
        assertArrayEquals(owner,Files.readAllBytes(work.resolve(LinkFreeGate.MARKER)));
        assertArrayEquals(LinkFreeGate.OLD,Files.readAllBytes(slot(LinkFreeGate.TARGET)));
        assertArrayEquals(LinkFreeGate.BODY,Files.readAllBytes(slot(LinkFreeGate.STAGE)));
        assertFalse(Files.exists(slot(LinkFreeGate.RECEIPT),NOFOLLOW_LINKS));stamp("coldNoReceipt");
    }
    @Test public void stageAndWait()throws Exception{
        open("main",true);UUID g=gate.initialise(p->Log.i(LOG,"PHASE="+p));
        assertEquals("STAGED",gate.inspect(g));
        Path stage=slot(LinkFreeGate.STAGE);byte[] tag=META.tag(stage);
        try { Os.setxattr(stage.toString(),NAME,new byte[32],CREATE_XATTR);fail("create flag replaced existing metadata"); }
        catch(ErrnoException e){assertEquals("create-only flag",OsConstants.EEXIST,e.errno);}
        assertArrayEquals(tag,META.tag(stage));Log.i(LOG,"XATTR_CREATE existing tag refused EEXIST");
        gate.publish(g,p->{if(p.equals("PRE_RENAME"))waitKill("preRename");});
        fail("not interrupted");
    }
    // Replace pathname only after putting original in a private sibling outside the fixed slot.
    // Explicitly copied xattr on a distinct live inode is a more difficult accidental copy than
    // copying bytes alone; it must still fail even though the old inode has not been unlinked.
    private void substitution(UUID g,Path p,byte[] same,String label,boolean copyTag,boolean settle)throws Exception{
        Path saved=work.resolve("fault-saved-original.bin");
        byte[] tag=META.tag(p);long[] original=META.identity(p);
        Files.move(p,saved,ATOMIC_MOVE);
        Files.write(p,same,CREATE_NEW,WRITE);
        if(copyTag)META.createTag(p,tag);
        assertNotEquals(original[1],META.identity(p)[1]);
        expectRefusal(label,()->gate.inspect(g));
        if(settle)expectRefusal(label+" explicit settle",()->gate.settle(g));
        else expectRefusal(label+" explicit publish",()->gate.publish(g,x->{}));
        assertArrayEquals(same,Files.readAllBytes(p));assertTrue(Files.exists(work.resolve(LinkFreeGate.MARKER),NOFOLLOW_LINKS));
        Files.delete(p);Files.move(saved,p,ATOMIC_MOVE);BoundModelJob.syncDir(p.getParent());BoundModelJob.syncDir(work);
        assertArrayEquals(original,META.identity(p));
    }
    @Test public void coldStagedNegativesAndPublish()throws Exception{
        open("main",false);UUID g=id();assertEquals("STAGED",gate.inspect(g));stamp("coldStaged");
        byte[] owner=Files.readAllBytes(work.resolve(LinkFreeGate.MARKER));
        expectRefusal("stale generation",()->gate.publish(UUID.randomUUID(),p->{}));
        expectRefusal("early settle",()->gate.settle(g));
        substitution(g,slot(LinkFreeGate.TARGET),LinkFreeGate.OLD,"same-byte predecessor copied tag",true,false);
        substitution(g,slot(LinkFreeGate.STAGE),LinkFreeGate.BODY,"same-byte staged missing tag",false,false);
        substitution(g,slot(LinkFreeGate.STAGE),LinkFreeGate.BODY,"same-byte staged copied tag",true,false);
        // A same-inode metadata-only fault, then exact test-only restoration.
        Path stage=slot(LinkFreeGate.STAGE);byte[] tag=META.tag(stage),changed=tag.clone();changed[0]^=1;
        long[] identity=META.identity(stage);
        Os.setxattr(stage.toString(),NAME,changed,2); // Linux UAPI XATTR_REPLACE
        expectRefusal("wrong tag on exact inode",()->gate.inspect(g));
        expectRefusal("wrong tag before publish",()->gate.publish(g,p->{}));
        Os.setxattr(stage.toString(),NAME,tag,2);
        try(var out=java.nio.channels.FileChannel.open(stage,WRITE,NOFOLLOW_LINKS)){out.force(true);}
        assertArrayEquals(identity,META.identity(stage));
        assertArrayEquals(owner,Files.readAllBytes(work.resolve(LinkFreeGate.MARKER)));
        gate.publish(g,p->{if(p.equals("POST_RENAME"))waitKill("postRename");});
        fail("not interrupted");
    }
    @Test public void coldPublishedNegativesAndSettle()throws Exception{
        open("main",false);UUID g=id();assertEquals("PUBLISHED",gate.inspect(g));stamp("coldPublished");
        byte[] owner=Files.readAllBytes(work.resolve(LinkFreeGate.MARKER));
        expectRefusal("duplicate publish",()->gate.publish(g,p->{}));
        substitution(g,slot(LinkFreeGate.TARGET),LinkFreeGate.BODY,"published same-byte missing tag",false,true);
        substitution(g,slot(LinkFreeGate.TARGET),LinkFreeGate.BODY,"published same-byte copied tag",true,true);
        assertArrayEquals(owner,Files.readAllBytes(work.resolve(LinkFreeGate.MARKER)));
        gate.settle(g);assertEquals("SETTLED",gate.inspect(g));assertArrayEquals(owner,Files.readAllBytes(slot(LinkFreeGate.ARCHIVE)));
        stamp("explicitSettlement");
    }
    @Test public void coldSettled()throws Exception{
        open("main",false);UUID g=UUID.fromString(Files.readAllLines(slot(LinkFreeGate.ARCHIVE)).get(1));
        assertEquals("SETTLED",gate.inspect(g));expectRefusal("duplicate settlement",()->gate.settle(g));stamp("coldSettled");
    }
    @Test public void attemptInodeRecycle()throws Exception{
        open("reuse",true);UUID g=gate.initialise(p->Log.i(LOG,"PHASE="+p));Path candidate=slot(LinkFreeGate.STAGE);
        long[] first=META.identity(candidate);boolean recycled=false;
        // The first unlink deliberately destroys only this test case. Every new file
        // contains the exact correct bytes and lacks the independent nonce. Never retag.
        for(int i=0;i<256;i++){
            Files.delete(candidate);Files.write(candidate,LinkFreeGate.BODY,CREATE_NEW,WRITE);
            long[] actual=META.identity(candidate);
            if(actual[0]==first[0]&&actual[1]==first[1]){
                recycled=true;Log.i(LOG,"RECYCLE observed iteration="+(i+1));break;
            }
        }
        expectRefusal("same-byte replacement"+(recycled?" with inode reuse":"; reuse not observed"),()->gate.inspect(g));
        expectRefusal("unbound replacement before publish",()->gate.publish(g,p->{}));
        assertTrue(Files.exists(work.resolve(LinkFreeGate.MARKER),NOFOLLOW_LINKS));
        assertArrayEquals(LinkFreeGate.OLD,Files.readAllBytes(slot(LinkFreeGate.TARGET)));
        Log.i(LOG,"RECYCLE observed="+recycled);stamp("reuse");
    }
}
