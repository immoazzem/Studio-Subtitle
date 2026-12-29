package com.studiosubtitle;

import android.content.Context;
import android.os.Process;
import android.util.Log;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.*;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.*;

/** Disposable instrumentation only. No catalog model or install path is a destination. */
@RunWith(AndroidJUnit4.class)
public class ScaleJourney {
    Context ctx; StudioModelAdmission co; Path root,owner,marker,sentinel,installed;
    static final byte[] ORIGINAL="unrelated installed fixture\n".getBytes(StandardCharsets.US_ASCII);
    @Before public void setup() throws Exception {
        assertEquals("loopback",InstrumentationRegistry.getArguments().getString("modelFixture"));
        ctx=InstrumentationRegistry.getInstrumentation().getTargetContext();
        File models=new StudioStore(ctx).getModels(); co=new StudioModelAdmission(ctx,models);
        root=ctx.getNoBackupFilesDir().toPath();owner=ctx.getFilesDir().toPath().resolve("scale-owner");
        marker=root.resolve("studio-model-owner-v1");
        sentinel=ctx.getFilesDir().toPath().resolve("qa-installed.bin");installed=models.toPath().resolve(ScaleSeed.SPEC.name);
    }
    interface Op {void run() throws Exception;}
    static void refused(Op op)throws Exception{
        try{op.run();fail("accepted unqualified work");}catch(IOException expected){}
    }
    UUID owner()throws IOException{return UUID.fromString(new String(Files.readAllBytes(owner),StandardCharsets.US_ASCII));}
    Path dir(UUID g){return BoundModelJob.location(root,g);}
    void assertInstalled()throws IOException{
        assertArrayEquals(ORIGINAL,Files.readAllBytes(sentinel));assertArrayEquals(ORIGINAL,Files.readAllBytes(installed));
    }
    // Explicit fixture provisioning only, on an empty disposable emulator app data directory.
    @Test public void seedAndVerify()throws Exception{
        Files.write(sentinel,ORIGINAL,CREATE_NEW,WRITE);Files.write(installed,ORIGINAL,CREATE_NEW,WRITE);
        UUID g=co.acquireOwned(ScaleSeed.SPEC);Files.write(owner,g.toString().getBytes(StandardCharsets.US_ASCII),CREATE_NEW,WRITE);
        assertTrue(Files.isRegularFile(marker,NOFOLLOW_LINKS));
        ScaleSeed.populate(co,g);
        try(var job=co.open(g,ScaleSeed.SPEC)){
            assertEquals(ScaleSeed.PREFIX,ScaleChunks.closed(job,g,ScaleSeed.SPEC,true).count);
        }
        assertFalse(Files.exists(dir(g).resolve(ScaleFile.NAME),NOFOLLOW_LINKS));
        assertInstalled();Log.i("SqlScaleQA","SEALED generation="+g+" bytes="+ScaleSeed.SPEC.total+" pin="+ScaleSeed.SPEC.pin);
    }
    @Test public void materializeAndReadBack()throws Exception{
        UUID g=owner();Path candidate=dir(g).resolve(ScaleFile.NAME);
        byte[] markerBefore=Files.readAllBytes(marker);assertFalse(Files.exists(candidate,NOFOLLOW_LINKS));
        // The negative control does the predecessor's terminal DB verification alone.
        // Same generation, same file assertion, no dummy pre-created candidate.
        if("yes".equals(InstrumentationRegistry.getArguments().getString("scaleBaseline"))){
            try(var j=co.open(g,ScaleSeed.SPEC)){ScaleChunks.closed(j,g,ScaleSeed.SPEC,true);}
        } else {
            try{ScaleFile.materialize(co,g,ScaleChunks.NEED-1,null);fail("short budget admitted");}
            catch(ScaleChunks.Space expected){assertEquals(ScaleChunks.NEED,expected.need);}
            refused(()->ScaleFile.materialize(co,UUID.randomUUID(),Long.MAX_VALUE,null));
            assertFalse(Files.exists(candidate,NOFOLLOW_LINKS));assertArrayEquals(markerBefore,Files.readAllBytes(marker));
            ScaleFile.materialize(co,g,ScaleChunks.NEED,null);
        }
        assertTrue("no separate candidate",Files.isRegularFile(candidate,NOFOLLOW_LINKS));
        assertEquals(ScaleSeed.SPEC.total,Files.size(candidate));assertEquals(ScaleSeed.SPEC.pin,BoundModelJob.hash(candidate));
        assertArrayEquals(markerBefore,Files.readAllBytes(marker));assertInstalled();
        Log.i("SqlScaleQA","COPIED pinned readback bytes="+Files.size(candidate)+" pin="+BoundModelJob.hash(candidate));
    }
    @Test public void copyUntilExternalKill()throws Exception{
        UUID g=owner();ScaleFile.materialize(co,g,ScaleChunks.NEED,n->{
            if(n!=ScaleSeed.PREFIX)return;
            assertEquals(ScaleSeed.PREFIX,Files.size(dir(g).resolve(ScaleFile.NAME)));assertInstalled();
            Path ack=ctx.getFilesDir().toPath().resolve("scale-kill");
            try(FileOutputStream fd=new FileOutputStream(ack.toFile())){
                fd.write((Process.myPid()+" "+g+" "+n).getBytes(StandardCharsets.US_ASCII));fd.getFD().sync();}
            Log.i("SqlScaleQA","KILL-BARRIER forced partial output="+n+" sealed DB still held pid="+Process.myPid());
            try{new CountDownLatch(1).await(150,TimeUnit.SECONDS);}
            catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException("join interrupted",e);}
            throw new AssertionError("external controller did not kill in materialization");
        });
        fail("uninterrupted copy did not exercise the external kill");
    }
    @Test public void heldAndUntouched()throws Exception{
        UUID g=owner();Path candidate=dir(g).resolve(ScaleFile.NAME);
        byte[] before=Files.readAllBytes(marker);long length=Files.size(candidate);
        assertTrue(length==ScaleSeed.SPEC.total || length==ScaleSeed.PREFIX);
        String hash=BoundModelJob.hash(candidate);
        try{ScaleFile.materialize(co,g,Long.MAX_VALUE,null);fail("adopted or replaced existing candidate");}
        catch(ScaleChunks.Reject e){assertEquals("unknown or unsettled entry",e.getMessage());}
        refused(()->co.release(g,ScaleSeed.SPEC));
        refused(()->co.legacy(()->{throw new AssertionError("ordinary transfer admitted");}));
        assertEquals(length,Files.size(candidate));assertEquals(hash,BoundModelJob.hash(candidate));
        assertArrayEquals(before,Files.readAllBytes(marker));assertInstalled();
        ResourceMeter.sample(dir(g),"cold-held");Log.i("SqlScaleQA","HELD candidate bytes="+length+" no release or overwrite");
    }
}
