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
 * model hard links, implicit cleanup, production paths or exception-to-rename fallbacks. */
final class PrivateGenerations {
    enum State { BASE, STAGED, COMMITTED, SETTLED, RETIRE_INTENT, RETIRE_UNLINKED, RETIRED }
    interface TraceSink { void stage(String phase); }
    interface CreationStamp { String read(Path path,boolean metadataPair) throws IOException; }
    interface StableStamp { String read(Path path) throws IOException; }
    interface ExternalContext { String read(UUID job) throws IOException; }
    interface RetirementBoundary { void reached(State state) throws IOException; }
    static final class ReadersBusy extends IOException {
        private static final long serialVersionUID=1L;
        ReadersBusy(){super("live generation reader; old bytes kept");}
    }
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
    private final CreationStamp stamps;
    private final StableStamp stableStamps;
    private final ExternalContext external;
    private final TraceSink trace;
    private static final String READY="retire.ready", INTENT="retire.intent", DONE="retired";
    private static final String READERS="readers.lock", WRITER="writer.lock", CREATION="base.creation";
    // Never open and close another descriptor for a locked inode in this JVM: classic POSIX
    // byte-range locks belong to the process, and an unrelated close can release them.
    private static final Set<Path> WRITING=java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static final Map<Path,ReaderGroup> READING=new HashMap<>();
    private static final class ReaderGroup {
        final FileChannel fd; final FileLock lock; int count=1;
        ReaderGroup(FileChannel fd,FileLock lock){this.fd=fd;this.lock=lock;}
    }
    PrivateGenerations(Path dir,Pin oldPin,Pin newPin,CreationStamp stamps,StableStamp stableStamps,
                       ExternalContext external,TraceSink trace) {
        this.dir=Objects.requireNonNull(dir).toAbsolutePath().normalize();this.oldPin=Objects.requireNonNull(oldPin);this.newPin=Objects.requireNonNull(newPin);
        this.stamps=Objects.requireNonNull(stamps);this.stableStamps=Objects.requireNonNull(stableStamps);
        this.external=Objects.requireNonNull(external);this.trace=Objects.requireNonNull(trace);
    }
    // Fixed vocabulary only; never log inputs, paths or exception messages. No diagnostic may authorize a mutation.
    private void phase(String p){try{trace.stage(p);}catch(RuntimeException ignored){}}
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
            for(Path child:stream){need(s.size()<11,"unknown generation inventory");s.add(child.getFileName().toString());}
        }
        return s;
    }
    private Observed observe(UUID job) throws IOException { return observe(job,true); }
    private void validateObject(Ref ref,boolean hash)throws IOException {
        Path p=dir.resolve(ref.object());
        if(hash)pin(p,ref.pin);else {sealed(p);regular(p,ref.pin.size);}
    }
    private String stamp(Path p)throws IOException{
        String value=stamps.read(p,false);
        need(canonicalStamp(value),"missing creation context");return value;
    }
    private static boolean canonicalStamp(String x) {
        if(x==null||!x.matches("(0|[1-9][0-9]{0,18}) [1-9][0-9]{0,18} (0|[1-9][0-9]{0,18}) (0|[1-9][0-9]{0,8})"))return false;
        try{for(String part:x.split(" "))Long.parseLong(part);return true;}catch(NumberFormatException e){return false;}
    }
    private static boolean qualified(String x){
        if(x==null||!x.matches("[1-9][0-9]{0,18} [1-9][0-9]{0,18} [1-9][0-9]{0,18} [1-9][0-9]{0,8} [1-9][0-9]{0,9} (0|[1-9][0-9]{0,9}) [1-9][0-9]{0,9}"))return false;
        try{
            long[] v=Arrays.stream(x.split(" ")).mapToLong(Long::parseLong).toArray();
            return v.length==7&&v[3]<1000000000L&&v[4]<=0xffffffffL&&v[5]<=0xffffffffL&&v[6]<=0xffffffffL;
        }catch(NumberFormatException e){return false;}
    }
    private String stable(Path p)throws IOException{
        String v=stableStamps.read(p);need(qualified(v),"missing qualified original creation identity");return v;
    }
    private String context(UUID job)throws IOException {
        String v=external.read(job);need(v!=null&&v.matches("[a-f0-9]{64}"),"unknown external authority context");return v;
    }
    private String creation(Ref old)throws IOException {
        return "PG-CREATION-1\n"+old.line()+stamp(dir.resolve(old.object()))+"\n"+
            stamp(dir.resolve(READERS))+"\n"+stamp(dir.resolve(WRITER))+"\n"+stable(dir.resolve(old.object()))+"\n";
    }
    private void registered(Ref old,boolean hasBody)throws IOException {
        String[] a=text(dir.resolve(CREATION)).split("\n",-1);
        need(a.length==7&&a[0].equals("PG-CREATION-1")&&(a[1]+"\n").equals(old.line())&&canonicalStamp(a[2])&&qualified(a[5])&&a[6].isEmpty(),"wrong qualified creation receipt");
        need(a[3].equals(stamp(dir.resolve(READERS)))&&a[4].equals(stamp(dir.resolve(WRITER))),"registered mutex replaced");
        if(hasBody) need(a[2].equals(stamp(dir.resolve(old.object())))&&a[5].equals(stable(dir.resolve(old.object()))),"not originally registered predecessor");
    }
    private void lockShape(String name)throws IOException {
        Path p=dir.resolve(name);regular(p,0);
        need(Files.getPosixFilePermissions(p,NOFOLLOW_LINKS).equals(RW),"unknown lock permissions");
    }
    private String receipt(UUID job,Ref old,Ref next){
        return "PG-RETIRE-1\n"+job+"\n"+old.line()+next.line();
    }
    private String issuance(UUID job,Ref next,String marker)throws IOException{
        // Immutable independent registration; the marker's qualified original creation
        // identity remains stable through both atomic renames. Never use equal bytes,
        // inode+mtime, mutable ctime or a generated replacement as its authority.
        return "PG-ISSUANCE-2\n"+job+"\n"+next.line()+stable(dir.resolve(next.object()))+"\n"+
            stamp(dir.resolve(next.object()))+"\n"+stable(dir.resolve(marker))+"\n"+context(job)+"\n";
    }
    private void issued(String marker,UUID job,Ref old,Ref next)throws IOException{
        Path p=dir.resolve(marker);
        need(text(p).equals(receipt(job,old,next))&&
            text(dir.resolve("retire.issuance")).equals(issuance(job,next,marker)),"unissued retirement receipt, successor or context");
    }
    private Observed observe(UUID job,boolean hashActive) throws IOException {
        Set<String> s=names();
        String bo=text(dir.resolve("base.owner"));need(bo.startsWith(BASE),"base receipt absent");
        Ref base=ref(bo.substring(BASE.length()),oldPin);
        Set<String> expected=new HashSet<>(Arrays.asList(WRITER,READERS,CREATION,"base.owner","active"));
        lockShape(WRITER);lockShape(READERS);
        final String active=text(dir.resolve("active"));
        boolean pending=s.contains("operation"),settled=s.contains("settled");
        if(!pending&&!settled){
            expected.add(base.object());
            need(s.equals(expected) && active.equals(ACTIVE+base.line()),"unregistered private inventory or predecessor");
            registered(base,true);validateObject(base,hashActive);return new Observed(State.BASE,base,null);
        }
        need(job!=null && pending!=settled,"ambiguous transaction authority");
        String journal=settled?"settled":"operation";
        String prefix=OP+job+"\n"+base.line(),op=text(dir.resolve(journal));
        need(op.startsWith(prefix),"foreign operation receipt");
        Ref next=ref(op.substring(prefix.length()),newPin);
        need(!next.id.equals(base.id),"generation reused");expected.add(journal);expected.add(next.object());expected.add("retire.issuance");
        boolean staged=active.equals(ACTIVE+base.line());
        if(staged){need(!settled,"old pointer already settled");expected.add("pointer.next");}
        else need(active.equals(ACTIVE+next.line()),"unknown active pointer");
        boolean hasBase=s.contains(base.object());
        String marker=s.contains(DONE)?DONE:s.contains(INTENT)?INTENT:READY;
        expected.add(marker);
        if(hasBase)expected.add(base.object());
        need(s.equals(expected),"unknown or incomplete generation inventory");
        issued(marker,job,base,next);
        State state;
        if(marker.equals(READY)){
            need(hasBase,"unregistered missing predecessor");
            state=settled?State.SETTLED:staged?State.STAGED:State.COMMITTED;
        }else{
            need(settled&&!staged,"retirement has no settled successor");
            if(marker.equals(DONE)){need(!hasBase,"retired name occupied");state=State.RETIRED;}
            else state=hasBase?State.RETIRE_INTENT:State.RETIRE_UNLINKED;
        }
        registered(base,hasBase);
        if(staged)need(text(dir.resolve("pointer.next")).equals(ACTIVE+next.line()),"wrong pending pointer");
        if(hasBase)validateObject(base,hashActive||!staged);
        validateObject(next,hashActive||staged);
        return new Observed(state,base,next);
    }
    private interface Locked<T>{T run() throws IOException;}
    private <T> T locked(Locked<T> body) throws IOException {
        directory(dir);Path lock=dir.resolve(WRITER);lockShape(WRITER);
        // A second same-process descriptor must not drop the first process lock on close.
        need(WRITING.add(dir),"writer busy");
        try(FileChannel ch=FileChannel.open(lock,WRITE,NOFOLLOW_LINKS)){
            FileLock got;
            try{got=ch.tryLock();}catch(OverlappingFileLockException e){throw new IOException("writer busy");}
            need(got!=null,"writer busy");
            try(FileLock lease=got){need(lease.isValid(),"invalid writer lease");return body.run();}
        }finally{WRITING.remove(dir);}
    }
    private Closeable holdReader()throws IOException {
        synchronized(READING){
            ReaderGroup g=READING.get(dir);
            if(g==null){
                FileChannel fd=FileChannel.open(dir.resolve(READERS),READ,NOFOLLOW_LINKS);
                try{
                    FileLock lock=fd.tryLock(0,Long.MAX_VALUE,true);
                    need(lock!=null&&lock.isShared(),"exclusive retirement in progress");
                    g=new ReaderGroup(fd,lock);READING.put(dir,g);
                }catch(IOException|RuntimeException|Error e){try{fd.close();}catch(IOException f){e.addSuppressed(f);}throw e;}
            }else{
                need(g.lock.isValid()&&g.count>0,"invalid reader group");
                g.count=Math.addExact(g.count,1);
            }
            final ReaderGroup group=g;
            return new Closeable(){boolean closed;
                public void close()throws IOException{
                    synchronized(READING){
                        if(closed)return;
                        need(READING.get(dir)==group&&group.count>0,"reader accounting changed");closed=true;
                        if(--group.count==0){
                            try{group.lock.release();group.fd.close();READING.remove(dir);}
                            catch(IOException e){throw new IOException("cannot release reader group safely",e);}
                        }
                    }
                }
            };
        }
    }
    private Closeable noReaders()throws IOException {
        synchronized(READING){
            if(READING.containsKey(dir))throw new ReadersBusy();
            FileChannel fd=FileChannel.open(dir.resolve(READERS),READ,WRITE,NOFOLLOW_LINKS);
            try{
                FileLock lock=fd.tryLock();
                if(lock==null)throw new ReadersBusy();
                return ()->{try{lock.release();}finally{fd.close();}};
            }catch(IOException|RuntimeException|Error e){try{fd.close();}catch(IOException f){e.addSuppressed(f);}throw e;}
        }
    }
    static final class ReadLease<T extends Closeable> implements Closeable {
        private final T value; private final Closeable guard; private boolean closed;
        ReadLease(T value,Closeable guard){this.value=value;this.guard=guard;}
        T value(){return value;}
        public synchronized void close()throws IOException {
            if(closed)return;
            // If the descriptor cannot be closed, never claim that the reader is gone.
            value.close();guard.close();closed=true;
        }
    }
    private static Ref active(Observed o) {
        return o.state==State.BASE||o.state==State.STAGED?o.old:o.next;
    }
    /** The selection linearizes under the same cooperative writer lock as publication.
     * Hash inactive objects independently; the trusted opener hashes the selected object on
     * the one retained descriptor. The lock is released before the consumer works, and this
     * read lease blocks explicit retirement until the caller releases its descriptor. */
    <T extends Closeable> ReadLease<T> openActive(UUID job,Opener<T> acquire)throws IOException {
        Objects.requireNonNull(job);Objects.requireNonNull(acquire);
        final class Handoff {ReadLease<T> value;}
        Handoff handoff=new Handoff();
        try {return locked(()->{
            Observed before=observe(job,false);Ref selected=active(before);
            Closeable guard=holdReader();T value=null;
            try {
                value=acquire.open(dir.resolve(selected.object()),selected.pin.size,selected.pin.hex);
                need(value!=null,"no verified read handle");
                Observed after=observe(job,false);
                need(before.state==after.state&&before.old.line().equals(after.old.line())&&
                    Objects.equals(before.next==null?null:before.next.line(),after.next==null?null:after.next.line())&&
                    selected.line().equals(active(after).line()),"active generation changed during acquisition");
                handoff.value=new ReadLease<>(value,guard);return handoff.value;
            }catch(IOException|RuntimeException|Error e){
                try{if(value!=null)value.close();guard.close();}catch(IOException|RuntimeException f){e.addSuppressed(f);}
                throw e;
            }
        });}catch(IOException|RuntimeException|Error e){
            // A filesystem failure releasing the writer fence after acquisition must not
            // silently discard a successfully created lease.
            if(handoff.value!=null)try{handoff.value.close();}catch(IOException|RuntimeException f){e.addSuppressed(f);}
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
    void bootstrap(Source source,long ceiling)throws IOException{bootstrap(source,ceiling,true);}
    void bootstrapFresh(Source source,long ceiling)throws IOException{bootstrap(source,ceiling,false);}
    private void bootstrap(Source source,long ceiling,boolean allowExistingBase)throws IOException{
        Objects.requireNonNull(source);
        if(present(dir)){
            need(allowExistingBase,"fresh registration cannot reuse an existing base");
            locked(()->{need(observe(null).state==State.BASE,"not virgin predecessor");source.recheck();return null;});return;
        }
        phase("BASE_PARENT_BEGIN");Path parent=dir.getParent();directory(parent);room(parent,ceiling,oldPin.size);source.recheck();phase("BASE_PARENT_VERIFIED");
        phase("BASE_DIR_CREATE");Files.createDirectory(dir,PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));syncDir(parent);phase("BASE_DIR_SYNCED");
        try(FileChannel ch=fresh(dir.resolve(WRITER))){ch.force(true);}
        try(FileChannel ch=fresh(dir.resolve(READERS))){ch.force(true);}syncDir(dir);
        phase("BASE_LOCKS_SYNCED");locked(()->{
            need(names().equals(new HashSet<>(Arrays.asList(WRITER,READERS))),"not explicitly created empty store");
            phase("BASE_OBJECT_BEGIN");Ref first=new Ref(UUID.randomUUID(),oldPin);object(first,source);phase("BASE_OBJECT_VERIFIED");
            phase("BASE_CREATION_BEGIN");immutableText(dir.resolve(CREATION),creation(first));phase("BASE_CREATION_WRITTEN");
            immutableText(dir.resolve("base.owner"),BASE+first.line());
            immutableText(dir.resolve("bootstrap.next"),ACTIVE+first.line());syncDir(dir);
            phase("BASE_POINTER_STAGED");source.recheck();room(dir,ceiling,0);
            Files.move(dir.resolve("bootstrap.next"),dir.resolve("active"),ATOMIC_MOVE);syncDir(dir);
            phase("BASE_POINTER_SWITCHED");need(observe(null).state==State.BASE,"base commit unverified");return null;
        });
    }
    State inspect(UUID job)throws IOException{return locked(()->observe(Objects.requireNonNull(job)).state);}
    /** A follow-on synthetic fixture may depend only on the fully validated, original
     * RETIRED state. Binding is evidence for reading/copying, never for deleting its source. */
    String retiredBinding(UUID job)throws IOException{
        return locked(()->{
            Observed state=observe(Objects.requireNonNull(job));
            need(state.state==State.RETIRED,"prior registered retirement not finished");
            String raw="PG-RETIRED-BINDING-1\n"+job+"\n"+state.next.line()+
                text(dir.resolve(CREATION))+text(dir.resolve("retire.issuance"))+text(dir.resolve(DONE));
            return hex(sha().digest(raw.getBytes(StandardCharsets.US_ASCII)));
        });
    }
    /** Read-only inspection of a base before its first real Pipeline job is claimed. */
    void verifyBase()throws IOException{locked(()->{need(observe(null).state==State.BASE,"not a clean predecessor");return null;});}
    State publish(UUID job,Source source,long ceiling,Check beforePointer)throws IOException{
        Objects.requireNonNull(job);Objects.requireNonNull(source);Objects.requireNonNull(beforePointer);
        phase("PUB_ENTRY");
        try{return locked(()->{
            phase("PUB_LOCKED");phase("PUB_OBSERVE_BEGIN");
            Observed initial=observe(job);phase("PUB_OBSERVED_"+initial.state.name());
            if(initial.state!=State.BASE&&initial.state!=State.STAGED)return initial.state;
            phase("PUB_SOURCE_RECHECK");source.recheck();
            phase("PUB_CAPACITY");room(dir,ceiling,initial.state==State.BASE?newPin.size:0L);
            if(initial.state==State.BASE){
                Ref next=new Ref(UUID.randomUUID(),newPin);
                need(!initial.old.id.equals(next.id),"random generation collision");
                phase("PUB_CANDIDATE_BEGIN");object(next,source);phase("PUB_CANDIDATE_VERIFIED");
                phase("PUB_OPERATION_BEGIN");immutableText(dir.resolve("operation"),OP+job+"\n"+initial.old.line()+next.line());phase("PUB_OPERATION_WRITTEN");
                phase("PUB_READY_BEGIN");immutableText(dir.resolve(READY),receipt(job,initial.old,next));phase("PUB_READY_WRITTEN");
                phase("PUB_WITNESS_CHECK_BEGIN");String registered=issuance(job,next,READY);
                phase("PUB_WITNESS_VERIFIED");
                phase("PUB_ISSUANCE_BEGIN");immutableText(dir.resolve("retire.issuance"),registered);phase("PUB_ISSUANCE_WRITTEN");
                phase("PUB_POINTER_NEXT_BEGIN");immutableText(dir.resolve("pointer.next"),ACTIVE+next.line());phase("PUB_POINTER_NEXT_WRITTEN");
                phase("PUB_STAGE_SYNC_BEGIN");syncDir(dir);phase("PUB_STAGE_SYNCED");
            }
            phase("PUB_STAGE_VERIFY_BEGIN");need(observe(job).state==State.STAGED,"stage not pinned");phase("PUB_STAGE_VERIFIED");
            phase("PUB_WAIT_BEGIN");beforePointer.run();phase("PUB_WAIT_RETURN");
            phase("PUB_FINAL_VERIFY_BEGIN");need(observe(job).state==State.STAGED,"predecessor or candidate changed");room(dir,ceiling,0L);phase("PUB_FINAL_VERIFY_OK");
            phase("PUB_FINAL_SOURCE_RECHECK");source.recheck(); // terminal SQLite or selected legacy authority still held by caller
            phase("PUB_SWITCH_BEGIN");Files.move(dir.resolve("pointer.next"),dir.resolve("active"),ATOMIC_MOVE,REPLACE_EXISTING);phase("PUB_SWITCH_MOVED");
            syncDir(dir);phase("PUB_SWITCH_SYNCED");
            State result=observe(job).state;need(result==State.COMMITTED,"pointer commit unverified");phase("PUB_COMMITTED");return result;
        });}catch(IOException|RuntimeException e){phase("PUB_FAILED");throw e;}
    }
    /** The only destructive route. Caller opts in on every cold continuation. Under cooperative
     * admission, archived terminal authority, slot writer and exclusive reader lock, advance only
     * an issued marker. Never derive a deletion path from user input or discover candidates by scan.
     * A process death only drops kernel locks; cold observe/open never move, delete or publish. */
    State retire(UUID job,Check authority,RetirementBoundary boundary)throws IOException {
        Objects.requireNonNull(job);Objects.requireNonNull(authority);Objects.requireNonNull(boundary);
        phase("RET_ENTRY");
        try{return locked(()->{
            phase("RET_LOCKED");Observed start=observe(job);phase("RET_OBSERVED_"+start.state.name());
            need(start.state==State.SETTLED||start.state==State.RETIRE_INTENT||
                start.state==State.RETIRE_UNLINKED||start.state==State.RETIRED,"no settled successor");
            if(start.state==State.RETIRED){authority.run();return State.RETIRED;}
            phase("RET_EXCLUSIVE_BEGIN");
            try(Closeable guard=noReaders()){
                phase("RET_EXCLUSIVE_ACQUIRED");
                // Referencing guard makes the lifetime explicit, also for strict javac resource lint.
                need(guard!=null,"missing retirement exclusivity");
                State current=start.state;
                if(current==State.SETTLED){
                    phase("RET_INTENT_AUTHORITY");authority.run();need(observe(job).state==State.SETTLED,"settlement changed");
                    phase("RET_INTENT_MOVE");Files.move(dir.resolve(READY),dir.resolve(INTENT),ATOMIC_MOVE);syncDir(dir);phase("RET_INTENT_SYNCED");
                    current=observe(job).state;need(current==State.RETIRE_INTENT,"intent not durable");phase("RET_INTENT_VERIFIED");boundary.reached(current);
                }
                if(current==State.RETIRE_INTENT){
                    phase("RET_UNLINK_AUTHORITY");authority.run();Observed verified=observe(job);
                    need(verified.state==State.RETIRE_INTENT&&verified.old.id.equals(start.old.id)&&
                        verified.next.id.equals(start.next.id)&&!verified.old.id.equals(active(verified).id),"unregistered cleanup target");
                    // The canonical registered old name is the only path ever removed.
                    phase("RET_UNLINK_BEGIN");Files.delete(dir.resolve(verified.old.object()));syncDir(dir);phase("RET_UNLINK_SYNCED");
                    current=observe(job).state;need(current==State.RETIRE_UNLINKED,"target not unlinked");phase("RET_UNLINK_VERIFIED");boundary.reached(current);
                }
                if(current==State.RETIRE_UNLINKED){
                    phase("RET_FINAL_AUTHORITY");authority.run();need(observe(job).state==State.RETIRE_UNLINKED,"unlinked state changed");
                    phase("RET_FINAL_MOVE");Files.move(dir.resolve(INTENT),dir.resolve(DONE),ATOMIC_MOVE);syncDir(dir);phase("RET_FINAL_SYNCED");
                    current=observe(job).state;need(current==State.RETIRED,"retirement not committed");phase("RET_FINAL_VERIFIED");boundary.reached(current);
                }
                return current;
            }
        });}catch(IOException|RuntimeException e){phase("RET_FAILED");throw e;}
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
