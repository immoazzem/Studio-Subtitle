package com.studiosubtitle;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.*;

/** Private storage protocol for a single alternate model writer; no ordinary model routes here.
 * Only this directory's cooperative writer may mutate it. No external model stage is adopted.
 * Any incomplete transition (including an interrupted candidate) stays blocked for explicit repair. */
public final class BoundModelJob implements AutoCloseable {
    public static final class Spec {
        final String name,sourceKey,pin;final long total;
        Spec(String name,String immutableSource,long total,String pin) {
            if(name==null || !name.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,127}") || immutableSource==null ||
                    immutableSource.isEmpty() || total<=1 || pin==null || !pin.matches("[0-9a-f]{64}"))
                throw new IllegalArgumentException("invalid model identity");
            this.name=name;this.sourceKey=digest(immutableSource.getBytes(StandardCharsets.UTF_8));this.total=total;this.pin=pin;
        }
        String identity(UUID owner) {return owner+"\n"+name+"\n"+sourceKey+"\n"+total+"\n"+pin;}
    }
    static final class State {
        final long count; final String tag, prefixHash, prefixKey, candidateKey;
        State(long n,String t,String h,String k,String c){count=n;tag=t;prefixHash=h;prefixKey=k;candidateKey=c;}
        boolean complete(){return !candidateKey.isEmpty();}
    }
    private static final FileAttribute<?> MODE=PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"));
    private static final FileAttribute<?> DIR_MODE=PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------"));
    private final FileChannel holder; private final FileLock lease; final Path dir;
    private final UUID owner; final Spec spec; private String newCandidateKey;
    // Some platforms drop process-owned POSIX locks if any descriptor for that inode
    // closes. Refuse overlapping JVM contenders *before* opening a second descriptor.
    private static final Set<Path> ACTIVE=new HashSet<>();private final Path lockPath;private boolean registered;
    static Path location(Path root,UUID id){return root.resolve("studio-model-job-"+id);}
    static void must(boolean ok,String why)throws IOException{if(!ok)throw new IOException("Model transfer held: "+why);}
    static MessageDigest sha(){try{return MessageDigest.getInstance("SHA-256");}catch(NoSuchAlgorithmException e){throw new AssertionError(e);}}
    static String hex(byte[] b){char[] digits="0123456789abcdef".toCharArray();char[] s=new char[b.length*2];int i=0;
        for(byte x:b){s[i++]=digits[(x&255)>>4];s[i++]=digits[x&15];}return new String(s);}
    static String digest(byte[] b){return hex(sha().digest(b));}
    static String hash(Path p)throws IOException{
        MessageDigest d=sha();try(InputStream in=Files.newInputStream(p,NOFOLLOW_LINKS)){
            byte[] b=new byte[8192];int n;while((n=in.read(b))!=-1){must(n>0,"unreadable file");d.update(b,0,n);}}
        return hex(d.digest());
    }
    static void syncDir(Path p)throws IOException{try(FileChannel f=FileChannel.open(p,READ,NOFOLLOW_LINKS)){f.force(true);}}
    private static void privateEntry(Path p,boolean dir)throws IOException{
        BasicFileAttributes a=Files.readAttributes(p,BasicFileAttributes.class,NOFOLLOW_LINKS);
        must(dir?a.isDirectory():a.isRegularFile(),"unexpected file type");
        for(PosixFilePermission perm:Files.getPosixFilePermissions(p,NOFOLLOW_LINKS))
            must(!perm.name().startsWith("GROUP_") && !perm.name().startsWith("OTHERS_"),"non-private file");
    }
    static void initialize(Path root,UUID owner)throws IOException{
        Path dir=location(root,owner);Files.createDirectory(dir,DIR_MODE);
        // This lock inode persists even after release. Never silently create a missing writer lock.
        try(FileChannel c=FileChannel.open(dir.resolve("writer.lock"),EnumSet.of(CREATE_NEW,WRITE),MODE)){c.force(true);}
        syncDir(dir);syncDir(root);
    }
    BoundModelJob(Path root,UUID owner,Spec spec)throws IOException {
        this.dir=location(root,owner);this.owner=owner;this.spec=spec;
        privateEntry(dir,true);Path writer=dir.resolve("writer.lock");privateEntry(writer,false);
        lockPath=writer.toRealPath();
        synchronized(ACTIVE) {
            must(!ACTIVE.contains(lockPath),"writer busy");
            holder=FileChannel.open(writer,WRITE,NOFOLLOW_LINKS);
            try{
                try{lease=holder.tryLock();}catch(OverlappingFileLockException busy){throw new IOException("Model writer busy",busy);}
                must(lease!=null,"writer busy");ACTIVE.add(lockPath);registered=true;
            }catch(IOException|RuntimeException e){holder.close();throw e;}
        }
    }
    public void close()throws IOException{synchronized(ACTIVE){
        if(registered){holder.close();ACTIVE.remove(lockPath);registered=false;}
    }}
    private void held()throws IOException{must(lease.isValid() && holder.isOpen(),"writer lease no longer held");}
    Path prefix(){return dir.resolve("prefix.part");}Path candidate(){return dir.resolve("candidate.bin");}
    private Path anchor(Path p){return dir.resolve(p.getFileName().toString()+".anchor");}
    private String key(Path p)throws IOException{
        privateEntry(p,false);privateEntry(anchor(p),false);
        must(Files.isSameFile(p,anchor(p)),"different candidate inode");
        Object k=Files.readAttributes(p,BasicFileAttributes.class,NOFOLLOW_LINKS).fileKey();
        must(k!=null,"unavailable inode identity");return k.toString();
    }
    private void inventory(boolean hasPrefix,boolean hasReceipt,boolean hasCandidate)throws IOException{
        held();Set<String> expected=new HashSet<>();expected.add("writer.lock");
        if(hasPrefix){expected.add("prefix.part");expected.add("prefix.part.anchor");}
        if(hasReceipt)expected.add("receipt");
        if(hasCandidate){expected.add("candidate.bin");expected.add("candidate.bin.anchor");}
        try(DirectoryStream<Path> entries=Files.newDirectoryStream(dir)){
            for(Path p:entries)must(expected.remove(p.getFileName().toString()),"unexpected or interrupted working file");}
        must(expected.isEmpty(),"missing working file");
    }
    private String createAnchored(Path path)throws IOException{
        Files.createFile(path,MODE);Files.createLink(anchor(path),path);syncDir(dir);return key(path);
    }
    Path newPrefix()throws IOException{inventory(false,false,false);createAnchored(prefix());return prefix();}
    private static boolean strong(String tag){return tag!=null && tag.length()<=512 && tag.matches("\"[!#-~\\x80-\\xff]*\"");}
    State pause(long count,String tag)throws IOException{
        inventory(true,false,false);must(count>0 && count<spec.total && strong(tag),"invalid checkpoint");
        must(Files.size(prefix())==count,"incomplete checkpoint");
        try(FileChannel c=FileChannel.open(prefix(),WRITE,NOFOLLOW_LINKS)){c.force(true);}
        State s=new State(count,tag,hash(prefix()),key(prefix()),"");publish(s);return paused();
    }
    private void publish(State s)throws IOException{
        held();ByteArrayOutputStream buf=new ByteArrayOutputStream();
        try(DataOutputStream o=new DataOutputStream(buf)){
            o.writeInt(2);o.writeUTF(spec.identity(owner));o.writeLong(s.count);
            o.writeUTF(s.tag);o.writeUTF(s.prefixHash);o.writeUTF(s.prefixKey);o.writeUTF(s.candidateKey);}
        byte[] payload=buf.toByteArray();must(payload.length>0 && payload.length<=4064,"invalid receipt size");
        buf.write(sha().digest(payload));ByteBuffer data=ByteBuffer.wrap(buf.toByteArray());
        Path tmp=dir.resolve("receipt.new");
        // Failed/temp state stays closed rather than deleting anything that may have been acknowledged.
        try(FileChannel out=FileChannel.open(tmp,EnumSet.of(CREATE_NEW,WRITE),MODE)){
            while(data.hasRemaining())out.write(data);out.force(true);}
        Files.move(tmp,dir.resolve("receipt"),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);syncDir(dir);
    }
    private State read(boolean candidatePresent,boolean requireTerminal)throws IOException{
        inventory(true,true,candidatePresent);Path receipt=dir.resolve("receipt");privateEntry(receipt,false);
        long len=Files.size(receipt);must(len>32 && len<=4096,"invalid receipt size");
        byte[] b=new byte[(int)len];try(DataInputStream in=new DataInputStream(Files.newInputStream(receipt,NOFOLLOW_LINKS))){
            in.readFully(b);must(in.read()==-1,"oversized receipt");}
        int n=b.length-32;MessageDigest sum=sha();sum.update(b,0,n);
        must(MessageDigest.isEqual(sum.digest(),Arrays.copyOfRange(b,n,b.length)),"damaged receipt");
        State s;
        try(DataInputStream in=new DataInputStream(new ByteArrayInputStream(b,0,n))){
            must(in.readInt()==2 && spec.identity(owner).equals(in.readUTF()),"different model or generation");
            s=new State(in.readLong(),in.readUTF(),in.readUTF(),in.readUTF(),in.readUTF());
            must(in.available()==0 && s.complete()==requireTerminal && s.count>0 && s.count<spec.total && strong(s.tag),"unsettled receipt");}
        must(s.prefixKey.equals(key(prefix())) && Files.size(prefix())==s.count &&
                s.prefixHash.equals(hash(prefix())),"wrong checkpoint");
        if(requireTerminal){must(s.candidateKey.equals(key(candidate())),"wrong terminal candidate");verifyBytes(s);}
        return s;
    }
    private void verifyBytes(State p)throws IOException{
        must(Files.size(candidate())==spec.total,"wrong terminal candidate size");
        MessageDigest all=sha(),first=sha();long count=0;
        try(InputStream in=Files.newInputStream(candidate(),NOFOLLOW_LINKS)){
            byte[] b=new byte[8192];int n;while((n=in.read(b))!=-1){
                must(n>0 && n<=spec.total-count,"invalid candidate length");all.update(b,0,n);
                if(count<p.count)first.update(b,0,(int)Math.min((long)n,p.count-count));
                count+=n;
            }
        }
        must(count==spec.total && spec.pin.equals(hex(all.digest())) && p.prefixHash.equals(hex(first.digest())),
                "candidate is not the pinned completion of this checkpoint");
    }
    State paused()throws IOException{return read(false,false);}
    Path newCandidate()throws IOException{paused();newCandidateKey=createAnchored(candidate());return candidate();}
    private void currentCandidate()throws IOException{
        held();must(newCandidateKey!=null && newCandidateKey.equals(key(candidate())),"candidate not opened by this writer");
    }
    void rejectCandidate()throws IOException{
        // Only a synchronous, closed candidate from this still-held transaction. A cold orphan is not removed.
        State p=read(true,false);currentCandidate();
        Files.delete(candidate());Files.delete(anchor(candidate()));syncDir(dir);newCandidateKey=null;
        must(paused().prefixHash.equals(p.prefixHash),"checkpoint changed");
    }
    void verified()throws IOException{
        State p=read(true,false);currentCandidate();
        verifyBytes(p);
        try(FileChannel c=FileChannel.open(candidate(),WRITE,NOFOLLOW_LINKS)){c.force(true);}
        publish(new State(p.count,p.tag,p.prefixHash,p.prefixKey,newCandidateKey));terminal();newCandidateKey=null;
    }
    State terminal()throws IOException{return read(true,true);}
}
