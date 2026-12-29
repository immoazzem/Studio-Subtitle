package com.studiosubtitle;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.*;

/** Tiny cooperative, explicit reimport fixture; does NOT grant ownership of an existing
 * legacy pathname or claim portable file-lifetime identity from a hash, label or stat.
 * Keep this lease alive across the caller's bootstrap, pointer commit and final recheck.
 * There is no route to a real model file, real DownloadManager row or shared-storage path. */
final class LegacyInput implements PrivateGenerations.Source, AutoCloseable {
    private static final String BODY="legacy.bin", ROW="legacy.receipt", LOCK="writer.lock";
    private static final int MAX=65536;
    private static final Set<String> INVENTORY=Set.of(BODY,ROW,LOCK);
    interface Platform {
        Stamp stat(Path path)throws IOException;
        Handle open(Path path)throws IOException;
    }
    interface Handle extends AutoCloseable {
        FileChannel channel();
        Stamp stat()throws IOException;
        void close()throws IOException;
    }
    static final class Stamp {
        final long device,inode,size;
        Stamp(long device,long inode,long size){this.device=device;this.inode=inode;this.size=size;}
        boolean same(Stamp other){return other!=null&&device==other.device&&inode==other.inode&&size==other.size;}
    }
    final Path root;
    private final int size;
    private final String pin;
    private final byte[] expectedRow;
    private final Platform platform;
    private final FileChannel lockChannel;
    private final FileLock writer;
    private final Handle body,row;
    private final Stamp lockStamp,bodyStamp,rowStamp;

    private static void require(boolean ok,String msg)throws IOException{if(!ok)throw new IOException(msg);}
    private static MessageDigest digest(){
        try{return MessageDigest.getInstance("SHA-256");}
        catch(NoSuchAlgorithmException e){throw new AssertionError(e);}
    }
    private static String hex(byte[] bytes){
        StringBuilder out=new StringBuilder(bytes.length*2);
        for(byte b:bytes)out.append(Character.forDigit((b&255)>>>4,16)).append(Character.forDigit(b&15,16));
        return out.toString();
    }
    static long minimum(long size){return (32L<<20)+2*size;}
    static String fixtureRecord(UUID id,long size,String pin,String state){
        return "STUDIO_LEGACY_FIXTURE 1\n"+id+"\n"+state+"\n"+size+"\n"+pin+"\n";
    }
    private static void writeNew(Path path,byte[] bytes)throws IOException{
        try(FileChannel c=FileChannel.open(path,CREATE_NEW,WRITE,NOFOLLOW_LINKS)){
            ByteBuffer b=ByteBuffer.wrap(bytes);
            while(b.hasRemaining())require(c.write(b)>0,"short fixture write");
            c.force(true);
        }
    }
    private static void syncDirectory(Path dir)throws IOException{
        try(FileChannel c=FileChannel.open(dir,READ,NOFOLLOW_LINKS)){c.force(true);}
    }

    // Explicit fixture creation only: requires nonexistent root; no re-seed or adoption.
    static void seedFixture(Path root,UUID id,byte[] bytes)throws IOException{
        require(id!=null&&bytes!=null&&bytes.length>0&&bytes.length<=MAX,"invalid fixture");
        Files.createDirectory(root);
        writeNew(root.resolve(LOCK),new byte[0]);
        try(FileChannel lock=FileChannel.open(root.resolve(LOCK),READ,WRITE,NOFOLLOW_LINKS);
            FileLock lease=lock.lock()){
            writeNew(root.resolve(BODY),bytes);
            String pin=hex(digest().digest(bytes));
            writeNew(root.resolve(ROW),fixtureRecord(id,bytes.length,pin,"TERMINAL").getBytes(StandardCharsets.US_ASCII));
            syncDirectory(root);
        }
        syncDirectory(root.getParent());
    }
    private static void inventory(Path root)throws IOException{
        require(Files.isDirectory(root,NOFOLLOW_LINKS),"legacy directory not established");
        Set<String> missing=new HashSet<>(INVENTORY);
        try(DirectoryStream<Path> files=Files.newDirectoryStream(root)){
            for(Path p:files)require(missing.remove(p.getFileName().toString()),"unknown legacy inventory");
        }
        require(missing.isEmpty(),"missing legacy inventory");
    }
    private static Stamp stamp(Stamp s,long length)throws IOException{
        // Zero-valued or missing creation context is not a substitute for a live inode witness.
        require(s!=null&&s.device>=0&&s.inode>0&&s.size==length,"invalid legacy extent or identity");
        return s;
    }
    private LegacyInput(Path root,int size,String pin,byte[] expectedRow,Platform platform,
                        FileChannel lockChannel,FileLock writer,Handle body,Handle row,
                        Stamp lockStamp,Stamp bodyStamp,Stamp rowStamp){
        this.root=root;this.size=size;this.pin=pin;this.expectedRow=expectedRow;this.platform=platform;
        this.lockChannel=lockChannel;this.writer=writer;this.body=body;this.row=row;
        this.lockStamp=lockStamp;this.bodyStamp=bodyStamp;this.rowStamp=rowStamp;
    }
    static LegacyInput open(Path root,UUID id,long size,String pin,long ceiling,Platform platform)throws IOException{
        require(root!=null&&id!=null&&platform!=null&&size>0&&size<=MAX&&pin!=null&&pin.matches("[0-9a-f]{64}"),"untrusted legacy identity or size");
        inventory(root);
        require(Math.min(root.toFile().getUsableSpace(),ceiling)>=minimum(size),"insufficient legacy copy headroom");
        byte[] record=fixtureRecord(id,size,pin,"TERMINAL").getBytes(StandardCharsets.US_ASCII);
        Path lockPath=root.resolve(LOCK);
        Stamp lockStamp=stamp(platform.stat(lockPath),0);
        FileChannel lock=null;FileLock lease=null;Handle body=null,row=null;
        try{
            lock=FileChannel.open(lockPath,READ,WRITE,NOFOLLOW_LINKS);
            try{lease=lock.tryLock();}catch(OverlappingFileLockException e){throw new IOException("legacy writer active",e);}
            require(lease!=null,"legacy writer active");
            inventory(root);
            require(lockStamp.same(platform.stat(lockPath)),"changed writer lock");
            Stamp rowStamp=stamp(platform.stat(root.resolve(ROW)),record.length);
            row=platform.open(root.resolve(ROW));
            require(rowStamp.same(row.stat()),"changed legacy receipt");
            Stamp bodyStamp=stamp(platform.stat(root.resolve(BODY)),size);
            body=platform.open(root.resolve(BODY));
            require(bodyStamp.same(body.stat()),"changed legacy body");
            LegacyInput opened=new LegacyInput(root,(int)size,pin,record,platform,lock,lease,body,row,lockStamp,bodyStamp,rowStamp);
            opened.recheck();
            return opened;
        }catch(IOException | RuntimeException e){
            for(AutoCloseable resource:new AutoCloseable[]{body,row,lease,lock}){
                if(resource!=null)try{resource.close();}catch(Exception close){e.addSuppressed(close);}
            }
            if(e instanceof IOException)throw (IOException)e;
            throw new IOException("legacy input unavailable",e);
        }
    }
    // A bounded read on the originally opened, no-follow, read-only descriptor.
    private static String hash(Handle handle,long length,OutputStream out)throws IOException{
        MessageDigest md=digest();
        FileChannel c=handle.channel();c.position(0);
        ByteBuffer buffer=ByteBuffer.allocate(4096);long left=length;
        while(left>0){
            buffer.clear();buffer.limit((int)Math.min(buffer.capacity(),left));
            int n=c.read(buffer);require(n>0&&n<=left,"short legacy descriptor");
            md.update(buffer.array(),0,n);
            if(out!=null)out.write(buffer.array(),0,n);
            left-=n;
        }
        buffer.clear();buffer.limit(1);
        require(c.read(buffer)==-1,"oversized legacy descriptor");
        return hex(md.digest());
    }
    private void namespace()throws IOException{
        require(writer.isValid()&&lockChannel.isOpen(),"legacy lease expired");
        inventory(root);
        require(lockStamp.same(platform.stat(root.resolve(LOCK))),"legacy lock replaced");
        require(rowStamp.same(platform.stat(root.resolve(ROW)))&&rowStamp.same(row.stat()),"legacy receipt replaced");
        require(bodyStamp.same(platform.stat(root.resolve(BODY)))&&bodyStamp.same(body.stat()),"legacy source replaced");
    }
    public void recheck()throws IOException{
        namespace();
        require(hash(row,expectedRow.length,null).equals(hex(digest().digest(expectedRow))),"legacy receipt no longer terminal/pinned");
        require(hash(body,size,null).equals(pin),"legacy source pin mismatch");
        namespace();
    }
    public void copy(OutputStream out)throws IOException{
        require(out!=null,"missing candidate sink");
        recheck();
        require(hash(body,size,out).equals(pin),"legacy copy changed");
        recheck();
    }
    public void close()throws IOException{
        IOException problem=null;
        for(AutoCloseable resource:new AutoCloseable[]{body,row,writer,lockChannel}){
            try{resource.close();}catch(Exception e){
                if(problem==null)problem=new IOException("legacy lease close failed",e);else problem.addSuppressed(e);
            }
        }
        if(problem!=null)throw problem;
    }
}
