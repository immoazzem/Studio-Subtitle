package com.studiosubtitle;
import android.content.Context;
import android.os.Process;
import android.util.Log;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.*;
import org.junit.runner.RunWith;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.Assert.*;
@RunWith(AndroidJUnit4.class)
public class BoundPauseJourney {
    Context ctx;BoundDevice route;Path ack,marker;
    @Before public void setup()throws Exception{
        assertEquals("loopback",InstrumentationRegistry.getArguments().getString("modelFixture"));
        ctx=InstrumentationRegistry.getInstrumentation().getTargetContext();route=new BoundDevice(ctx);
        ack=ctx.getFilesDir().toPath().resolve("bound-ack");marker=ctx.getNoBackupFilesDir().toPath().resolve("studio-model-owner-v1");
    }
    UUID generation()throws Exception{return UUID.fromString(new String(Files.readAllBytes(ack)).split(" ")[1]);}
    interface Op{void run()throws Exception;}
    void denied(Op op)throws Exception{try{op.run();}catch(IOException expected){return;}fail("unverified admission");}
    @Test public void captureAndPauseForKill()throws Exception{
        UUID g=route.claim();CountDownLatch got=new CountDownLatch(1);
        try(var s=route.capture(g,n->{if(n==8193)got.countDown();})){
            assertTrue(got.await(12,TimeUnit.SECONDS));assertTrue(s.live.writerAlive());assertTrue(s.live.writerOpen());
            denied(()->route.release(g)); // writer lease demonstrably live
            var r=s.pause();assertEquals(8193,r.count);assertEquals("\"qa-version-A\"",r.tag);
            assertFalse(s.live.writerAlive());assertFalse(s.live.writerOpen());denied(()->route.release(g));
        }
        denied(()->route.release(g)); // paused even after closure is NOT terminal
        int pid=Process.myPid();try(FileOutputStream out=new FileOutputStream(ack.toFile())){
            out.write((pid+" "+g).getBytes("US-ASCII"));out.getFD().sync();}
        Log.i("BoundModelQA","PAUSE "+pid+" "+g+" original prefix 8193; writer+file closed");
        new CountDownLatch(1).await(85,TimeUnit.SECONDS);fail("host did not kill acknowledged PID");
    }
    @Test public void coldReadDecoyWrongOwnerAndCapacity()throws Exception{
        UUID g=generation();assertNotEquals(Integer.parseInt(new String(Files.readAllBytes(ack)).split(" ")[0]),Process.myPid());
        byte[] before=Files.readAllBytes(marker);var r=route.inspect(g);assertEquals(8193,r.count);
        Path decoy=ctx.getNoBackupFilesDir().toPath().resolve("qa-bound-unrelated.bin");
        byte[] same=new byte[24607];for(int i=0;i<same.length;i++)same[i]=(byte)(73*i+17*(i/4)+i/32+91);
        Files.write(decoy,same);assertEquals(route.spec.pin,BoundModelJob.hash(decoy));
        denied(()->route.release(g));denied(()->route.release(UUID.randomUUID()));denied(()->route.resume(UUID.randomUUID(),Long.MAX_VALUE));
        var wrong=new BoundModelJob.Spec("qa-another.bin",BoundDevice.URL,24607,route.spec.pin);
        denied(()->route.coordinator.release(g,wrong));assertArrayEquals(before,Files.readAllBytes(marker));
        long floor=route.resumeNeed(g);
        try{route.resume(g,floor-1);fail("one byte below safe estimate admitted");}catch(BoundStream.Space e){assertEquals(floor,e.need);}
        assertEquals(r.count,route.inspect(g).count);assertArrayEquals(before,Files.readAllBytes(marker));
        Log.i("BoundModelQA","COLD "+Process.myPid()+" decoy/stale/model/paused held; additional conservative resume budget="+floor);
    }
    @Test public void staleRangeRetainsRealCheckpoint()throws Exception{
        UUID g=generation();try{route.resume(g,Long.MAX_VALUE);fail("bad response accepted");}
        catch(CheckpointGate.Refused e){assertEquals(CheckpointGate.Reason.VALIDATOR,e.reason);}
        assertEquals(8193,route.inspect(g).count);denied(()->route.release(g));
    }
    @Test public void exactRangeProducesVerifiedButStillOwned()throws Exception{
        UUID g=generation();route.resume(g,route.resumeNeed(g));
        try(var j=route.coordinator.open(g,route.spec)){j.terminal();denied(()->route.release(g));}
        assertTrue(Files.exists(marker));Log.i("BoundModelQA","VERIFIED exact 24607; writer lease test refused release");
    }
    @Test public void wrongIdenticalInodeCannotReleaseThenRealCandidateCan()throws Exception{
        UUID g=generation();Path candidate;
        try(var j=route.coordinator.open(g,route.spec)){j.terminal();candidate=j.candidate();}
        Path tmp=ctx.getNoBackupFilesDir().toPath().resolve("qa-bound-original");byte[] before=Files.readAllBytes(marker);
        Files.move(candidate,tmp);try{
            Files.copy(ctx.getNoBackupFilesDir().toPath().resolve("qa-bound-unrelated.bin"),candidate);
            Files.setPosixFilePermissions(candidate,java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));
            assertEquals(route.spec.pin,BoundModelJob.hash(candidate));
            try{route.release(g);fail("same-byte replacement released");}
            catch(IOException expected){assertTrue(expected.getMessage(),expected.getMessage().contains("different candidate inode"));}
            assertArrayEquals(before,Files.readAllBytes(marker));
        }finally{Files.deleteIfExists(candidate);Files.move(tmp,candidate);}
        route.release(g);assertFalse(Files.exists(marker));denied(()->route.resume(g,Long.MAX_VALUE));denied(()->route.release(g));
        Log.i("BoundModelQA","RELEASE refused pin-identical replacement; exact original after closed writer admitted once");
    }
}
