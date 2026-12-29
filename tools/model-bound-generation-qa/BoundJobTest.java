package com.studiosubtitle;
import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import static java.nio.file.StandardOpenOption.*;
public final class BoundJobTest {
    static void ok(boolean v) { if(!v)throw new AssertionError(); }
    interface Op{void go()throws Exception;}
    static void no(Op op)throws Exception{try{op.go();}catch(IOException expected){return;}throw new AssertionError("admitted unverified work");}
    public static void main(String[] args)throws Exception{
        Path root=Paths.get(args[0]); byte[] full={11,22,33,44},part={11,22};
        var s=new BoundModelJob.Spec("neutral.bin","fixture-A",4,BoundModelJob.digest(full));
        var wrong=new BoundModelJob.Spec("other.bin","fixture-A",4,s.pin);
        var slot=new ExclusiveTransferSlot(root); UUID g=slot.claim(s,()->{});
        var marker=root.resolve("studio-model-owner-v1");byte[] before=Files.readAllBytes(marker);
        Files.write(root.resolve("unrelated.bin"),full); // exact same bytes, not this transfer
        no(()->slot.release(g,s)); no(()->slot.open(UUID.randomUUID(),s)); no(()->slot.open(g,wrong));
        no(()->slot.open(g,new BoundModelJob.Spec(s.name,"fixture-B",s.total,s.pin)));
        ok(Arrays.equals(before,Files.readAllBytes(marker)));
        Path dir,prefix,candidate;
        try(var j=slot.open(g,s)){
            dir=j.dir; no(()->slot.release(g,s)); prefix=j.newPrefix(); Files.write(prefix,part);
            j.pause(2,"\"test\""); no(()->slot.release(g,s));
        }
        no(()->slot.release(g,s)); no(()->slot.legacy(()->{throw new AssertionError("legacy overlapped");}));
        try(var j=slot.open(g,s)){
            var r=j.paused();ok(r.count==2);candidate=j.newCandidate();
            Files.write(candidate,new byte[]{11,22,33,99});no(j::verified);
            j.rejectCandidate();ok(Arrays.equals(part,Files.readAllBytes(prefix)));
            j.newCandidate();Files.write(candidate,full);j.verified();
            no(()->slot.release(g,s)); // even a verified job with a live lease cannot release
        }
        // A pin and correct length at the expected path aren't a writer/candidate identity.
        Path keep=root.resolve("temporary-test-keep");Files.move(candidate,keep);Files.copy(root.resolve("unrelated.bin"),candidate);
        Files.setPosixFilePermissions(candidate,java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));
        try{slot.release(g,s);throw new AssertionError("replaced inode released");}
        catch(IOException expected){ok(expected.getMessage().contains("different candidate inode"));}
        Files.delete(candidate);Files.move(keep,candidate);
        ok(Arrays.equals(before,Files.readAllBytes(marker)));
        // Swap two generation receipts with valid checksums for the same pinned representation.
        byte[] oldReceipt=Files.readAllBytes(dir.resolve("receipt"));slot.release(g,s);
        int[] calls={0};slot.legacy(()->calls[0]++);ok(calls[0]==1);
        var next=slot.claim(s,()->{});no(()->slot.release(g,s));Path newDir;
        try(var j=slot.open(next,s)){newDir=j.dir;Files.write(j.newPrefix(),part);j.pause(2,"\"test\"");
            Files.write(j.newCandidate(),full);j.verified();}
        byte[] good=Files.readAllBytes(newDir.resolve("receipt"));
        Files.write(newDir.resolve("receipt"),oldReceipt);no(()->slot.release(next,s));
        Files.write(newDir.resolve("receipt"),good);slot.release(next,s);ok(Files.notExists(marker));
        var mismatch=slot.claim(s,()->{});try(var j=slot.open(mismatch,s)){
            Files.write(j.newPrefix(),new byte[]{99,11});j.pause(2,"\"test\"");Files.write(j.newCandidate(),full);no(j::verified);
        }no(()->slot.release(mismatch,s));
        System.out.println("PASS real files: decoy and empty; wrong owner/model; BUSY live and terminal; PAUSED; bad candidate; same-byte inode substitution; previous generation and receipt replay; exact verified release and new legacy admission.");
    }
}
