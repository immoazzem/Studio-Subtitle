package com.studiosubtitle;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.os.Process;
import android.util.Log;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.*;
import org.junit.runner.RunWith;
import java.io.*;
import java.nio.file.*;
import java.util.UUID;
import java.util.concurrent.*;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class SqlJourney {
    Context ctx; SqlWire route; Path root,ack,marker;
    @Before public void setup() throws Exception {
        assertEquals("loopback", InstrumentationRegistry.getArguments().getString("modelFixture"));
        ctx=InstrumentationRegistry.getInstrumentation().getTargetContext();
        root=ctx.getNoBackupFilesDir().toPath();ack=ctx.getFilesDir().toPath().resolve("sql-ack");
        marker=root.resolve("studio-model-owner-v1");route=new SqlWire(ctx);
    }
    UUID owner() throws Exception {return UUID.fromString(new String(Files.readAllBytes(ack),"US-ASCII").split(" ")[1]);}
    interface Op {void run() throws Exception;}
    static void no(Op op) throws Exception {
        try{op.run();}catch(IOException expected){return;}fail("accepted missing or invalid transfer evidence");
    }
    @Test public void measureOriginalLinkFailure() throws Exception {
        UUID g=route.co.acquireOwned(SqlWire.SPEC);
        try(BoundModelJob job=route.co.open(g,SqlWire.SPEC)){
            try{job.newPrefix();fail("old anchor unexpectedly worked on this emulator");}
            catch(AccessDeniedException expected){assertTrue(expected.toString(),expected.toString().contains("prefix.part.anchor"));}
        }
        assertTrue(Files.isRegularFile(marker));Log.i("SqlChunkQA","BASELINE old hard-link denied; held before GET");
    }
    @Test public void acknowledgeAndWaitForExternalKill() throws Exception {
        UUID g=route.co.acquireOwned(SqlWire.SPEC);CountDownLatch ready=new CountDownLatch(1);
        try(SqlWire.Capture live=route.start(g,n->{if(n==8193)ready.countDown();})){
            assertTrue(ready.await(15,TimeUnit.SECONDS)); assertTrue(live.alive());
            no(()->route.release(g)); SqlChunks.Receipt r=live.pause();
            assertEquals(8193,r.count);assertEquals("\"qa-version-A\"",r.tag);assertFalse(live.alive());
        }
        no(()->route.release(g)); assertTrue(Files.exists(marker));
        try(FileOutputStream out=new FileOutputStream(ack.toFile())){out.write((Process.myPid()+" "+g).getBytes("US-ASCII"));out.getFD().sync();}
        Log.i("SqlChunkQA","PAUSE acknowledged after closed writer, committed DB and independent reopen, pid="+Process.myPid());
        new CountDownLatch(1).await(90,TimeUnit.SECONDS);fail("external controller did not kill acknowledged process");
    }
    @Test public void coldReadAndRefuseDecoyForeignOwnerAndShortBudget() throws Exception {
        UUID g=owner();assertNotEquals(Integer.parseInt(new String(Files.readAllBytes(ack),"US-ASCII").split(" ")[0]),Process.myPid());
        byte[] markerBytes=Files.readAllBytes(marker);assertEquals(8193,route.inspect(g,false).count);
        byte[] decoy=new byte[24607];for(int i=0;i<decoy.length;i++)decoy[i]=(byte)(73*i+17*(i/4)+i/32+91);
        Path other=root.resolve("unrelated-pinned.bin");Files.write(other,decoy);assertEquals(SqlWire.SPEC.pin,BoundModelJob.hash(other));
        no(()->route.release(g)); no(()->route.release(UUID.randomUUID()));
        no(()->route.resume(UUID.randomUUID(),Long.MAX_VALUE));
        no(()->route.co.release(g,new BoundModelJob.Spec("some-other.bin",SqlWire.URL,24607,SqlWire.SPEC.pin)));
        no(()->route.co.release(g,new BoundModelJob.Spec(SqlWire.SPEC.name,SqlWire.URL+"-other",24607,SqlWire.SPEC.pin)));
        no(()->route.co.release(g,new BoundModelJob.Spec(SqlWire.SPEC.name,SqlWire.URL,24607,"0".repeat(64))));
        try{route.resume(g,SqlChunks.NEED-1);fail("low budget reached network");}
        catch(SqlChunks.Space expected){assertEquals(SqlChunks.NEED,expected.need);}
        assertArrayEquals(markerBytes,Files.readAllBytes(marker));
        Log.i("SqlChunkQA","COLD held pinned decoy, foreign owner/model/source/pin and one-byte-short planning budget");
    }
    @Test public void staleResponseRefused() throws Exception {
        UUID g=owner();try{route.resume(g,Long.MAX_VALUE);fail("stale returned ETag admitted");}
        catch(CheckpointGate.Refused e){assertEquals(CheckpointGate.Reason.VALIDATOR,e.reason);}
        assertEquals(8193,route.inspect(g,false).count);no(()->route.release(g));
    }
    @Test public void badSuffixRollsBack() throws Exception {
        UUID g=owner();try{route.resume(g,Long.MAX_VALUE);fail("wrong representation admitted");}
        catch(SqlChunks.Reject e){assertEquals("whole pin",e.getMessage());}
        assertEquals(8193,route.inspect(g,false).count);no(()->route.release(g));
    }
    @Test public void explicitCorrectRangeVerifiesButDoesNotRelease() throws Exception {
        UUID g=owner();route.resume(g,SqlChunks.NEED);assertEquals(8193,route.inspect(g,true).count);
        try(BoundModelJob lease=route.co.open(g,SqlWire.SPEC)){no(()->route.release(g));}
        assertTrue(Files.exists(marker));Log.i("SqlChunkQA","VERIFIED pinned complete original; receipt alone did not release");
    }
    @Test public void corruptCommittedChunkHoldsThenOnlyRestoredRealJobReleases() throws Exception {
        UUID g=owner(); Path path=BoundModelJob.location(root,g).resolve(SqlChunks.NAME);
        byte[] dbBytes=Files.readAllBytes(path),before=Files.readAllBytes(marker);
        // Fault injection only, with no live manager/connection. Restoring the saved fixture is NOT a production repair.
        try(SQLiteDatabase db=SqlChunks.connectExisting(path)){
            db.execSQL("UPDATE chunk SET body=zeroblob(length(body)) WHERE pos=0");
        }
        no(()->route.release(g));no(()->route.inspect(g,true));
        assertArrayEquals(before,Files.readAllBytes(marker));
        Files.write(path,dbBytes,StandardOpenOption.TRUNCATE_EXISTING,StandardOpenOption.WRITE);
        assertEquals(8193,route.inspect(g,true).count);route.release(g);
        assertFalse(Files.exists(marker));no(()->route.release(g));no(()->route.resume(g,Long.MAX_VALUE));
        Log.i("SqlChunkQA","RELEASE corrupt chunk held; exact original closed generation released once");
    }
    @Test public void genuinePreviouslyCompletedDatabaseCannotCompleteNextOwner() throws Exception {
        UUID g=route.co.acquireOwned(SqlWire.SPEC); Path dest=BoundModelJob.location(root,g).resolve(SqlChunks.NAME);
        byte[] m=Files.readAllBytes(marker);no(()->route.release(g));assertFalse(Files.exists(dest));
        Path source=ctx.getFilesDir().toPath().resolve("prior-completed.sqlite");
        // The host supplied the actual first generation's complete DB, with its original chunk hashes and pin.
        Files.copy(source,dest); assertEquals(BoundModelJob.hash(source),BoundModelJob.hash(dest));
        no(()->route.release(g));no(()->route.inspect(g,true));no(()->route.resume(g,Long.MAX_VALUE));
        assertArrayEquals(m,Files.readAllBytes(marker));assertEquals(BoundModelJob.hash(source),BoundModelJob.hash(dest));
        Log.i("SqlChunkQA","FOREIGN actual pin-identical, previously completed DB held current generation, no GET");
    }
}
