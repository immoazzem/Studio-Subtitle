package com.studiosubtitle;

import android.os.Process;
import android.util.Log;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.UUID;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Disposable test entry points. The first copy and SIGKILL are external, not simulated. */
@RunWith(AndroidJUnit4.class)
public class InterruptedJourney extends ScaleJourney {
    static final String PART="1e6db8b80f4a476c50322ae441cdec5555820e110ca2417bd23d2058cf91cfa8";
    static final String RETRY="qa-explicit-retry.bin";
    private void assertColdAndPartial(UUID g)throws Exception {
        String[] ack=new String(Files.readAllBytes(ctx.getFilesDir().toPath().resolve("scale-kill")),StandardCharsets.US_ASCII).split(" ");
        assertEquals(3,ack.length);assertNotEquals(Integer.parseInt(ack[0]),Process.myPid());
        assertEquals(g.toString(),ack[1]);assertEquals("8388608",ack[2]);
        Path p=dir(g).resolve(ScaleFile.NAME);
        assertTrue(Files.isRegularFile(p,NOFOLLOW_LINKS));assertEquals(ScaleSeed.PREFIX,Files.size(p));assertEquals(PART,BoundModelJob.hash(p));
        assertInstalled();
    }
    @Test public void coldHoldsUnpublishedPrefix()throws Exception {
        UUID g=owner();assertColdAndPartial(g);
        assertFalse(Files.exists(dir(g).resolve(RETRY),NOFOLLOW_LINKS));
        super.heldAndUntouched();assertColdAndPartial(g);
        Log.i("SqlScaleQA","COLD-INTERRUPTION owner="+g+" new_pid="+Process.myPid()+" installed_unchanged=true");
    }
    @Test public void explicitRetryPreservesInterruptedCandidate()throws Exception {
        UUID g=owner();assertColdAndPartial(g);byte[] before=Files.readAllBytes(marker);
        Path retry=dir(g).resolve(RETRY);assertFalse(Files.exists(retry,NOFOLLOW_LINKS));
        if("yes".equals(InstrumentationRegistry.getArguments().getString("scaleBaseline"))){
            // The actual earlier primitive refuses the unsettled file. Exercise the same final assertion.
            refused(()->ScaleFile.materialize(co,g,Long.MAX_VALUE,null));
        } else {
            refused(()->RetryFile.copy(co,UUID.randomUUID(),Long.MAX_VALUE));
            try{RetryFile.copy(co,g,RetryFile.NEED-1);fail("short retry allowance admitted");}
            catch(RetryFile.Budget expected){}
            assertFalse(Files.exists(retry,NOFOLLOW_LINKS));assertColdAndPartial(g);
            RetryFile.copy(co,g,RetryFile.NEED);
        }
        assertTrue("no distinct retry candidate",Files.isRegularFile(retry,NOFOLLOW_LINKS));
        assertEquals(ScaleSeed.SPEC.total,Files.size(retry));assertEquals(ScaleSeed.SPEC.pin,BoundModelJob.hash(retry));
        assertArrayEquals(before,Files.readAllBytes(marker));assertColdAndPartial(g);
        Log.i("SqlScaleQA","EXPLICIT-RETRY sealed_db_to_new_private_file="+Files.size(retry)+" pin="+BoundModelJob.hash(retry)+" retained_partial="+ScaleSeed.PREFIX+" owner="+g);
    }
    @Test public void laterColdStillHoldsBoth()throws Exception {
        UUID g=owner();byte[] before=Files.readAllBytes(marker);assertColdAndPartial(g);
        Path retry=dir(g).resolve(RETRY);
        assertEquals(ScaleSeed.SPEC.pin,BoundModelJob.hash(retry));
        refused(()->RetryFile.copy(co,g,Long.MAX_VALUE));
        refused(()->co.release(g,ScaleSeed.SPEC));
        refused(()->co.legacy(()->{throw new AssertionError("ordinary transfer admitted");}));
        assertArrayEquals(before,Files.readAllBytes(marker));assertColdAndPartial(g);
        assertEquals(ScaleSeed.SPEC.total,Files.size(retry));assertEquals(ScaleSeed.SPEC.pin,BoundModelJob.hash(retry));
        Log.i("SqlScaleQA","RETRY-HELD owner="+g+" new_pid="+Process.myPid()+" no_release_or_install=true");
    }
}
