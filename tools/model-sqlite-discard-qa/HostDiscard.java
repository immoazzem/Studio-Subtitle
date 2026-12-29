package com.studiosubtitle;

import java.io.*;
import java.lang.reflect.*;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.*;

/** Host controls use the actual coordinator, leases, fsync and unlink state machine. Only the
 * Android lstat/SQLite adapter is substituted; they do not establish Android or SQLite behavior. */
final class HostDiscard {
    static final BoundModelJob.Spec SPEC=new BoundModelJob.Spec("qa-scale-original.bin","http://127.0.0.1:37375/scale",
        33554469,"7e39e7bc161be926590e8964169a5e78492e2c1f8878c20eec287cb3a1fff9ce");
    static final String RETRY="qa-explicit-retry.bin",PART="qa-candidate.bin",DB="chunks.sqlite",INTENT="qa-discard.intent";
    static int count;
    final Path root,input,dir,marker,other,installed;final ExclusiveTransferSlot slot;final UUID g;
    HostDiscard(Path root,Path input)throws Exception{
        this.root=root; this.input=input;Files.createDirectory(root);
        installed=root.resolve("unrelated-installed");Files.writeString(installed,"untouched");
        slot=new ExclusiveTransferSlot(root);g=slot.claim(SPEC,()->{});dir=BoundModelJob.location(root,g);
        marker=root.resolve("studio-model-owner-v1");UUID id=UUID.randomUUID();BoundModelJob.initialize(root,id);
        other=BoundModelJob.location(root,id).resolve("independent.sentinel");Files.writeString(other,"other");
        for(String n:List.of(RETRY,PART,DB)){
            Files.copy(input.resolve(n),dir.resolve(n));Files.setPosixFilePermissions(dir.resolve(n),PosixFilePermissions.fromString("rw-------"));
        }
    }
    interface Step {void run()throws Exception;}
    static void expect(Step s,String name)throws Exception{
        try{s.run();throw new AssertionError("accepted: "+name);}catch(IOException expected){}
    }
    static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    static void pass(String n){System.out.println("PASS " + (++count) + " "+n);}
    void command(UUID id,boolean resume,ExclusiveTransferSlot.Step interrupt)throws Exception{
        try{
            var m=ExclusiveTransferSlot.class.getDeclaredMethod("discardRetryFixture",UUID.class,boolean.class,ExclusiveTransferSlot.Step.class);
            m.invoke(slot,id,resume,interrupt);
        }catch(InvocationTargetException e){
            Throwable t=e.getCause();if(t instanceof Exception)throw (Exception)t;if(t instanceof Error)throw (Error)t;throw new AssertionError(t);
        }
    }
    void sameSentinels()throws Exception{
        check("untouched".equals(Files.readString(installed)) && "other".equals(Files.readString(other)),"sentinels changed");
    }
    static Set<String> names(Path p)throws Exception{
        try(var stream=Files.list(p)){return new HashSet<>(stream.map(q->q.getFileName().toString()).toList());}
    }
    void intact()throws Exception{
        check(names(dir).equals(Set.of("writer.lock",RETRY,PART,DB)),"discard changed names on refusal");
        check(Files.isRegularFile(marker),"lost active owner");sameSentinels();
    }
    static void edit(Path p)throws Exception{
        try(RandomAccessFile f=new RandomAccessFile(p.toFile(),"rw")){int b=f.read();check(b>=0,"empty mutation");f.seek(0);f.write(b^1);f.getFD().sync();}
    }
    void controls()throws Exception{
        byte[] ownerBytes=Files.readAllBytes(marker);
        expect(()->command(UUID.randomUUID(),false,null),"other owner");intact();pass("wrong owner refused before a write");
        expect(()->command(g,true,null),"missing intent");intact();pass("continuation without intent held");
        Path x=dir.resolve("unexpected");Files.createSymbolicLink(x,installed);
        expect(()->command(g,false,null),"extra symlink");check(!Files.exists(dir.resolve(INTENT)),"wrote intent");Files.delete(x);intact();pass("unexpected member held with target unchanged");
        Path db=dir.resolve(DB),backup=dir.resolveSibling("qa-swapped-out-db");
        Files.move(db,backup);Files.createSymbolicLink(db,installed);
        expect(()->command(g,false,null),"fixed-name symlink");check(Files.isSymbolicLink(db),"changed substituted DB");Files.delete(db);Files.move(backup,db);intact();pass("expected-name symlink refused");
        Files.createLink(backup,dir.resolve(RETRY));
        expect(()->command(g,false,null),"linked input");Files.delete(backup);intact();pass("external hardlink refused");
        edit(dir.resolve(RETRY));expect(()->command(g,false,null),"corrupt retry");intact();edit(dir.resolve(RETRY));pass("wrong retry bytes refused before any removal");
        byte[] correct=Files.readAllBytes(db);edit(db);expect(()->command(g,false,null),"unverified DB");intact();Files.write(db,correct);pass("invalid source held before any removal");
        try(BoundModelJob lease=slot.open(g,SPEC)){
            expect(()->command(g,false,null),"owned by live writer");intact();
        }pass("live writer lease blocked explicit discard");
        try{command(g,false,()->{throw new IOException("host kill-point control");});throw new AssertionError("hook not reached");}
        catch(IOException e){check(e.getMessage().contains("host kill-point control"),e.toString());}
        Set<String> mid=Set.of("writer.lock",INTENT,PART,DB);
        check(names(dir).equals(mid) && Arrays.equals(ownerBytes,Files.readAllBytes(marker)),"bad durable midpoint");
        expect(()->slot.legacy(()->{throw new AssertionError("admitted");}),"held");
        expect(()->slot.release(g,SPEC),"ordinary release");expect(()->command(g,false,null),"implicit resume");
        check(names(dir).equals(mid),"cold inspection mutated inventory");pass("durable midpoint blocks normal work and silent restart");
        Path intent=dir.resolve(INTENT);edit(intent);
        expect(()->command(g,true,null),"damaged intent");check(names(dir).equals(mid),"bad receipt removed data");edit(intent);pass("malformed committed intent refused");
        edit(db);expect(()->command(g,true,null),"changed late survivor");check(names(dir).equals(mid),"early survivor removed");edit(db);pass("later surviving data validated before earlier unlink");
        Files.move(dir.resolve(DB),backup);expect(()->command(g,true,null),"out of order");check(Files.exists(dir.resolve(PART)),"out-of-order deleted remaining file");Files.move(backup,db);pass("non-prefix deletion pattern refused");
        byte[] terminalEvidence=Files.readAllBytes(intent);command(g,true,null);
        check(!Files.exists(marker) && names(dir).equals(Set.of("writer.lock",INTENT)) && Arrays.equals(terminalEvidence,Files.readAllBytes(intent)),"incomplete settlement");
        sameSentinels();pass("explicit continuation removed private payloads then exact marker only");
        command(g,true,null);check(!Files.exists(marker) && names(dir).equals(Set.of("writer.lock",INTENT)),"nonidempotent");pass("repeat completed old owner is a no-op");
        UUID next=slot.claim(SPEC,()->{});byte[] current=Files.readAllBytes(marker);
        expect(()->command(g,true,null),"stale request with another owner");check(!next.equals(g) && Arrays.equals(current,Files.readAllBytes(marker)),"released new owner");
        sameSentinels();pass("stale explicit command cannot release a newer owner");
    }
    void staging()throws Exception{
        Path stage=dir.resolve(INTENT+".new");byte[] ownerBytes=Files.readAllBytes(marker);
        Files.createFile(stage,PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        byte[] bad={(byte)0xff};Files.write(stage,bad);
        expect(()->command(g,true,null),"malformed staging prefix");check(Arrays.equals(bad,Files.readAllBytes(stage)) &&
            names(dir).equals(Set.of("writer.lock",RETRY,PART,DB,INTENT+".new")) && Arrays.equals(ownerBytes,Files.readAllBytes(marker)),"malformed staging changed data");
        pass("malformed staging cannot authorize cleanup");
        // A valid byte prefix of the canonical QA record, as after a pre-rename process loss.
        try(RandomAccessFile f=new RandomAccessFile(stage.toFile(),"rw")){f.setLength(0);f.writeInt(0x51414431);f.getFD().sync();}
        expect(()->command(g,false,null),"automatic recovery of staged command");
        check(Files.size(stage)==4 && Files.exists(dir.resolve(RETRY)) && !Files.exists(dir.resolve(INTENT)),"staging auto-cleaned");
        pass("only explicit continuation can finish a staged intent");
        command(g,true,null);check(!Files.exists(marker) && names(dir).equals(Set.of("writer.lock",INTENT)),"failed staged settlement");
        sameSentinels();pass("valid torn staging can be explicitly re-derived with source intact");
    }
    public static void main(String[] args)throws Exception{
        Path temp=Path.of(args[0]),input=Path.of(args[1]);HostDiscard f=new HostDiscard(temp.resolve("first"),input);
        if(args[2].equals("before")){
            expect(()->f.slot.release(f.g,SPEC),"legacy release");f.intact();
            check(!Files.exists(f.marker) && !Files.exists(f.dir.resolve(RETRY)),"predecessor did not settle the interrupted retry");
        }else{
            f.controls();new HostDiscard(temp.resolve("second"),input).staging();System.out.println("HOST DISCARD: "+count+" actual-filesystem/lock controls passed (Android/SQLite supplied by separate emulator).");
        }
    }
}
