package com.studiosubtitle;
import android.os.Process;
import android.util.Log;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.*;

/** Disposable fixture only. Both interruptions require an external process kill. */
@RunWith(AndroidJUnit4.class)
public class DiscardJourney extends ScaleJourney {
    static final byte[] OTHER="independent private generation sentinel\n".getBytes(StandardCharsets.US_ASCII);
    static final long RETRY_PREFIX=4L<<20;
    static final String RETRY_PART="25daa6dcef3736faac41da9d4fbf1d82abb43278c2c60588f1166c16dde49f5a";
    Path record(String n){return ctx.getFilesDir().toPath().resolve(n);}
    UUID other()throws IOException{
        return UUID.fromString(new String(Files.readAllBytes(record("qa-other-generation")),StandardCharsets.US_ASCII));
    }
    Path retry(UUID g){return dir(g).resolve(InterruptedJourney.RETRY);}
    Path candidate(UUID g){return dir(g).resolve(ScaleFile.NAME);}
    Path db(UUID g){return dir(g).resolve(ScaleChunks.NAME);}
    Path intent(UUID g){return dir(g).resolve("qa-discard.intent");}
    void recordSync(String n,String value)throws IOException{
        Path p=record(n);
        try(FileChannel c=FileChannel.open(p,CREATE_NEW,WRITE,NOFOLLOW_LINKS)){
            ByteBuffer b=ByteBuffer.wrap(value.getBytes(StandardCharsets.US_ASCII));
            while(b.hasRemaining())assertTrue(c.write(b)>0);
            c.force(true);
        }BoundModelJob.syncDir(p.getParent());
    }
    Set<String> entries(Path d)throws IOException{
        Set<String> all=new HashSet<>();try(DirectoryStream<Path> stream=Files.newDirectoryStream(d)){
            for(Path p:stream)all.add(p.getFileName().toString());
        }return all;
    }
    void assertPreserved()throws IOException{
        assertInstalled();UUID other=other();assertNotEquals(owner(),other);
        assertTrue(Files.isRegularFile(dir(other).resolve("writer.lock"),NOFOLLOW_LINKS));
        assertArrayEquals(OTHER,Files.readAllBytes(dir(other).resolve("independent.sentinel")));
        assertEquals(Set.of("writer.lock","independent.sentinel"),entries(dir(other)));
    }
    void assertCandidate(UUID g)throws IOException{
        assertTrue(Files.isRegularFile(candidate(g),NOFOLLOW_LINKS));
        assertEquals(ScaleSeed.PREFIX,Files.size(candidate(g)));
        assertEquals(InterruptedJourney.PART,BoundModelJob.hash(candidate(g)));
        assertTrue(Files.isRegularFile(db(g),NOFOLLOW_LINKS));
    }
    void assertRetry(UUID g)throws IOException{
        assertTrue(Files.isRegularFile(retry(g),NOFOLLOW_LINKS));
        assertEquals(RETRY_PREFIX,Files.size(retry(g)));
        assertEquals(RETRY_PART,BoundModelJob.hash(retry(g)));
    }
    void sameMarker(byte[] before)throws IOException{assertArrayEquals(before,Files.readAllBytes(marker));}
    void assertNewProcess(String n,UUID g,long extent)throws IOException{
        String[] a=new String(Files.readAllBytes(record(n)),StandardCharsets.US_ASCII).split(" ");
        assertEquals(3,a.length);assertNotEquals(Integer.parseInt(a[0]),Process.myPid());
        assertEquals(g.toString(),a[1]);assertEquals(Long.toString(extent),a[2]);
    }
    void waitForKill(String n,UUID g,long extent)throws IOException{
        recordSync(n,Process.myPid()+" "+g+" "+extent);
        Log.i("SqlDiscardQA","KILL-BARRIER "+n+" extent="+extent+" owner="+g+" pid="+Process.myPid());
        try{new CountDownLatch(1).await(150,TimeUnit.SECONDS);}
        catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException("external kill interrupted",e);}
        throw new AssertionError("external controller did not kill at durable barrier");
    }
    void discard(UUID g,boolean continuation)throws IOException{
        new ExclusiveTransferSlot(root).discardRetryFixture(g,continuation,null);
    }
    void ordinaryHeld(UUID g)throws Exception{
        refused(()->co.release(g,ScaleSeed.SPEC));
        refused(()->co.legacy(()->{throw new AssertionError("ordinary transfer admitted");}));
        refused(()->RetryFile.copy(co,g,Long.MAX_VALUE));
        refused(()->co.acquireOwned(ScaleSeed.SPEC));
    }
    byte flip(Path p,Byte value)throws IOException{
        try(FileChannel c=FileChannel.open(p,READ,WRITE,NOFOLLOW_LINKS)){
            ByteBuffer data=ByteBuffer.allocate(1);assertEquals(1,c.read(data,0));byte old=data.array()[0];
            data.put(0,value==null?(byte)(old^1):value);data.rewind();
            assertEquals(1,c.write(data,0));c.force(true);return old;
        }
    }
    @Test public void seedUnrelated()throws Exception{
        UUID unrelated=UUID.randomUUID();assertNotEquals(owner(),unrelated);
        BoundModelJob.initialize(root,unrelated);
        Path file=dir(unrelated).resolve("independent.sentinel");
        try(FileChannel c=FileChannel.open(file,EnumSet.of(CREATE_NEW,WRITE),
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))){
            ByteBuffer b=ByteBuffer.wrap(OTHER);while(b.hasRemaining())assertTrue(c.write(b)>0);c.force(true);
        }
        BoundModelJob.syncDir(dir(unrelated));recordSync("qa-other-generation",unrelated.toString());
        assertPreserved();Log.i("SqlDiscardQA","INSTALLED-PATH "+installed.toRealPath());
    }
    @Test public void retryUntilExternalKill()throws Exception{
        UUID g=owner();assertCandidate(g);assertPreserved();byte[] before=Files.readAllBytes(marker);
        RetryFile.copy(co,g,RetryFile.NEED,n->{
            assertEquals(RETRY_PREFIX,n);assertRetry(g);assertCandidate(g);assertPreserved();sameMarker(before);
            waitForKill("qa-retry-kill",g,n);
        });
        fail("retry did not exercise the external kill");
    }
    @Test public void coldHoldsInterruptedRetryAndRejectsBadInputs()throws Exception{
        UUID g=owner();assertNewProcess("qa-retry-kill",g,RETRY_PREFIX);byte[] before=Files.readAllBytes(marker);
        assertCandidate(g);assertRetry(g);assertPreserved();String dbHash=BoundModelJob.hash(db(g));
        ordinaryHeld(g);
        if(!"yes".equals(InstrumentationRegistry.getArguments().getString("scaleBaseline"))){
            refused(()->discard(other(),false));refused(()->discard(other(),true));refused(()->discard(g,true));
            assertFalse(Files.exists(intent(g),NOFOLLOW_LINKS));
            Path unexpected=dir(g).resolve("unexpected-qa-entry");
            Files.createSymbolicLink(unexpected,dir(other()).resolve("independent.sentinel"));
            try{
                refused(()->discard(g,false));assertTrue(Files.isSymbolicLink(unexpected));
                assertCandidate(g);assertRetry(g);sameMarker(before);
                assertFalse(Files.exists(intent(g),NOFOLLOW_LINKS));assertPreserved();
            }finally{Files.delete(unexpected);BoundModelJob.syncDir(dir(g));}
            byte old=flip(retry(g),null);
            try{
                refused(()->discard(g,false));assertCandidate(g);sameMarker(before);
                assertEquals(RETRY_PREFIX,Files.size(retry(g)));assertNotEquals(RETRY_PART,BoundModelJob.hash(retry(g)));
                assertFalse(Files.exists(intent(g),NOFOLLOW_LINKS));assertPreserved();
            }finally{flip(retry(g),old);}
        }
        assertCandidate(g);assertRetry(g);sameMarker(before);assertPreserved();
        assertEquals(dbHash,BoundModelJob.hash(db(g)));assertFalse(Files.exists(intent(g),NOFOLLOW_LINKS));
        Log.i("SqlDiscardQA","COLD-RETRY held partial retry="+RETRY_PREFIX+" old_candidate="+ScaleSeed.PREFIX);
    }
    @Test public void discardUntilExternalKill()throws Exception{
        UUID g=owner();byte[] before=Files.readAllBytes(marker);assertCandidate(g);assertRetry(g);assertPreserved();
        if("yes".equals(InstrumentationRegistry.getArguments().getString("scaleBaseline"))){
            refused(()->co.release(g,ScaleSeed.SPEC));
            assertCandidate(g);assertRetry(g);sameMarker(before);assertPreserved();
            fail("no explicit discard settlement");
        }
        new ExclusiveTransferSlot(root).discardRetryFixture(g,false,()->{
            assertTrue(Files.isRegularFile(intent(g),NOFOLLOW_LINKS));
            assertFalse(Files.exists(retry(g),NOFOLLOW_LINKS));assertCandidate(g);sameMarker(before);assertPreserved();
            // No reentrant admission or writer lock from this in-lock callback.
            waitForKill("qa-discard-kill",g,1);
        });
        fail("discard did not exercise the external kill");
    }
    @Test public void coldHoldsInterruptedDiscard()throws Exception{
        UUID g=owner();assertNewProcess("qa-discard-kill",g,1);byte[] before=Files.readAllBytes(marker);
        assertFalse(Files.exists(retry(g),NOFOLLOW_LINKS));assertCandidate(g);assertPreserved();
        assertTrue(Files.isRegularFile(intent(g),NOFOLLOW_LINKS));byte[] plan=Files.readAllBytes(intent(g));
        String dbHash=BoundModelJob.hash(db(g));
        ordinaryHeld(g);refused(()->discard(other(),true));refused(()->discard(other(),false));refused(()->discard(g,false));
        sameMarker(before);assertArrayEquals(plan,Files.readAllBytes(intent(g)));assertCandidate(g);assertPreserved();
        byte old=flip(intent(g),null);
        try{
            refused(()->discard(g,true));assertCandidate(g);sameMarker(before);assertPreserved();
            assertFalse(Files.exists(retry(g),NOFOLLOW_LINKS));assertTrue(Files.isRegularFile(intent(g),NOFOLLOW_LINKS));
        }finally{flip(intent(g),old);}
        assertArrayEquals(plan,Files.readAllBytes(intent(g)));assertEquals(dbHash,BoundModelJob.hash(db(g)));
        assertCandidate(g);assertFalse(Files.exists(retry(g),NOFOLLOW_LINKS));sameMarker(before);assertPreserved();
        Log.i("SqlDiscardQA","COLD-DISCARD intent held, retry absent, candidate and DB retained");
    }
    void settled(UUID g)throws IOException{
        assertFalse(Files.exists(retry(g),NOFOLLOW_LINKS));assertFalse(Files.exists(candidate(g),NOFOLLOW_LINKS));
        assertFalse(Files.exists(db(g),NOFOLLOW_LINKS));assertTrue(Files.isRegularFile(intent(g),NOFOLLOW_LINKS));
        assertEquals(Set.of("writer.lock","qa-discard.intent"),entries(dir(g)));assertPreserved();
    }
    @Test public void explicitlyContinueDiscard()throws Exception{
        UUID g=owner();discard(g,true);settled(g);assertFalse(Files.exists(marker,NOFOLLOW_LINKS));
        assertTrue(Files.isRegularFile(root.resolve("studio-model-admission-v1.lock"),NOFOLLOW_LINKS));
        Log.i("SqlDiscardQA","EXPLICIT-CONTINUE old owner cleared only after all three files absent");
    }
    @Test public void idempotentAndNewOwner()throws Exception{
        UUID g=owner();settled(g);assertFalse(Files.exists(marker,NOFOLLOW_LINKS));
        byte[] plan=Files.readAllBytes(intent(g));
        discard(g,true);settled(g);assertFalse(Files.exists(marker,NOFOLLOW_LINKS));
        assertArrayEquals(plan,Files.readAllBytes(intent(g)));
        final int[] calls={0};co.legacy(()->{calls[0]++;return kotlin.Unit.INSTANCE;});
        assertEquals(1,calls[0]);assertFalse(Files.exists(marker,NOFOLLOW_LINKS));
        UUID next=co.acquireOwned(ScaleSeed.SPEC);assertNotEquals(g,next);assertNotEquals(other(),next);
        recordSync("qa-new-generation",next.toString());byte[] before=Files.readAllBytes(marker);
        refused(()->discard(g,true));refused(()->discard(g,false));
        sameMarker(before);settled(g);assertArrayEquals(plan,Files.readAllBytes(intent(g)));
        assertEquals(Set.of("writer.lock"),entries(dir(next)));
        Log.i("SqlDiscardQA","IDEMPOTENT no-owner continuation accepted; newer owner retained="+next);
    }
}
