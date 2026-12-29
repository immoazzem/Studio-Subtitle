package com.studiosubtitle;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Arrays;
import java.util.UUID;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.*;

/** An admission mutex, not a live-transfer or storage-space reservation.
 * The permanent lock inode is never removed. Each claim has one generated identity;
 * absence is the only open state. A torn/unknown marker stays closed, without a timer.
 * Callbacks must run on a worker, not reenter the coordinator or start a writer later. */
public final class ExclusiveTransferSlot {
    interface Step { void run() throws IOException; }
    private interface Operation<T> { T run() throws IOException; }
    static final class Held extends IOException { Held(String message) { super(message); } }
    private static final Object PROCESS = new Object(); // Java overlapping FileLocks do not queue threads
    private final Path root, lock, marker;
    ExclusiveTransferSlot(Path noBackup) {
        root=noBackup; lock=root.resolve("studio-model-admission-v1.lock"); marker=root.resolve("studio-model-owner-v1");
    }
    static BasicFileAttributes attributes(Path p) throws IOException {
        try { return Files.readAttributes(p,BasicFileAttributes.class,NOFOLLOW_LINKS); }
        catch(NoSuchFileException absent) { return null; } // unreadable/unknown is never absence
    }
    private static Held unresolved() { return new Held("Studio could not confirm the model download slot. No new download was started."); }
    private static Held occupied() { return new Held("Another model transfer holds the download slot. No new download was started."); }
    private <T> T locked(Operation<T> operation) throws IOException {
        synchronized(PROCESS) {
            final FileChannel channel;
            try {
                var dir=attributes(root); var before=attributes(lock);
                if(dir==null || !dir.isDirectory() || (before!=null && !before.isRegularFile())) throw unresolved();
                channel=FileChannel.open(lock,CREATE,WRITE,NOFOLLOW_LINKS);
            } catch(IOException|RuntimeException e) { throw unresolved(); }
            try(FileChannel resource=channel) {
                final FileLock lease;
                try { lease=resource.lock(); } catch(IOException|RuntimeException e) { throw unresolved(); }
                try(FileLock ignored=lease) { return operation.run(); }
            }
        }
    }
    private void requireVacant() throws Held {
        try { if(attributes(marker)==null) return; }
        catch(IOException|RuntimeException e) { throw unresolved(); }
        throw occupied(); // no content is parsed or "repaired", even an empty file or dangling link
    }
    private void syncDirectory() throws IOException {
        try(FileChannel directory=FileChannel.open(root,READ,NOFOLLOW_LINKS)) { directory.force(true); }
    }
    void legacy(Step preparingAndEnqueue) throws IOException {
        locked(()->{ requireVacant(); preparingAndEnqueue.run(); return null; });
    }
    private static byte[] bytes(UUID generation, BoundModelJob.Spec model) {
        return ("STUDIO_MODEL_OWNER 2\n"+model.identity(generation)+"\n").getBytes(StandardCharsets.US_ASCII);
    }
    private void requireExact(UUID generation, BoundModelJob.Spec model) throws IOException {
        var a=attributes(marker);
        byte[] expected=bytes(generation,model);
        if(a==null || !a.isRegularFile() || a.size()!=expected.length) throw occupied();
        var data=ByteBuffer.allocate(expected.length);
        try(FileChannel c=FileChannel.open(marker,READ,NOFOLLOW_LINKS)) {
            while(data.hasRemaining()) if(c.read(data)<=0) throw occupied();
            if(c.size()!=expected.length || !Arrays.equals(data.array(),expected)) throw occupied();
        }
    }
    UUID claim(BoundModelJob.Spec model, Step requireNoLegacy) throws IOException {
        return locked(()->{
            requireVacant(); requireNoLegacy.run();
            UUID generation=UUID.randomUUID();
            // Create the blocker before any future owner's I/O. On any write failure, leave
            // the marker exactly as found: no auto-unlink of possibly acknowledged work.
            var data=ByteBuffer.wrap(bytes(generation,model));
            try(FileChannel c=FileChannel.open(marker,CREATE_NEW,WRITE,NOFOLLOW_LINKS)) {
                while(data.hasRemaining()) c.write(data);
                c.force(true);
            }
            syncDirectory(); requireExact(generation,model);
            BoundModelJob.initialize(root,generation);
            return generation;
        });
    }
    /** Lock order: admission mutex then a nonblocking permanent per-generation writer lock.
     * A stale instance cannot begin I/O after another owner releases this exact marker. */
    BoundModelJob open(UUID generation, BoundModelJob.Spec model) throws IOException {
        return locked(()->{requireExact(generation,model);return new BoundModelJob(root,generation,model);});
    }
    /** Synchronous work inside the existing admission fence and exact generation lease.
     * Has no release, bypass, or marker-mutating behavior of its own. The ordinary
     * public model routes do not use it. Lock order is identical to open/release. */
    interface OwnedStep { void run(BoundModelJob job) throws IOException; }
    void withOwnedWriter(UUID generation, BoundModelJob.Spec model, OwnedStep operation) throws IOException {
        locked(()->{
            requireExact(generation,model);
            try(BoundModelJob job=new BoundModelJob(root,generation,model)){operation.run(job);}
            return null;
        });
    }
    /** No caller-supplied verifier/file/terminal flag. Release reopens the exact, closed
     * generation and verifies its durable receipt, held prefix and pinned candidate inodes. */
    void release(UUID generation, BoundModelJob.Spec model) throws IOException {
        locked(()->{
            requireExact(generation,model);
            try(BoundModelJob job=new BoundModelJob(root,generation,model)){
                job.terminal();requireExact(generation,model);Files.delete(marker);syncDirectory();requireVacant();
            }
            return null;
        });
    }
}
