package com.studiosubtitle.ownedqa;

import android.app.DownloadManager;
import android.content.Context;
import android.database.Cursor;
import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.function.LongConsumer;

// Instrumentation-only. There is no dispatch from the app, lifecycle owner or catalog.
final class AndroidOwned {
    static final String LEGACY_PREFS="studio_model_downloads_v1";
    final Context ctx;
    final PrivateCheckpoint.Asset asset;
    AndroidOwned(Context ctx) throws IOException {
        this.ctx=ctx;
        asset=PrivateCheckpoint.Asset.parse("http://127.0.0.1:37372/model","24607",
            "6f9073902d18081233fe8745c5bb0ae12411ab08988e79dbdd74a4913ed49e1b");
    }
    Path directory() { return ctx.getNoBackupFilesDir().toPath().resolve("qa-owned-loopback"); }
    static final class Held extends IOException { Held(String why) { super(why); } }
    // Refuse *every* visible row (even terminal) and *every* journal entry (even PREPARING).
    // Read only, no model-directory access, recovery, adoption, cancellation or capacity credit.
    // The isolated emulator starts no concurrent production work. This is not a production
    // shared-admission protocol: another external writer could enter after either observation.
    void requireEmptyLegacy() throws IOException {
        try {
            if (!ctx.getSharedPreferences(LEGACY_PREFS,Context.MODE_PRIVATE).getAll().isEmpty())
                throw new Held("JOURNAL");
            DownloadManager dm=ctx.getSystemService(DownloadManager.class);
            if(dm==null) throw new Held("UNRESOLVED");
            try(Cursor c=dm.query(new DownloadManager.Query())) {
                if(c==null) throw new Held("UNRESOLVED");
                if(c.moveToFirst()) throw new Held("ANDROID_ROWS");
            }
        } catch(RuntimeException e) { throw new Held("UNRESOLVED"); }
    }
    final class Session implements AutoCloseable {
        final PrivateCheckpoint.Lease lease;
        final LiveCapture live;
        Session(PrivateCheckpoint.Lease lease,LiveCapture live) { this.lease=lease;this.live=live; }
        PrivateCheckpoint.Receipt pause() throws IOException { return live.pause(directory(),asset); }
        public void close() throws IOException { try { live.close(); } finally { lease.close(); } }
    }
    Session capture(LongConsumer progress) throws IOException {
        requireEmptyLegacy();
        Path d=directory();
        if(Files.notExists(d,LinkOption.NOFOLLOW_LINKS))
            Files.createDirectory(d,PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        var lease=new PrivateCheckpoint.Lease(d);
        try {
            requireEmptyLegacy();
            return new Session(lease,LiveCapture.start(d,asset,progress));
        } catch(IOException|RuntimeException|Error e) { lease.close(); throw e; }
    }
    PrivateCheckpoint.Receipt inspect() throws IOException {
        try(var lease=new PrivateCheckpoint.Lease(directory())) { return PrivateCheckpoint.read(directory(),asset); }
    }
    PrivateCheckpoint.Receipt resume() throws IOException {
        requireEmptyLegacy();
        try(var lease=new PrivateCheckpoint.Lease(directory())) {
            requireEmptyLegacy(); return PrivateCheckpoint.resume(directory(),asset);
        }
    }
}
