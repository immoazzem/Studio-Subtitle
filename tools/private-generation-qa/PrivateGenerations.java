package com.studiosubtitle;

import java.io.*;
import java.nio.channels.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;
import static java.nio.file.StandardOpenOption.*;

/** One bounded QA model-slot transition. All writers cooperate under the same private-directory
 * lease. Random names and hashes are not authority to adopt a preexisting file. A selected
 * source holds its own origin/writer authority until this method returns. No network,
 * hard links, destructive recovery, production paths or exception-to-rename fallbacks. */
final class PrivateGenerations {
    enum State { BASE, STAGED, COMMITTED, SETTLED }
    interface Source {
        void copy(OutputStream out) throws IOException;
        void recheck() throws IOException;
    }
    interface Check { void run() throws IOException; }
    /** Trusted reader opens, verifies and retains the exact read-only descriptor before returning.
     * The handle, never a later pathname lookup, is the consumer's authority. */
    interface Opener<T extends Closeable> { T open(Path object,long size,String sha) throws IOException; }
    static final class Pin {
        final long size; final String hex;
        Pin(long size,String hex) {
            if(size<=0 || size>(1L<<20) || hex==null || !hex.matches("[a-f0-9]{64}"))throw new IllegalArgumentException("bounded QA catalog pin");
            this.size=size;this.hex=hex;
        }
    }
    private static final long FLOOR=32L<<20, METADATA=64L<<10;
    private static final Set<PosixFilePermission> RO=PosixFilePermissions.fromString("r--------");
    private static final Set<PosixFilePermission> RW=PosixFilePermissions.fromString("rw-------");
    private static final String BASE="PG-BASE-1\n", ACTIVE="PG-ACTIVE-1\n", OP="PG-OP-1\n";
    private final Path dir; private final Pin oldPin,newPin;
    PrivateGenerations(Path dir,Pin oldPin,Pin newPin) {
        this.dir=Objects.requireNonNull(dir).toAbsolutePath().normalize();this.oldPin=Objects.requireNonNull(oldPin);this.newPin=Objects.requireNonNull(newPin);
    }
    private static void need(boolean ok,String why) throws IOException { if(!ok)throw new IOException(why); }
    private static boolean present(Path p) throws IOException {
        try { Files.readAttributes(p,BasicFileAttributes.class,NOFOLLOW_LINKS);return true; }
        catch(NoSuchFileException no){return false;}
    }
    private static void directory(Path p) throws IOException {
        need(Files.readAttributes(p,BasicFileAttributes.class,NOFOLLOW_LINKS).isDirectory(),"missing private directory");
    }
    private static void regular(Path p,long size) throws IOException {
        BasicFileAttributes a=Files.readAttributes(p,BasicFileAttributes.class,NOFOLLOW_LINKS);
        need(a.isRegularFile() && a.size()==size,"unexpected file or extent");
    }
    private static void room(Path p,long ceiling,long payload) throws IOException {
        long blocks=(payload+4095L)/4096L;
        need(ceiling>=0 && Math.min(ceiling,p.toFile().getUsableSpace())>=FLOOR+METADATA+4096L*blocks,"capacity hold");
    }
    private static void syncDir(Path dir) throws IOException {
        try(FileChannel c=FileChannel.open(dir,READ,NOFOLLOW_LINKS)){c.force(true);}
    }
    private static FileChannel fresh(Path p) throws IOException {
        Set<OpenOption> options=new HashSet<>(Arrays.asList(CREATE_NEW,WRITE,NOFOLLOW_LINKS));
        return FileChannel.open(p,options,PosixFilePermissions.asFileAttribute(RW));
    }
    private static void sealed(Path p) throws IOException {
        need(Files.getPosixFilePermissions(p,NOFOLLOW_LINKS).equals(RO),"unsealed generation or receipt");
    }
    private static void immutableText(Path p,String data) throws IOException {
        byte[] b=data.getBytes(StandardCharsets.US_ASCII);need(b.length>0 && b.length<=512,"invalid QA metadata length");
        try(FileChannel ch=fresh(p)){
            Channels.newOutputStream(ch).write(b);Files.setPosixFilePermissions(p,RO);ch.force(true);
        }
    }
    private static String text(Path p) throws IOException {
        sealed(p);BasicFileAttributes a=Files.readAttributes(p,BasicFileAttributes.class,NOFOLLOW_LINKS);
        need(a.isRegularFile() && a.size()>0 && a.size()<=512,"unknown metadata");
        byte[] b=new byte[(int)a.size()];
        try(InputStream in=Files.newInputStream(p,READ,NOFOLLOW_LINKS)){
            new DataInputStream(in).readFully(b);need(in.read()==-1,"oversize metadata");
        }
        return new String(b,StandardCharsets.US_ASCII);
    }
    private static MessageDigest sha() {
        try{return MessageDigest.getInstance("SHA-256");}catch(NoSuchAlgorithmException e){throw new AssertionError(e);}
    }
    private static String hex(byte[] b) {
        StringBuilder s=new StringBuilder(2*b.length);
        for(byte c:b){s.append("0123456789abcdef".charAt((c&255)>>>4));s.append("0123456789abcdef".charAt(c&15));}
        return s.toString();
    }
    private static void pin(Path p,Pin want) throws IOException {
        sealed(p);regular(p,want.size);
        try(InputStream in=Files.newInputStream(p,READ,NOFOLLOW_LINKS)){
            byte[] b=new byte[4096];long n=0;MessageDigest h=sha();
            while(n<want.size){
                int read=in.read(b,0,(int)Math.min(b.length,want.size-n));
                need(read>0,"partial generation");n+=read;h.update(b,0,read);
            }
            need(in.read()==-1 && want.hex.equals(hex(h.digest())),"generation pin mismatch");
        }
    }
    /** Ref stores a parsed canonical UUID, never a path from a receipt. */
    private static final class Ref {
        final UUID id; final Pin pin;
        Ref(UUID id,Pin pin){this.id=id;this.pin=pin;}
        String line(){return id.toString()+" "+pin.size+" "+pin.hex+"\n";}
        String object(){return "g-"+id+".bin";}
    }
    private static Ref ref(String line,Pin expected) throws IOException {
        need(line.length()>=37,"missing canonical reference");
        UUID id;
        try{id=UUID.fromString(line.substring(0,36));}catch(IllegalArgumentException e){throw new IOException("invalid generation reference");}
        Ref r=new Ref(id,expected);need(r.line().equals(line),"unregistered generation reference");return r;
    }
    private static final class Observed {
        final State state;final Ref old,next;
        Observed(State s,Ref old,Ref next){state=s;this.old=old;this.next=next;}
    }
    private Set<String> names() throws IOException {
        Set<String> s=new HashSet<>();
        try(DirectoryStream<Path> stream=Files.newDirectoryStream(dir)){
            for(Path child:stream){need(s.size()<7,"unknown generation inventory");s.add(child.getFileName().toString());}
        }
        return s;
    }
    private Observed observe(UUID job) throws IOException { return observe(job,true); }
    private void validateObject(Ref ref,boolean hash)throws IOException {
        Path p=dir.resolve(ref.object());
        if(hash)pin(p,ref.pin);else {sealed(p);regular(p,ref.pin.size);}
    }
    private Observed observe(UUID job,boolean hashActive) throws IOException {
        Set<String> s=names();
        String bo=text(dir.resolve("base.owner"));need(bo.startsWith(BASE),"base receipt absent");
        Ref base=ref(bo.substring(BASE.length()),oldPin);
        Set<String> expected=new HashSet<>(Arrays.asList("writer.lock","base.owner","active",base.object()));
        regular(dir.resolve("writer.lock"),0);
        final String active=text(dir.resolve("active"));
        boolean pending=s.contains("operation"),settled=s.contains("settled");
        if(!pending&&!settled){
            need(s.equals(expected) && active.equals(ACTIVE+base.line()),"unregistered private inventory or predecessor");
            validateObject(base,hashActive);return new Observed(State.BASE,base,null);
        }
        need(job!=null && pending!=settled,"ambiguous transaction authority");
        String journal=settled?"settled":"operation";
        String prefix=OP+job+"\n"+base.line(),op=text(dir.resolve(journal));
        need(op.startsWith(prefix),"foreign operation receipt");
        Ref next=ref(op.substring(prefix.length()),newPin);
        need(!next.id.equals(base.id),"generation reused");expected.add(journal);expected.add(next.object());
        boolean staged=active.equals(ACTIVE+base.line());
        if(staged){need(!settled,"old pointer already settled");expected.add("pointer.next");}
        else need(active.equals(ACTIVE+next.line()),"unknown active pointer");
        need(s.equals(expected),"unknown or incomplete generation inventory");
        if(staged)need(text(dir.resolve("pointer.next")).equals(ACTIVE+next.line()),"wrong pending pointer");
        validateObject(base,hashActive||!staged);validateObject(next,hashActive||staged);
        return new Observed(settled?State.SETTLED:staged?State.STAGED:State.COMMITTED,base,next);
    }
    private interface Locked<T>{T run() throws IOException;}
    private <T> T locked(Locked<T> body) throws IOException {
        directory(dir);Path lock=dir.resolve("writer.lock");regular(lock,0);
        try(FileChannel ch=FileChannel.open(lock,WRITE,NOFOLLOW_LINKS)){
            FileLock got;
            try{got=ch.tryLock();}catch(OverlappingFileLockException e){throw new IOException("writer busy");}
            need(got!=null,"writer busy");
            try(FileLock lease=got){need(lease.isValid(),"invalid writer lease");return body.run();}
        }
    }
    private static Ref active(Observed o) {
        return o.state==State.BASE||o.state==State.STAGED?o.old:o.next;
    }
    /** The selection linearizes under the same cooperative writer lock as publication.
     * Hash inactive objects independently; the trusted opener hashes the selected object on
     * the one retained descriptor. The lock is released before the consumer works, and this
     * bounded store has no predecessor-deletion path, even after settlement. */
    <T extends Closeable> T openActive(UUID job,Opener<T> acquire)throws IOException {
        Objects.requireNonNull(job);Objects.requireNonNull(acquire);
        final class Handoff { T value; }
        Handoff result=new Handoff();
        try {
            return locked(()->{
                Observed before=observe(job,false);Ref selected=active(before);
                result.value=acquire.open(dir.resolve(selected.object()),selected.pin.size,selected.pin.hex);
                need(result.value!=null,"no verified read handle");
                Observed after=observe(job,false);
                need(before.state==after.state&&before.old.line().equals(after.old.line())&&
                    Objects.equals(before.next==null?null:before.next.line(),after.next==null?null:after.next.line())&&
                    selected.line().equals(active(after).line()),"active generation changed during acquisition");
                return result.value;
            });
        }catch(IOException|RuntimeException|Error e){
            if(result.value!=null)try{result.value.close();}catch(IOException|RuntimeException close){e.addSuppressed(close);}
            throw e;
        }
    }
    /** If a failed copy or a crash leaves an unreceipted object, retain it and HOLD rather than
     * infer ownership, rewrite its contents or delete it. Every candidate is CREATE_NEW. */
    private void object(Ref r,Source input)throws IOException{
        Path p=dir.resolve(r.object());
        try(FileChannel ch=fresh(p)){
            final OutputStream disk=Channels.newOutputStream(ch);
            class Bounded extends OutputStream {
                long n;
                @Override public void write(int v)throws IOException{
                    need(n<r.pin.size,"source exceeds pin");disk.write(v);n++;
                }
                @Override public void write(byte[] b,int off,int len)throws IOException{
                    if(off<0||len<0||off>b.length-len)throw new IndexOutOfBoundsException();
                    need(len<=r.pin.size-n,"source exceeds pin");disk.write(b,off,len);n+=len;
                }
            }
            Bounded out=new Bounded();input.copy(out);
            need(out.n==r.pin.size,"partial source");
            Files.setPosixFilePermissions(p,RO);ch.force(true);
        }
        pin(p,r.pin);
    }
    /** Explicit, authorized bootstrap only. A preexisting non-store (even empty) is never claimed. */
    void bootstrap(Source source,long ceiling)throws IOException{
        Objects.requireNonNull(source);
        if(present(dir)){
            locked(()->{need(observe(null).state==State.BASE,"not virgin predecessor");source.recheck();return null;});return;
        }
        Path parent=dir.getParent();directory(parent);room(parent,ceiling,oldPin.size);source.recheck();
        Files.createDirectory(dir,PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));syncDir(parent);
        try(FileChannel ch=fresh(dir.resolve("writer.lock"))){ch.force(true);}syncDir(dir);
        locked(()->{
            need(names().equals(Collections.singleton("writer.lock")),"not explicitly created empty store");
            Ref first=new Ref(UUID.randomUUID(),oldPin);object(first,source);
            immutableText(dir.resolve("base.owner"),BASE+first.line());
            immutableText(dir.resolve("bootstrap.next"),ACTIVE+first.line());syncDir(dir);
            source.recheck();room(dir,ceiling,0);
            Files.move(dir.resolve("bootstrap.next"),dir.resolve("active"),ATOMIC_MOVE);syncDir(dir);
            need(observe(null).state==State.BASE,"base commit unverified");return null;
        });
    }
    State inspect(UUID job)throws IOException{return locked(()->observe(Objects.requireNonNull(job)).state);}
    /** Read-only inspection of a base before its first real Pipeline job is claimed. */
    void verifyBase()throws IOException{locked(()->{need(observe(null).state==State.BASE,"not a clean predecessor");return null;});}
    State publish(UUID job,Source source,long ceiling,Check beforePointer)throws IOException{
        Objects.requireNonNull(job);Objects.requireNonNull(source);Objects.requireNonNull(beforePointer);
        return locked(()->{
            Observed initial=observe(job);
            if(initial.state==State.SETTLED||initial.state==State.COMMITTED)return initial.state;
            source.recheck();room(dir,ceiling,initial.state==State.BASE?newPin.size:0L);
            if(initial.state==State.BASE){
                Ref next=new Ref(UUID.randomUUID(),newPin);
                need(!initial.old.id.equals(next.id),"random generation collision");
                object(next,source);
                immutableText(dir.resolve("operation"),OP+job+"\n"+initial.old.line()+next.line());
                immutableText(dir.resolve("pointer.next"),ACTIVE+next.line());syncDir(dir);
            }
            need(observe(job).state==State.STAGED,"stage not pinned");beforePointer.run();
            need(observe(job).state==State.STAGED,"predecessor or candidate changed");room(dir,ceiling,0L);
            source.recheck(); // terminal SQLite or selected legacy authority still held by caller
            Files.move(dir.resolve("pointer.next"),dir.resolve("active"),ATOMIC_MOVE,REPLACE_EXISTING);syncDir(dir);
            State result=observe(job).state;need(result==State.COMMITTED,"pointer commit unverified");return result;
        });
    }
    State settle(UUID job)throws IOException{
        Objects.requireNonNull(job);
        return locked(()->{
            State before=observe(job).state;
            if(before==State.SETTLED)return before;
            need(before==State.COMMITTED,"no committed pointer to settle");
            Files.move(dir.resolve("operation"),dir.resolve("settled"),ATOMIC_MOVE);syncDir(dir);
            State after=observe(job).state;need(after==State.SETTLED,"settlement unverified");return after;
        });
    }
}
