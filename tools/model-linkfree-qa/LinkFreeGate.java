package com.studiosubtitle;

import java.io.*;
import java.nio.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.*;
import static java.nio.file.StandardOpenOption.*;

/** Standalone test-only synthetic slot. Only cooperating writers under the real
 * owner/admission lock. An xattr is not a defense from a hostile same-UID writer
 * which copies the tag AND arranges reuse of the exact inode. No power-loss claim. */
final class LinkFreeGate {
    static final String TARGET="old-target.bin", STAGE="candidate.bin", RECEIPT="binding.receipt",
        ARCHIVE="owner-settled", DIR="publication", MARKER="studio-model-owner-v1", ATTR="studio.qa.inode.v1";
    static final byte[] OLD=new byte[24607], BODY=new byte[24607];
    static final String BODY_PIN="6f9073902d18081233fe8745c5bb0ae12411ab08988e79dbdd74a4913ed49e1b",
        OLD_PIN="ed3bab97db97d2cbb6d4df91b9e30980de213d3bf9ea893b177deeca69e20532";
    static {
        Arrays.fill(OLD,(byte)'O');
        for(int i=0;i<BODY.length;i++)BODY[i]=(byte)(73*i+17*(i/4)+i/32+91);
    }
    static final BoundModelJob.Spec SPEC=new BoundModelJob.Spec("qa-linkfree-synthetic.bin",
        "synthetic-xattr-local-v1",BODY.length,BODY_PIN);
    interface Meta {
        long[] identity(Path p)throws IOException; // regular private pathname, [dev,ino,nlink]
        byte[] tag(Path p)throws IOException; // missing/unsupported is refusal, never invent tag
        void createTag(Path p,byte[] tag)throws IOException; // create-only, never replace
    }
    interface Barrier {void at(String phase)throws IOException;}
    private final Path root,slot,owner,archive,receipt,target,stage;
    private final Meta meta;
    private static final SecureRandom RANDOM=new SecureRandom();
    private static final int RECEIPT_BYTES=4+16+2*(16+32)+32;
    private static final int MAGIC=0x58514731;
    private static final class Binding {
        final long dev,ino; final byte[] tag;
        Binding(long dev,long ino,byte[] tag){this.dev=dev;this.ino=ino;this.tag=tag;}
        void write(ByteBuffer b){b.putLong(dev).putLong(ino).put(tag);}
        static Binding read(ByteBuffer b){long dev=b.getLong(),ino=b.getLong();byte[] t=new byte[32];b.get(t);return new Binding(dev,ino,t);}
        boolean same(Binding other){return dev==other.dev && ino==other.ino && MessageDigest.isEqual(tag,other.tag);}
    }
    private static final class Journal {
        final Binding old,next; Journal(Binding old,Binding next){this.old=old;this.next=next;}
    }
    LinkFreeGate(Path root, Meta meta){
        this.root=root;this.meta=meta;slot=root.resolve(DIR);owner=root.resolve(MARKER);
        archive=slot.resolve(ARCHIVE);receipt=slot.resolve(RECEIPT);target=slot.resolve(TARGET);stage=slot.resolve(STAGE);
    }
    static void need(boolean b,String why)throws IOException{if(!b)throw new IOException("Link-free fixture held: "+why);}
    private static boolean exists(Path p)throws IOException{return ExclusiveTransferSlot.attributes(p)!=null;}
    private static void directory(Path p)throws IOException{var a=ExclusiveTransferSlot.attributes(p);need(a!=null&&a.isDirectory(),"unknown directory");}
    private static void force(Path file)throws IOException{try(FileChannel c=FileChannel.open(file,WRITE,NOFOLLOW_LINKS)){c.force(true);}}
    private static void newFile(Path file,byte[] bytes)throws IOException{
        try(FileChannel c=FileChannel.open(file,Set.of(CREATE_NEW,WRITE,NOFOLLOW_LINKS),
                java.nio.file.attribute.PosixFilePermissions.asFileAttribute(java.nio.file.attribute.PosixFilePermissions.fromString("rw-------")))){
            ByteBuffer b=ByteBuffer.wrap(bytes);while(b.hasRemaining())need(c.write(b)>0,"short write");c.force(true);
        }
    }
    static byte[] read(Path p,int expected)throws IOException{
        var a=ExclusiveTransferSlot.attributes(p);
        need(a!=null&&a.isRegularFile()&&a.size()==expected,"wrong extent/type");
        ByteBuffer buf=ByteBuffer.allocate(expected);
        try(FileChannel c=FileChannel.open(p,READ,NOFOLLOW_LINKS)){
            while(buf.hasRemaining())need(c.read(buf)>0,"short read");
            need(c.size()==expected&&c.read(ByteBuffer.allocate(1))==-1,"extra byte");
        }
        return buf.array();
    }
    private long[] identity(Path p)throws IOException{
        var a=ExclusiveTransferSlot.attributes(p);
        need(a!=null&&a.isRegularFile(),"nonregular file");
        long[] id=meta.identity(p);
        need(id!=null&&id.length==3&&id[1]>0&&id[2]==1,"not single exact inode");
        return id;
    }
    private Binding binding(Path p,String pin,int length)throws IOException{
        long[] before=identity(p);
        byte[] tag=meta.tag(p);
        need(tag!=null&&tag.length==32,"missing/malformed tag");
        need(BoundModelJob.digest(read(p,length)).equals(pin),"wrong bytes");
        need(Arrays.equals(before,identity(p))&&MessageDigest.isEqual(tag,meta.tag(p)),"identity changed across read");
        return new Binding(before[0],before[1],tag.clone());
    }
    private Binding create(Path p,byte[] bytes,String pin)throws IOException{
        newFile(p,bytes);long[] id=identity(p);byte[] nonce=new byte[32];RANDOM.nextBytes(nonce);
        // Set exactly one freshly generated nonce on this CREATE_NEW file; no retagging.
        meta.createTag(p,nonce);force(p);
        Binding b=binding(p,pin,bytes.length);
        need(b.dev==id[0]&&b.ino==id[1]&&MessageDigest.isEqual(b.tag,nonce),"create identity changed");
        return b;
    }
    private static byte[] ownerBytes(UUID g){
        return ("STUDIO_MODEL_OWNER 2\n"+SPEC.identity(g)+"\n").getBytes(java.nio.charset.StandardCharsets.US_ASCII);
    }
    private void owner(Path p,UUID g)throws IOException{
        byte[] expected=ownerBytes(g);
        need(Arrays.equals(read(p,expected.length),expected),"wrong owner");
    }
    private void writeReceipt(UUID g,Journal j)throws IOException{
        ByteBuffer b=ByteBuffer.allocate(RECEIPT_BYTES);b.putInt(MAGIC).putLong(g.getMostSignificantBits()).putLong(g.getLeastSignificantBits());
        j.old.write(b);j.next.write(b);
        b.put(BoundModelJob.sha().digest(Arrays.copyOf(b.array(),RECEIPT_BYTES-32)));
        newFile(receipt,b.array());BoundModelJob.syncDir(slot);
    }
    private Journal journal(UUID g)throws IOException{
        byte[] data=read(receipt,RECEIPT_BYTES);
        need(MessageDigest.isEqual(Arrays.copyOfRange(data,RECEIPT_BYTES-32,RECEIPT_BYTES),
              BoundModelJob.sha().digest(Arrays.copyOf(data,RECEIPT_BYTES-32))),"receipt checksum");
        ByteBuffer b=ByteBuffer.wrap(data);
        need(b.getInt()==MAGIC&&new UUID(b.getLong(),b.getLong()).equals(g),"receipt generation");
        Binding old=Binding.read(b),next=Binding.read(b);
        need(old.ino>0&&next.ino>0&&old.dev==next.dev&&old.ino!=next.ino&&!MessageDigest.isEqual(old.tag,next.tag),"receipt binding");
        return new Journal(old,next);
    }
    private void slotNames(String... names)throws IOException{
        directory(slot);Set<String> want=new HashSet<>(Arrays.asList(names));
        try(DirectoryStream<Path> entries=Files.newDirectoryStream(slot)){
            for(Path p:entries)need(want.remove(p.getFileName().toString()),"unknown slot entry");
        }
        need(want.isEmpty(),"missing slot entry");
    }
    UUID initialise()throws IOException{return initialise(phase->{});}
    UUID initialise(Barrier b)throws IOException {
        directory(root);try(DirectoryStream<Path> entries=Files.newDirectoryStream(root)){need(!entries.iterator().hasNext(),"not fresh fixture");}
        UUID g=new ExclusiveTransferSlot(root).claim(SPEC,()->{});
        new ExclusiveTransferSlot(root).withOwnedWriter(g,SPEC,job->{
            owner(owner,g);
            Files.createDirectory(slot,java.nio.file.attribute.PosixFilePermissions.asFileAttribute(java.nio.file.attribute.PosixFilePermissions.fromString("rwx------")));
            BoundModelJob.syncDir(root);
            // Expose generation after the true marker exists, before the platform tag test.
            b.at("OWNER_HELD");
            b.at("OLD_TAG");Binding old=create(target,OLD,OLD_PIN);
            b.at("CANDIDATE_TAG");Binding next=create(stage,BODY,BODY_PIN);
            BoundModelJob.syncDir(slot);
            b.at("PRE_RECEIPT");writeReceipt(g,new Journal(old,next));
            need(state(g,false).equals("STAGED"),"new receipt not confirmed");
            b.at("STAGED");
        });
        return g;
    }
    private String state(UUID g,boolean settled)throws IOException{
        directory(slot);
        Journal j=journal(g);
        if(settled){
            slotNames(TARGET,RECEIPT,ARCHIVE);owner(archive,g);need(!exists(owner),"new owner");
            need(binding(target,BODY_PIN,BODY.length).same(j.next),"settled target substituted");return "SETTLED";
        }
        owner(owner,g);need(!exists(archive),"unexpected archive");
        if(exists(stage)){
            slotNames(TARGET,RECEIPT,STAGE);
            need(binding(target,OLD_PIN,OLD.length).same(j.old),"predecessor substituted");
            need(binding(stage,BODY_PIN,BODY.length).same(j.next),"candidate substituted");
            return "STAGED";
        }
        slotNames(TARGET,RECEIPT);
        need(binding(target,BODY_PIN,BODY.length).same(j.next),"published target substituted");
        return "PUBLISHED";
    }
    String inspect(UUID g)throws IOException{
        if(!exists(owner)){
            // Inspection only. Same original lease and archived marker, no recreation.
            try(BoundModelJob job=new BoundModelJob(root,g,SPEC)){return state(g,true);}
        }
        String[] out={null};
        new ExclusiveTransferSlot(root).withOwnedWriter(g,SPEC,job->out[0]=state(g,false));
        return out[0];
    }
    void publish(UUID g,Barrier barrier)throws IOException{
        new ExclusiveTransferSlot(root).withOwnedWriter(g,SPEC,job->{
            need(state(g,false).equals("STAGED"),"not staged");
            barrier.at("PRE_RENAME");
            need(state(g,false).equals("STAGED"),"changed before rename");
            Files.move(stage,target,ATOMIC_MOVE,REPLACE_EXISTING);BoundModelJob.syncDir(slot);
            need(state(g,false).equals("PUBLISHED"),"rename not confirmed");
            barrier.at("POST_RENAME");
        });
    }
    void settle(UUID g)throws IOException{
        new ExclusiveTransferSlot(root).withOwnedWriter(g,SPEC,job->{
            need(state(g,false).equals("PUBLISHED"),"target not published");
            Files.move(owner,archive,ATOMIC_MOVE);
            BoundModelJob.syncDir(slot);BoundModelJob.syncDir(root);
            need(state(g,true).equals("SETTLED"),"settlement not confirmed");
        });
    }
}
