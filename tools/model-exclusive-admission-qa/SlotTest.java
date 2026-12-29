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
    static final byte[] FULL={19,30};
    static final BoundModelJob.Spec SPEC=new BoundModelJob.Spec("slot-test.bin","slot-fixture",2,BoundModelJob.digest(FULL));
    static void verifiedRelease(ExclusiveTransferSlot slot,UUID g)throws IOException{
        try(var j=slot.open(g,SPEC)){Files.write(j.newPrefix(),new byte[]{19});j.pause(1,"\"slot\"");
            Files.write(j.newCandidate(),FULL);j.verified();}
        slot.release(g,SPEC);
    }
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
        UUID generation=slot.claim(SPEC,()->{});
        check(Files.isRegularFile(marker),"missing durable marker");
        byte[] saved=Files.readAllBytes(marker);
        held(()->reopened.legacy(count::incrementAndGet));
        held(()->reopened.claim(SPEC,()->{throw new AssertionError("read inventory through occupied slot");}));
        held(()->slot.release(UUID.randomUUID(),SPEC));
        try { reopened.release(generation,SPEC); throw new AssertionError("released without proof"); }
        catch(IOException expected) { check(Files.exists(marker),"unverified release removed marker"); }
        check(Arrays.equals(saved,Files.readAllBytes(marker)) && count.get()==1,"refusal changed persistent state");
        verifiedRelease(reopened,generation);
        slot.legacy(count::incrementAndGet);
        final var next=slot.claim(SPEC,()->{});
        check(!next.equals(generation),"generation reused");
        held(()->slot.release(generation,SPEC));
        verifiedRelease(slot,next);
        for(byte[] junk:new byte[][]{{}, {0,3,2}, new byte[65537]}) {
            Files.write(marker,junk);
            held(()->slot.legacy(count::incrementAndGet)); held(()->slot.claim(SPEC,()->{})); held(()->slot.release(next,SPEC));
            check(Arrays.equals(junk,Files.readAllBytes(marker)),"invalid marker removed");
            Files.delete(marker); // only fixture teardown, never recovery
        }
        Files.createSymbolicLink(marker,dir.resolve("absent-target"));
        held(()->slot.legacy(count::incrementAndGet)); held(()->slot.release(next,SPEC));
        check(Files.isSymbolicLink(marker),"dangling marker followed/removed"); Files.delete(marker);
        Files.createDirectory(marker);
        held(()->slot.legacy(count::incrementAndGet)); held(()->slot.release(next,SPEC)); Files.delete(marker);
        System.out.println("PASS: clean legacy; durable owner; second owner/legacy/stale release rejected; failed terminal proof retained; verified release; stale replay; 3 malformed markers, symlink and directory refused.");
        var pool=Executors.newFixedThreadPool(2);
        try {
            var sawEmpty=new CountDownLatch(1); var go=new CountDownLatch(1); var attempting=new CountDownLatch(1);
            var claim=pool.submit(()->slot.claim(SPEC,()->{sawEmpty.countDown();await(go);}));
            await(sawEmpty);
            var legacy=pool.submit(()->{attempting.countDown();held(()->reopened.legacy(()->{throw new AssertionError("overlap");}));return null;});
            await(attempting); go.countDown(); var won=claim.get(10,TimeUnit.SECONDS);legacy.get(10,TimeUnit.SECONDS);
            verifiedRelease(slot,won);
            var legacyInside=new CountDownLatch(1);var commit=new CountDownLatch(1);var claiming=new CountDownLatch(1);
            var journal=new AtomicBoolean();
            var writer=pool.submit(()->{slot.legacy(()->{legacyInside.countDown();await(commit);journal.set(true);});return null;});
            await(legacyInside);
            var other=pool.submit(()->{claiming.countDown();held(()->reopened.claim(SPEC,()->{
                if(journal.get()) throw new ExclusiveTransferSlot.Held("existing journal");
            }));return null;});
            await(claiming);commit.countDown();writer.get(10,TimeUnit.SECONDS);other.get(10,TimeUnit.SECONDS);
            check(!Files.exists(marker),"legacy winner allowed owned marker");
            System.out.println("PASS: both lock orderings, independent coordinator instances, no double admission.");
        } finally { pool.shutdownNow(); }
    }
    public static void main(String[] args) throws Exception { mainBody(Path.of(args[0])); }
}
