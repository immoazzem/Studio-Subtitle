package com.studiosubtitle;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.*;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.security.MessageDigest;
import java.util.*;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.*;

/** Linux-only independent host harness; uses the actual descriptor dev/inode via /proc/self/fd. */
public final class LegacyHost {
    static final UUID ID=UUID.fromString("12345678-1234-4234-9234-123456789abc");
    static final byte[] BODY=new byte[24607];
    static {new Random(1717).nextBytes(BODY);}
    static String sha(byte[] bytes)throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
    static final String PIN;
    static {try {PIN=sha(BODY);}catch(Exception e){throw new AssertionError(e);}}
    static final class Linux implements LegacyInput.Platform {
        private static LegacyInput.Stamp stamp(Path p, LinkOption... opts)throws IOException {
            Map<String,Object> a=Files.readAttributes(p,"unix:dev,ino,size,isRegularFile,nlink",opts);
            if(!Boolean.TRUE.equals(a.get("isRegularFile"))||(int)a.get("nlink")!=1)throw new IOException("nonregular input");
            return new LegacyInput.Stamp((long)a.get("dev"),(long)a.get("ino"),(long)a.get("size"));
        }
        public LegacyInput.Stamp stat(Path p)throws IOException{return stamp(p,NOFOLLOW_LINKS);}
        public LegacyInput.Handle open(Path p)throws IOException{
            FileChannel ch=FileChannel.open(p,READ,NOFOLLOW_LINKS);
            try {
                var f=ch.getClass().getDeclaredField("fd");f.setAccessible(true);
                FileDescriptor fd=(FileDescriptor)f.get(ch);
                var i=FileDescriptor.class.getDeclaredField("fd");i.setAccessible(true);
                Path descriptor=Path.of("/proc/self/fd",Integer.toString(i.getInt(fd)));
                return new LegacyInput.Handle(){
                    public FileChannel channel(){return ch;}
                    public LegacyInput.Stamp stat()throws IOException{return stamp(descriptor);}
                    public void close()throws IOException{ch.close();}
                };
            }catch(Exception e){ch.close();throw new IOException("descriptor unavailable",e);}
        }
    }
    static void need(boolean b,String msg){if(!b)throw new AssertionError(msg);}
    static LegacyInput open(Path p,long cap)throws IOException{
        return LegacyInput.open(p,ID,BODY.length,PIN,cap,new Linux());
    }
    static void refused(Path p,long cap)throws Exception {
        try(var lease=open(p,cap)){throw new AssertionError("unexpected lease");}
        catch(IOException expected){System.out.println("REFUSED");}
    }
    static void run(Path root,String phase)throws Exception{
        switch(phase){
            case "seed" -> LegacyInput.seedFixture(root,ID,BODY);
            case "read" -> {try(var lease=open(root,Long.MAX_VALUE)){
                var out=new ByteArrayOutputStream();lease.copy(out);lease.recheck();
                need(Arrays.equals(out.toByteArray(),BODY),"copy differs");System.out.println("COPIED "+out.size()+" "+PIN);
            }}
            case "active" -> {
                try(var ch=FileChannel.open(root.resolve("writer.lock"),READ,WRITE,NOFOLLOW_LINKS);var lease=ch.lock()){
                    Files.writeString(root.resolve("legacy.receipt"), LegacyInput.fixtureRecord(ID,BODY.length,PIN,"ACTIVE"),TRUNCATE_EXISTING);
                    try(var receipt=FileChannel.open(root.resolve("legacy.receipt"),WRITE)){receipt.force(true);}
                    // Ordinary synthetic legacy writer: owns the shared lock while transferring real bytes.
                    try(var body=FileChannel.open(root.resolve("legacy.bin"),WRITE,TRUNCATE_EXISTING,NOFOLLOW_LINKS)){
                        ByteBuffer prefix=ByteBuffer.wrap(BODY,0,8193);
                        while(prefix.hasRemaining())need(body.write(prefix)>0,"short prefix");
                        body.force(true);
                        System.out.println("ACTIVE");System.out.flush();
                        if(System.in.read()!='q')throw new IOException("no release command");
                        ByteBuffer rest=ByteBuffer.wrap(BODY,8193,BODY.length-8193);
                        while(rest.hasRemaining())need(body.write(rest)>0,"short tail");
                        body.force(true);
                    }
                    Files.writeString(root.resolve("legacy.receipt"),LegacyInput.fixtureRecord(ID,BODY.length,PIN,"TERMINAL"),TRUNCATE_EXISTING);
                    try(var receipt=FileChannel.open(root.resolve("legacy.receipt"),WRITE)){receipt.force(true);}
                }
            }
            case "migrate" -> {
                var store=HostAuthority.store(root.getParent().resolve("private-copy"),
                        new PrivateGenerations.Pin(BODY.length,PIN),
                        new PrivateGenerations.Pin(1,sha(new byte[]{7})),"",p->{});
                try(var source=open(root,Long.MAX_VALUE)){
                    store.bootstrap(source,Long.MAX_VALUE);
                    source.recheck();store.verifyBase();
                    need(store.inspect(ID)==PrivateGenerations.State.BASE,"migration pointer not base");
                    System.out.println("MIGRATED");
                }
            }
            case "refuse" -> refused(root,Long.MAX_VALUE);
            case "space" -> refused(root,LegacyInput.minimum(BODY.length)-1);
            case "exact-space" -> {try(var ignored=open(root,LegacyInput.minimum(BODY.length))){System.out.println("ADMITTED");}}
            case "copy-replacement" -> {
                try(var lease=open(root,Long.MAX_VALUE)){
                    var out=new ByteArrayOutputStream();lease.copy(out);
                    // Deliberate noncooperative fixture-control replacement; old held descriptor survives.
                    Path replacement=root.resolve("replacement");Files.write(replacement,BODY,CREATE_NEW);
                    Files.move(replacement,root.resolve("legacy.bin"),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
                    try{lease.recheck();throw new AssertionError("identical byte replacement accepted");}
                    catch(IOException expected){System.out.println("REPLACEMENT_REFUSED");}
                }
            }
            case "copy-row-replacement" -> {
                try(var lease=open(root,Long.MAX_VALUE)){
                    var out=new ByteArrayOutputStream();lease.copy(out);
                    Path replacement=root.resolve("replacement");Files.write(replacement, Files.readAllBytes(root.resolve("legacy.receipt")),CREATE_NEW);
                    Files.move(replacement,root.resolve("legacy.receipt"),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
                    try{lease.recheck();throw new AssertionError("identical row replacement accepted");}
                    catch(IOException expected){System.out.println("ROW_REPLACEMENT_REFUSED");}
                }
            }
            case "copy-corruption" -> {
                try(var lease=open(root,Long.MAX_VALUE)){
                    var out=new ByteArrayOutputStream();lease.copy(out);
                    try(var src=FileChannel.open(root.resolve("legacy.bin"),WRITE)){
                        src.write(ByteBuffer.wrap(new byte[]{(byte)(BODY[0]^1)}));src.force(true);
                    }
                    try{lease.recheck();throw new AssertionError("post-copy corruption accepted");}
                    catch(IOException expected){System.out.println("CORRUPTION_REFUSED");}
                }
            }
            default -> throw new AssertionError("unknown phase");
        }
    }
    public static void main(String[] args)throws Exception{run(Path.of(args[0]),args[1]);}
}
