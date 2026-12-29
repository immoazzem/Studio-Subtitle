package com.studiosubtitle;

import java.io.IOException;
import java.nio.file.*;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

// Exercises the same file/locking code that runs in Studio, without Android or mock files.
public class SlotTest {
    static void check(boolean v,String why) { if(!v) throw new AssertionError(why); }
    static void held(ExclusiveTransferSlot.Step step) throws Exception {
        try { step.run(); throw new AssertionError("an unresolved owner was admitted"); }
        catch(ExclusiveTransferSlot.Held expected) {}
    }
    static void badProof() throws IOException { throw new IOException("not verified"); }
    static void await(CountDownLatch x) throws IOException {
        try { if(!x.await(10,TimeUnit.SECONDS)) throw new IOException("barrier timed out"); }
        catch(InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException(e); }
    }
    static void mainBody(Path dir) throws Exception {
        var slot=new ExclusiveTransferSlot(dir);
        var reopened=new ExclusiveTransferSlot(dir);
        Path marker=dir.resolve("studio-model-owner-v1");
        var count=new AtomicInteger();
        slot.legacy(count::incrementAndGet);
        check(count.get()==1,"normal empty state changed");
        UUID generation=slot.claim(()->{});
        check(Files.isRegularFile(marker),"missing durable marker");
        byte[] saved=Files.readAllBytes(marker);
        held(()->reopened.legacy(count::incrementAndGet));
        held(()->reopened.claim(()->{throw new AssertionError("read inventory through occupied slot");}));
        held(()->slot.release(UUID.randomUUID(),()->{throw new AssertionError("verified a stale generation");}));
        try { reopened.release(generation,SlotTest::badProof); throw new AssertionError("released without proof"); }
        catch(IOException expected) { check("not verified".equals(expected.getMessage()),"wrong proof failure"); }
        check(Arrays.equals(saved,Files.readAllBytes(marker)) && count.get()==1,"refusal changed persistent state");
        reopened.release(generation,()->{});
        slot.legacy(count::incrementAndGet);
        final var next=slot.claim(()->{});
        check(!next.equals(generation),"generation reused");
        held(()->slot.release(generation,()->{}));
        slot.release(next,()->{});
        for(byte[] junk:new byte[][]{{}, {0,3,2}, new byte[65537]}) {
            Files.write(marker,junk);
            held(()->slot.legacy(count::incrementAndGet)); held(()->slot.claim(()->{})); held(()->slot.release(next,()->{}));
            check(Arrays.equals(junk,Files.readAllBytes(marker)),"invalid marker removed");
            Files.delete(marker); // only fixture teardown, never recovery
        }
        Files.createSymbolicLink(marker,dir.resolve("absent-target"));
        held(()->slot.legacy(count::incrementAndGet)); held(()->slot.release(next,()->{}));
        check(Files.isSymbolicLink(marker),"dangling marker followed/removed"); Files.delete(marker);
        Files.createDirectory(marker);
        held(()->slot.legacy(count::incrementAndGet)); held(()->slot.release(next,()->{})); Files.delete(marker);
        System.out.println("PASS: clean legacy; durable owner; second owner/legacy/stale release rejected; failed terminal proof retained; verified release; stale replay; 3 malformed markers, symlink and directory refused.");
        var pool=Executors.newFixedThreadPool(2);
        try {
            var sawEmpty=new CountDownLatch(1); var go=new CountDownLatch(1); var attempting=new CountDownLatch(1);
            var claim=pool.submit(()->slot.claim(()->{sawEmpty.countDown();await(go);}));
            await(sawEmpty);
            var legacy=pool.submit(()->{attempting.countDown();held(()->reopened.legacy(()->{throw new AssertionError("overlap");}));return null;});
            await(attempting); go.countDown(); var won=claim.get(10,TimeUnit.SECONDS);legacy.get(10,TimeUnit.SECONDS);
            slot.release(won,()->{});
            var legacyInside=new CountDownLatch(1);var commit=new CountDownLatch(1);var claiming=new CountDownLatch(1);
            var journal=new AtomicBoolean();
            var writer=pool.submit(()->{slot.legacy(()->{legacyInside.countDown();await(commit);journal.set(true);});return null;});
            await(legacyInside);
            var other=pool.submit(()->{claiming.countDown();held(()->reopened.claim(()->{
                if(journal.get()) throw new ExclusiveTransferSlot.Held("existing journal");
            }));return null;});
            await(claiming);commit.countDown();writer.get(10,TimeUnit.SECONDS);other.get(10,TimeUnit.SECONDS);
            check(!Files.exists(marker),"legacy winner allowed owned marker");
            System.out.println("PASS: both lock orderings, independent coordinator instances, no double admission.");
        } finally { pool.shutdownNow(); }
    }
    public static void main(String[] args) throws Exception { mainBody(Path.of(args[0])); }
}
