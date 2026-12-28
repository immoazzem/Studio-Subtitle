package com.studiosubtitle.ownedqa;

import android.app.DownloadManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Process;
import android.os.SystemClock;
import android.system.Os;
import android.util.Log;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.*;
import java.nio.file.*;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public final class OwnedPauseTest {
    static final String PIN = "6f9073902d18081233fe8745c5bb0ae12411ab08988e79dbdd74a4913ed49e1b";
    static final int PREFIX = 8193, TOTAL = 24607;
    Context ctx;
    AndroidOwned route;
    Path root;
    // The independent Python peer uses the original host fixture. No bytes are seeded on Android.
    byte[] original(int n) {
        byte[] b = new byte[n];
        for (int i=0; i<n; i++) b[i] = (byte)(73*i + 17*(i/4) + i/32 + 91);
        return b;
    }
    @Before public void setup() throws Exception {
        assertEquals("isolated-loopback", InstrumentationRegistry.getArguments().getString("ownedProof"));
        assertEquals(35, android.os.Build.VERSION.SDK_INT);
        ctx = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.studiosubtitle", ctx.getPackageName());
        route = new AndroidOwned(ctx);
        root = route.directory();
    }
    void marker(String name, String value) throws IOException {
        try (FileOutputStream f = new FileOutputStream(new File(ctx.getFilesDir(), "qa-owned-"+name))) {
            f.write(value.getBytes(java.nio.charset.StandardCharsets.US_ASCII)); f.getFD().sync();
        }
    }
    Path stage(PrivateCheckpoint.Receipt r) { return root.resolve(r.name()); }
    @Test public void pauseThenWaitForHostKill() throws Exception {
        CountDownLatch staged = new CountDownLatch(1);
        try (AndroidOwned.Session s = route.capture(n -> { if (n==PREFIX) staged.countDown(); })) {
            assertTrue("live initial GET did not write the controlled prefix", staged.await(12, TimeUnit.SECONDS));
            assertFalse("progress is not an acknowledged pause", Files.exists(root.resolve("receipt")));
            assertArrayEquals(original(PREFIX), Files.readAllBytes(s.live.stage));
            assertTrue(s.live.writerAlive());
            // Explicit command from a second thread. The origin has not offered another byte.
            PrivateCheckpoint.Receipt ack = s.pause();
            assertEquals("PAUSED 8193", ack.status());
            assertFalse("ack while the writer was still running", s.live.writerAlive());
            assertFalse("stage output was not closed", s.live.writerOpen());
            assertEquals("\"qa-version-A\"", ack.tag());
            assertEquals(0, Os.lstat(stage(ack).toString()).st_mode & 077);
            assertArrayEquals(original(PREFIX), Files.readAllBytes(stage(ack)));
            assertEquals(ack, PrivateCheckpoint.read(root, route.asset));
        }
        int pid = Process.myPid();
        marker("ack", Integer.toString(pid));
        Log.i("OwnedPauseQA", "ACK pid="+pid+" bytes="+PREFIX+" writerAlive=false writerOpen=false stage+receipt synced");
        // This phase never reports a JUnit pass. The independent host verifies the peer closed
        // and ACK+private bytes, then SIGKILLs only this exact still-live application PID.
        if (!new CountDownLatch(1).await(60, TimeUnit.SECONDS)) fail("host did not kill acknowledged process");
    }
    @Test public void inspectColdOffline() throws Exception {
        String old = new String(Files.readAllBytes(new File(ctx.getFilesDir(),"qa-owned-ack").toPath())).trim();
        assertNotEquals(old, Integer.toString(Process.myPid()));
        var r = route.inspect();
        assertEquals("PAUSED 8193", r.status());
        assertArrayEquals(original(PREFIX), Files.readAllBytes(stage(r)));
        Log.i("OwnedPauseQA","COLD pid="+Process.myPid()+" old="+old+" status="+r.status());
    }
    @Test public void staleResponseDoesNotAlterCheckpoint() throws Exception {
        var original = route.inspect();
        byte[] prefix = Files.readAllBytes(stage(original));
        byte[] before = Files.readAllBytes(root.resolve("receipt"));
        assertEquals("PAUSED 8193", original.status());
        try { route.resume(); fail("stale 206 accepted"); }
        catch (CheckpointGate.Refused expected) { assertEquals(CheckpointGate.Reason.VALIDATOR,expected.reason); }
        assertArrayEquals(before, Files.readAllBytes(root.resolve("receipt")));
        assertArrayEquals(prefix, Files.readAllBytes(stage(original)));
        assertEquals(original, route.inspect());
        Log.i("OwnedPauseQA","STALE 206 refused; unchanged receipt and "+prefix.length+" prefix bytes");
    }
    @Test public void explicitResumeVerifiesOriginal() throws Exception {
        var r = route.resume();
        assertEquals("VERIFIED 24607",r.status());
        assertEquals(PIN, PrivateCheckpoint.hash(stage(r)));
        assertArrayEquals(original(TOTAL), Files.readAllBytes(stage(r)));
        assertEquals(r,route.inspect());
        Log.i("OwnedPauseQA","VERIFIED pid="+Process.myPid()+" bytes="+r.offset()+" pin="+r.prefix());
    }
    @Test public void alreadyVerifiedMakesNoRequest() throws Exception {
        var r=route.inspect(); assertEquals("VERIFIED 24607",r.status());
        try { route.resume(); fail("verified job started again"); }
        catch (PrivateCheckpoint.Refused e) { assertEquals("ALREADY_COMPLETE",e.getMessage()); }
        assertArrayEquals(original(TOTAL),Files.readAllBytes(stage(r)));
    }
    interface Attempt { void run() throws Exception; }
    void blocked(String reason, Attempt a) throws Exception {
        try { a.run(); fail("app-owned route admitted while "+reason); }
        catch (AndroidOwned.Held expected) { assertEquals(reason,expected.getMessage()); }
    }
    @Test public void unresolvedPreparingPreventsNetworkAndIsNotAdopted() throws Exception {
        var saved=route.inspect(); assertEquals("PAUSED 8193",saved.status());
        SharedPreferences p=ctx.getSharedPreferences(AndroidOwned.LEGACY_PREFS,0);
        assertTrue(p.getAll().isEmpty());
        String key="whisper-turbo-q8.bin";
        assertTrue(p.edit().putLong(key,-2L).commit());
        try {
            blocked("JOURNAL", () -> route.resume());
            blocked("JOURNAL", () -> { try (var unused=route.capture(n -> {})) {} });
            assertEquals(-2L,p.getLong(key,0L));
            assertEquals(saved,route.inspect());
        } finally { assertTrue(p.edit().remove(key).commit()); } // only this fixture's one seeded key
        Log.i("OwnedPauseQA","PREPARING -2 kept; capture and explicit Resume both blocked");
    }
    private int status(DownloadManager dm,long id) {
        try (Cursor c=dm.query(new DownloadManager.Query().setFilterById(id))) {
            assertNotNull(c); assertTrue(c.moveToFirst());
            return c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS));
        }
    }
    @Test public void liveAndroidRowRefusesWithoutCancelling() throws Exception {
        DownloadManager dm=ctx.getSystemService(DownloadManager.class);
        assertTrue(ctx.getSharedPreferences(AndroidOwned.LEGACY_PREFS,0).getAll().isEmpty());
        var saved=route.inspect(); assertEquals("VERIFIED 24607",saved.status());
        long id=dm.enqueue(new DownloadManager.Request(Uri.parse("http://127.0.0.1:37373/legacy"))
            .setDestinationInExternalFilesDir(ctx,null,"qa-owned-neutral.bin"));
        marker("legacy",Long.toString(id)); // one independently controlled OS fixture, not a Studio transfer
        int seen=0;
        for(long end=SystemClock.elapsedRealtime()+60000; SystemClock.elapsedRealtime()<end;) {
            seen=status(dm,id);
            if(seen==DownloadManager.STATUS_RUNNING) break;
            assertNotEquals("OS fixture failed before admission check",DownloadManager.STATUS_FAILED,seen);
            SystemClock.sleep(80);
        }
        assertEquals(DownloadManager.STATUS_RUNNING,seen);
        blocked("ANDROID_ROWS",() -> { try (var unused=route.capture(n -> {})) {} });
        blocked("ANDROID_ROWS",() -> route.resume());
        assertEquals(DownloadManager.STATUS_RUNNING,status(dm,id));
        assertEquals(saved,route.inspect());
        Log.i("OwnedPauseQA","LEGACY id="+id+" still RUNNING after both refusals; no remove/migration");
    }
    @Test public void untouchedAndroidRowFinishes() throws Exception {
        long id=Long.parseLong(new String(Files.readAllBytes(new File(ctx.getFilesDir(),"qa-owned-legacy").toPath())));
        DownloadManager dm=ctx.getSystemService(DownloadManager.class);
        for(long end=SystemClock.elapsedRealtime()+60000;SystemClock.elapsedRealtime()<end;) {
            int s=status(dm,id); if(s==DownloadManager.STATUS_SUCCESSFUL) break;
            assertNotEquals(DownloadManager.STATUS_FAILED,s);
            SystemClock.sleep(100);
        }
        assertEquals(DownloadManager.STATUS_SUCCESSFUL,status(dm,id));
        byte[] expected=new byte[16384]; Arrays.fill(expected,(byte)'L');
        try (InputStream in=new android.os.ParcelFileDescriptor.AutoCloseInputStream(dm.openDownloadedFile(id))) {
            assertArrayEquals(expected,in.readNBytes(16385));
        }
        Log.i("OwnedPauseQA","LEGACY same id="+id+" SUCCESSFUL; 16384 original neutral bytes");
    }
}
