package com.studiosubtitle;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.*;

/**
 * Unwired, cooperative, single-volume rolling ownership primitive. No origin URLs, Android
 * service, destructive recovery, model paths, unlink, rename or catalog policy. Enroll only
 * in a fresh, independently authorized namespace. Every call also requires the caller's
 * original admission/job fence. A cold lookup is strictly read-only.
 */
final class RollingBanks {
    interface Evidence {
        // Independently revalidate the original selected job, terminal proof and legacy lease.
        String origin() throws IOException;
        // Original dev/ino/birth seconds/nanos/generation/uid/fs type of this ordinary file.
        String stable(Path p) throws IOException;
        // Path-only, no open/close: dev ino ctimeSeconds ctimeNanos. One link, same UID.
        String change(Path p) throws IOException;
    }
    interface Source { InputStream open() throws IOException; } // pinned, repeatable, caller-owned
    interface Terminal extends Source { String binding() throws IOException; } // under original immutable job lease
    static final class Pin {
        final long size; final String sha;
        Pin(long n,String s) throws IOException {require(n>0&&hex64(s),"invalid pinned source");size=n;sha=s;}
    }
    static final class Ticket {
        final long epoch; final String key; final Pin pin;
        Ticket(Page p){epoch=p.epoch;key=p.key;pin=p.pin;}
    }
    static final String DIRECTORY="studio-epoch-banks", ENROLLMENT="studio-epoch-enrollment";
    static final int PAGE=512;
    private static final String ZERO="0000000000000000000000000000000000000000000000000000000000000000";
    private static final String[] OBJECTS={"bank0","bank1","page0","page1","readers","intent","permit"};
    private static final Set<String> NAMES=Collections.unmodifiableSet(new HashSet<>(Arrays.asList(OBJECTS)));
    private static final Set<PosixFilePermission> DIR=PosixFilePermissions.fromString("rwx------"),
        RW=PosixFilePermissions.fromString("rw-------"),RO=PosixFilePermissions.fromString("r--------");
    private static final Set<Path> LOCAL=ConcurrentHashMap.newKeySet();
    private final Path root,d,seal,guard,intent,permit; private final Evidence evidence; private final long max;
    RollingBanks(Path privateRoot,long maximumBodyBytes,Evidence e)throws IOException{
        require(maximumBodyBytes>0&&maximumBodyBytes<=(Long.MAX_VALUE-4L*PAGE-2048)/2,"invalid capacity");
        root=privateRoot.toRealPath(); d=root.resolve(DIRECTORY);seal=root.resolve(ENROLLMENT);guard=d.resolve("readers");
        intent=d.resolve("intent");permit=d.resolve("permit");
        max=maximumBodyBytes;evidence=Objects.requireNonNull(e);
    }
    private static boolean hex64(String x){return x!=null&&x.matches("[0-9a-f]{64}");}
    static void require(boolean pass,String why)throws IOException{if(!pass)throw new IOException(why);}
    private static MessageDigest hash(){try{return MessageDigest.getInstance("SHA-256");}catch(NoSuchAlgorithmException e){throw new AssertionError(e);}}
    static String digest(byte[] b){return hex(hash().digest(b));}
    private static String hex(byte[] bytes){StringBuilder s=new StringBuilder(bytes.length*2);
        for(byte b:bytes)s.append(Character.forDigit((b&255)>>>4,16)).append(Character.forDigit(b&15,16));return s.toString();}
    private static byte[] ascii(String s){return s.getBytes(StandardCharsets.US_ASCII);}
    private static String sum(String s){return digest(ascii(s));}
    private static BasicFileAttributes stat(Path p)throws IOException{return Files.readAttributes(p,BasicFileAttributes.class,NOFOLLOW_LINKS);}
    private static boolean exists(Path p)throws IOException{try{stat(p);return true;}catch(NoSuchFileException e){return false;}}
    private static FileChannel create(Path p)throws IOException{
        return FileChannel.open(p,new HashSet<OpenOption>(Arrays.asList(CREATE_NEW,WRITE,NOFOLLOW_LINKS)),PosixFilePermissions.asFileAttribute(RW));
    }
    private static void bytes(FileChannel fd,byte[] data)throws IOException{
        ByteBuffer b=ByteBuffer.wrap(data);while(b.hasRemaining())require(fd.write(b)>0,"short write");
    }
    private static void forceDir(Path p)throws IOException{try(FileChannel c=FileChannel.open(p,READ,NOFOLLOW_LINKS)){c.force(true);}}
    private static byte[] bounded(Path p,int max)throws IOException{
        BasicFileAttributes s=stat(p);require(s.isRegularFile()&&s.size()>=0&&s.size()<=max,"invalid metadata size");
        byte[] b=new byte[(int)s.size()];try(DataInputStream in=new DataInputStream(Files.newInputStream(p,READ,NOFOLLOW_LINKS))){
            in.readFully(b);require(in.read()==-1,"metadata changed");}return b;
    }
    private Path bank(int i){return d.resolve("bank"+i);}
    private Path page(int i){return d.resolve("page"+i);}
    private static void regular(Path p,Set<PosixFilePermission> mode)throws IOException{
        require(stat(p).isRegularFile()&&Files.getPosixFilePermissions(p,NOFOLLOW_LINKS).equals(mode),"unknown file mode");
    }
    private static String[] fields(String value,int count)throws IOException {
        require(value!=null&&value.length()<=192,"missing physical identity");String[] f=value.split(" ",-1);
        require(f.length==count,"invalid physical identity");
        try{for(String v:f)require(Long.parseLong(v)>=0&&Long.toString(Long.parseLong(v)).equals(v),"invalid physical identity");}
        catch(NumberFormatException ex){throw new IOException("invalid physical identity",ex);}return f;
    }
    private String stable(Path p)throws IOException{
        String x=evidence.stable(p);String[] f=fields(x,7);
        require(!"0".equals(f[0])&&!"0".equals(f[1])&&!"0".equals(f[2])&&Long.parseLong(f[3])>0&&Long.parseLong(f[3])<1000000000L
            &&Long.parseLong(f[4])>0&&Long.parseLong(f[4])<=0xffffffffL&&Long.parseLong(f[5])<=0xffffffffL&&"61267".equals(f[6]),"unqualified creation identity");return x;
    }
    private String changed(Path p)throws IOException{
        String x=evidence.change(p);String[] f=fields(x,4);
        require(!"0".equals(f[0])&&!"0".equals(f[1])&&!"0".equals(f[2])&&Long.parseLong(f[3])<1000000000L,"unqualified change stamp");return x;
    }
    private static boolean after(String x,String old)throws IOException{
        String[] a=fields(x,4),b=fields(old,4);
        long s=Long.parseLong(a[2]),t=Long.parseLong(b[2]);
        return a[0].equals(b[0])&&a[1].equals(b[1])&&(s>t||s==t&&Long.parseLong(a[3])>Long.parseLong(b[3]));
    }
    private void namespace()throws IOException{
        require(stat(d).isDirectory()&&Files.getPosixFilePermissions(d,NOFOLLOW_LINKS).equals(DIR),"unqualified bank directory");
        Set<String> seen=new HashSet<>();try(DirectoryStream<Path> stream=Files.newDirectoryStream(d)){
            for(Path x:stream) require(NAMES.contains(x.getFileName().toString())&&seen.add(x.getFileName().toString()),"unknown bank stage");
        }require(seen.equals(NAMES),"incomplete bank namespace");
        for(String n:OBJECTS)regular(d.resolve(n),RW);require(stat(guard).size()==0,"unexpected reader fence");
    }
    private void outer()throws IOException{
        try(DirectoryStream<Path> s=Files.newDirectoryStream(root,"studio-epoch-*")){
            for(Path x:s)require(x.equals(d)||x.equals(seal),"unknown bank enrollment");
        }
    }
    // Bound to a different namespace than every original, catalog and terminal-DB path.
    private String header()throws IOException{
        outer();namespace();String origin=evidence.origin();require(hex64(origin),"unqualified original");
        StringBuilder h=new StringBuilder("ROLL-ENROLL-2\n").append(origin).append('\n').append(max).append('\n');
        Set<String> all=new HashSet<>();String dev=null;
        for(Path p:Arrays.asList(seal,bank(0),bank(1),page(0),page(1),guard,intent,permit)){
            // Never open/close the reader-lock inode to get a creation stamp: POSIX record
            // locks are process-associated. Its path-only change witness is fixed at issuance.
            String s=p.equals(guard)?changed(p):stable(p);String[] f=s.split(" ");
            if(dev==null)dev=f[0];require(dev.equals(f[0])&&all.add(f[0]+":"+f[1]),"aliased bank object");
            h.append(s).append('\n');
        }return h.toString();
    }
    private static final class Reg {
        final String scope;final String[] genesis;
        Reg(String h,String[] g){scope=sum(h);genesis=g;}
    }
    private Reg registration()throws IOException{
        regular(seal,RO);String h=header(),raw=new String(bounded(seal,2048),StandardCharsets.US_ASCII);
        require(raw.startsWith(h),"different physical enrollment or origin");String[] g=raw.substring(h.length()).split("\n",-1);
        require(g.length==7&&g[6].isEmpty(),"incomplete enrollment");for(int i=0;i<6;i++)require(hex64(g[i]),"incomplete genesis witness");return new Reg(h,g);
    }
    private static final class Page {
        final long epoch;final Pin pin;final String id,bodyStamp,prev,prevStamp,scope,key;
        final byte[] data;
        Page(String scope,long n,String id,Pin pin,String bs,String prev,String ps)throws IOException{
            require(hex64(scope)&&n>=0&&hex64(bs)&&hex64(prev)&&hex64(ps),"unknown page fields");
            try{require(UUID.fromString(id).toString().equals(id),"noncanonical generation");}catch(IllegalArgumentException ex){throw new IOException("invalid generation",ex);}
            this.scope=scope;epoch=n;this.id=id;this.pin=pin;bodyStamp=bs;this.prev=prev;prevStamp=ps;
            byte[] prefix=ascii("ROLL-PAGE-1\n"+scope+"\n"+n+"\n"+id+"\n"+pin.size+"\n"+pin.sha+"\n"+bs+"\n"+prev+"\n"+ps+"\n");
            require(prefix.length<PAGE-32,"oversize page");data=new byte[PAGE];System.arraycopy(prefix,0,data,0,prefix.length);
            byte[] check=hash().digest(Arrays.copyOf(data,PAGE-32));System.arraycopy(check,0,data,PAGE-32,32);key=digest(data);
        }
        static Page parse(byte[] b,String scope,int index)throws IOException{
            require(b.length==PAGE,"partial page");int end=0;while(end<PAGE-32&&b[end]!=0)end++;
            String[] v=new String(b,0,end,StandardCharsets.US_ASCII).split("\n",-1);
            require(v.length==10&&v[0].equals("ROLL-PAGE-1")&&v[1].equals(scope)&&v[9].isEmpty(),"foreign page");
            try{
                Page p=new Page(scope,Long.parseLong(v[2]),v[3],new Pin(Long.parseLong(v[4]),v[5]),v[6],v[7],v[8]);
                require((p.epoch&1)==index&&Arrays.equals(b,p.data),"torn or noncanonical page");return p;
            }catch(NumberFormatException e){throw new IOException("invalid page counter",e);}
        }
    }
    private void transfer(InputStream in,Pin pin,OutputStream out)throws IOException{
        require(pin.size<=max,"pin exceeds bank limit");MessageDigest h=hash();byte[] b=new byte[8192];long count=0;
        while(count<pin.size){int n=in.read(b,0,(int)Math.min(b.length,pin.size-count));require(n>0,"incomplete source");h.update(b,0,n);if(out!=null)out.write(b,0,n);count+=n;}
        require(in.read()==-1&&hex(h.digest()).equals(pin.sha),"source bytes differ from pin");
    }
    private void verifyInput(Source s,Pin pin)throws IOException{try(InputStream in=s.open()){transfer(in,pin,null);}}
    private void copy(int ix,Source source,Pin pin)throws IOException{
        try(InputStream in=source.open();FileChannel c=FileChannel.open(bank(ix),WRITE,NOFOLLOW_LINKS)){
            transfer(in,pin,Channels.newOutputStream(c));c.truncate(pin.size);c.force(true);
        }
        // Reopen and hash actual durable bytes before minting authority to select them.
        try(InputStream in=Files.newInputStream(bank(ix),READ,NOFOLLOW_LINKS)){transfer(in,pin,null);}
    }
    private static void writeBlock(Path path,byte[] data)throws IOException{
        require(data.length==PAGE,"not a control block");
        try(FileChannel fd=FileChannel.open(path,WRITE,NOFOLLOW_LINKS)){bytes(fd,data);fd.truncate(PAGE);fd.force(true);}
        require(Arrays.equals(bounded(path,PAGE),data),"control block readback differs");
    }
    private void writePage(int i,Page p)throws IOException{writeBlock(page(i),p.data);}
    // The fresh enrollment capability is never inferred from absent or damaged rolling pages.
    Ticket fresh(Pin first,Source source)throws IOException{
        outer();require(!exists(d)&&!exists(seal),"never adopt existing enrollment");String origin=evidence.origin();require(hex64(origin),"unknown original");verifyInput(source,first);
        Files.createDirectory(d,PosixFilePermissions.asFileAttribute(DIR));
        for(String n:OBJECTS)try(FileChannel f=create(d.resolve(n))){f.force(true);}
        try(FileChannel receipt=create(seal)){
            String h=header();require(h.startsWith("ROLL-ENROLL-2\n"+origin+"\n"),"origin changed");
            copy(0,source,first);Page p=new Page(sum(h),0,UUID.randomUUID().toString(),first,sum(changed(bank(0))),ZERO,ZERO);
            writePage(0,p);require(h.equals(header()),"initial context changed");
            String tail=p.key+"\n"+sum(changed(page(0)))+"\n"+sum(changed(bank(1)))+"\n"+sum(changed(page(1)))+"\n"+sum(changed(intent))+"\n"+sum(changed(permit))+"\n";
            byte[] data=ascii(h+tail);require(data.length<=2048,"oversize enrollment");bytes(receipt,data);
            receipt.force(true);forceDir(d);forceDir(root);
            Files.setPosixFilePermissions(seal,RO);receipt.force(true);
        }forceDir(d);forceDir(root);return inspect();
    }
    private final class Guard implements Closeable {
        final FileChannel fd;final FileLock lock;
        Guard(FileChannel c,FileLock f){fd=c;lock=f;}
        public void close()throws IOException{try{lock.release();}finally{try{fd.close();}finally{LOCAL.remove(guard);}}}
    }
    private Guard lock(boolean shared)throws IOException{
        registration();require(LOCAL.add(guard),"reader or writer busy");
        FileChannel c=null;boolean success=false;
        try{
            c=FileChannel.open(guard,shared?READ:WRITE,NOFOLLOW_LINKS);FileLock l;
            try{l=c.tryLock(0L,Long.MAX_VALUE,shared);}catch(OverlappingFileLockException e){throw new IOException("reader or writer busy",e);}
            require(l!=null&&(!shared||l.isShared()),"reader or writer busy");registration();success=true;return new Guard(c,l);
        }finally{if(!success)try{if(c!=null)c.close();}finally{LOCAL.remove(guard);}}
    }
    private Page observePages()throws IOException{
        Reg r=registration();Page[] p=new Page[2];String[] changes=new String[2];
        for(int i=0;i<2;i++){
            changes[i]=changed(page(i));byte[] b=bounded(page(i),PAGE);
            if(i==1&&b.length==0){
                require(stat(bank(i)).size()==0&&sum(changed(bank(i))).equals(r.genesis[2])&&sum(changes[i]).equals(r.genesis[3]),"unissued blank stage");continue;
            }
            p[i]=Page.parse(b,r.scope,i);require(p[i].pin.size<=max&&stat(bank(i)).size()==p[i].pin.size&&sum(changed(bank(i))).equals(p[i].bodyStamp),"bank identity or extent differs");
            try(InputStream in=Files.newInputStream(bank(i),READ,NOFOLLOW_LINKS)){transfer(in,p[i].pin,null);}
            if(p[i].epoch==0)require(p[i].prev.equals(ZERO)&&p[i].prevStamp.equals(ZERO)&&p[i].key.equals(r.genesis[0])&&sum(changes[i]).equals(r.genesis[1]),"genesis replay");
        }
        if(p[1]==null){require(p[0].epoch==0,"missing predecessor");return p[0];}
        int ni=p[0].epoch>p[1].epoch?0:1,oi=1-ni;Page newer=p[ni],older=p[oi];
        require(newer.epoch>0&&newer.epoch-1==older.epoch&&!newer.id.equals(older.id)&&newer.prev.equals(older.key)
            &&newer.prevStamp.equals(sum(changes[oi])),"not the issued predecessor");return newer;
    }
    // intent and permit have independently enrolled permanent inodes. Never unlink, rename,
    // re-create or infer either on recovery. CRC-like hashes detect mistakes, not hostile writers.
    private static byte[] word(String name){return Arrays.copyOf(ascii(name),16);}
    private static byte[] unhex(String s)throws IOException{
        require(hex64(s),"invalid digest");byte[] b=new byte[32];
        for(int i=0;i<32;i++)b[i]=(byte)Integer.parseInt(s.substring(i*2,i*2+2),16);return b;
    }
    private static String takeHash(ByteBuffer b){byte[] v=new byte[32];b.get(v);return hex(v);}
    private static void packHash(ByteBuffer b,String v)throws IOException{b.put(unhex(v));}
    private static byte[] finishBlock(ByteBuffer b){
        byte[] a=b.array();byte[] h=hash().digest(Arrays.copyOf(a,PAGE-32));System.arraycopy(h,0,a,PAGE-32,32);return a;
    }
    private static void putStamp(ByteBuffer b,String stamp)throws IOException{
        for(String f:fields(stamp,4))b.putLong(Long.parseLong(f));
    }
    private static String takeStamp(ByteBuffer b){return b.getLong()+" "+b.getLong()+" "+b.getLong()+" "+b.getLong();}
    private static final class Intent {
        final String scope,parent,parentStamp,otherPage,otherStamp,oldBody,oldIntent,oldPermit,source,id,key;
        final long epoch;final int to;final Pin pin;final byte[] data;
        Intent(String scope,long epoch,int to,String parent,String parentStamp,String otherPage,String otherStamp,
                String oldBody,Pin pin,String source,UUID id,String oldIntent,String oldPermit)throws IOException{
            require(epoch>=0&&epoch<Long.MAX_VALUE&&to==1-(int)(epoch&1)&&id!=null,"invalid intent destination");
            this.scope=scope;this.epoch=epoch;this.to=to;this.parent=parent;this.parentStamp=parentStamp;
            this.otherPage=otherPage;this.otherStamp=otherStamp;this.oldBody=oldBody;this.pin=pin;this.source=source;this.id=id.toString();this.oldIntent=oldIntent;this.oldPermit=oldPermit;
            ByteBuffer b=ByteBuffer.allocate(PAGE);b.put(word("ROLL-INTENT-1"));packHash(b,scope);b.putLong(epoch);b.putInt(to);
            for(String s:Arrays.asList(parent,parentStamp,otherPage,otherStamp))packHash(b,s);
            putStamp(b,oldBody);b.putLong(pin.size);packHash(b,pin.sha);packHash(b,source);
            b.putLong(id.getMostSignificantBits());b.putLong(id.getLeastSignificantBits());putStamp(b,oldIntent);putStamp(b,oldPermit);data=finishBlock(b);key=digest(data);
        }
        static Intent parse(byte[] data)throws IOException{
            require(data.length==PAGE,"missing or torn intent");ByteBuffer b=ByteBuffer.wrap(data);b.position(16);
            String scope=takeHash(b);long e=b.getLong();int to=b.getInt();String parent=takeHash(b),ps=takeHash(b),other=takeHash(b),os=takeHash(b);
            String old=takeStamp(b);
            Pin pin=new Pin(b.getLong(),takeHash(b));String src=takeHash(b);UUID id=new UUID(b.getLong(),b.getLong());
            Intent t=new Intent(scope,e,to,parent,ps,other,os,old,pin,src,id,takeStamp(b),takeStamp(b));
            require(Arrays.equals(data,t.data),"invalid intent");return t;
        }
    }
    private static byte[] witness(String scope,String key,String stamp)throws IOException{
        ByteBuffer b=ByteBuffer.allocate(PAGE);b.put(word("ROLL-PERMIT-1"));packHash(b,scope);packHash(b,key);packHash(b,sum(stamp));return finishBlock(b);
    }
    private static final class Issued {
        final Intent request;final String ticket;
        Issued(Intent request,String ticket){this.request=request;this.ticket=ticket;}
    }
    // Must have shared or exclusive bank guard. Never attempts to make a receipt match.
    private Issued issued(Reg r)throws IOException{
        byte[] data=bounded(intent,PAGE),authority=bounded(permit,PAGE);
        if(data.length==0&&authority.length==0){
            require(sum(changed(intent)).equals(r.genesis[4])&&sum(changed(permit)).equals(r.genesis[5]),"lost intent issuance");
            return null;
        }
        Intent t=Intent.parse(data);require(t.scope.equals(r.scope)&&t.pin.size<=max,"foreign intent");
        String ic=changed(intent),pc=changed(permit);
        require(after(ic,t.oldIntent)&&after(pc,t.oldPermit)&&Arrays.equals(authority,witness(r.scope,t.key,ic)),"unissued or copied intent");
        // Explicit retry tickets identify this issuance, not just a file or an active generation.
        return new Issued(t,sum("ROLL-RETRY-1\n"+digest(authority)+"\n"+pc+"\n"));
    }
    private void issue(Intent t)throws IOException{
        String ic=changed(intent),pc=changed(permit);
        require(ic.equals(t.oldIntent)&&pc.equals(t.oldPermit),"issuance changed");writeBlock(intent,t.data);String stamped=changed(intent);
        require(after(stamped,ic),"insufficient intent clock");
        writeBlock(permit,witness(t.scope,t.key,stamped));require(after(changed(permit),pc),"insufficient permit clock");
    }
    private Page observe()throws IOException{
        Reg r=registration();Page p=observePages();Issued a=issued(r);
        if(a==null){require(p.epoch==0,"missing committed intent");return p;}
        Intent t=a.request;
        require(p.epoch==t.epoch+1&&(p.epoch&1)==t.to&&p.scope.equals(t.scope)&&p.prev.equals(t.parent)
            &&p.prevStamp.equals(t.parentStamp)&&p.id.equals(t.id)&&p.pin.size==t.pin.size&&p.pin.sha.equals(t.pin.sha),
            "pending or stale intent");return p;
    }
    // When one raw bank is dirty, never infer an active from file length, larger epoch,
    // or the file that happens to hash correctly. Recheck the exact externally enrolled
    // scope, the issued parent ticket/stamp/body, and the unchanged old target receipt.
    private Issued pendingLocked()throws IOException{
        Reg r=registration();Issued a=issued(r);require(a!=null,"no issued intent");Intent t=a.request;int sel=1-t.to;
        byte[] raw=bounded(page(sel),PAGE);Page parent=Page.parse(raw,r.scope,sel);
        require(parent.key.equals(t.parent)&&parent.epoch==t.epoch&&sum(changed(page(sel))).equals(t.parentStamp)
            &&parent.pin.size<=max&&stat(bank(sel)).size()==parent.pin.size&&sum(changed(bank(sel))).equals(parent.bodyStamp),
            "stale intent parent");
        if(t.epoch==0)require(parent.prev.equals(ZERO)&&parent.prevStamp.equals(ZERO)&&parent.key.equals(r.genesis[0])
            &&t.parentStamp.equals(r.genesis[1]),"changed genesis parent");
        try(InputStream in=Files.newInputStream(bank(sel),READ,NOFOLLOW_LINKS)){transfer(in,parent.pin,null);}
        require(digest(bounded(page(t.to),PAGE)).equals(t.otherPage)&&sum(changed(page(t.to))).equals(t.otherStamp),
            "target receipt already published, torn or changed");
        String now=changed(bank(t.to));long size=stat(bank(t.to)).size();
        require(size>=0&&size<=max&&(now.equals(t.oldBody)||after(now,t.oldBody)),"unqualified target bank");
        return a;
    }
    private String sourceId(Terminal t)throws IOException{
        String s=t.binding();require(hex64(s)&&!ZERO.equals(s),"unqualified terminal source");return s;
    }
    private static boolean equalPin(Pin a,Pin b){return a.size==b.size&&a.sha.equals(b.sha);}
    private Ticket finishIssued(Issued a,Pin pin,Source input,Terminal terminal)throws IOException{
        Intent t=a.request;require(equalPin(pin,t.pin)&&(terminal==null?t.source.equals(ZERO):sourceId(terminal).equals(t.source)),
            "different terminal source or pin");
        // Fully copy and re-read this one explicitly issued inactive bank. Independent
        // verification of the complete input happened BEFORE this function on start/retry.
        copy(t.to,input,pin);String body=changed(bank(t.to));require(after(body,t.oldBody),"insufficient body change clock");
        require(pendingLocked().ticket.equals(a.ticket)&&(terminal==null||sourceId(terminal).equals(t.source)),
            "intent or terminal changed before publication");
        Page next=new Page(t.scope,t.epoch+1,t.id,t.pin,sum(body),t.parent,t.parentStamp);
        writePage(t.to,next);require(observe().key.equals(next.key),"unqualified new head");return new Ticket(next);
    }
    // Retirement is narrower than ordinary read/advance. A committed content pin
    // alone is not authority: establish the exact original terminal transfer,
    // its issued (not merely copied) stage permit and committed head. The caller
    // owns the original transfer writer and admission locks for the entire call.
    interface RetirementStep { void run() throws IOException; }
    private String retirePermitLocked(String key,Pin pin,Terminal source)throws IOException{
        require(hex64(key)&&pin!=null&&source!=null,"missing retirement selection");
        Page selected=observe();
        Reg r=registration();Issued a=issued(r);
        String origin=sourceId(source);
        require(selected.key.equals(key)&&equalPin(pin,selected.pin)&&a!=null
            &&a.request.source.equals(origin)&&origin.equals(evidence.origin()),
            "not the exact committed original terminal");
        verifyInput(source,pin);
        Page again=observe();Issued next=issued(registration());
        require(again.key.equals(key)&&next!=null&&next.ticket.equals(a.ticket)
            &&sourceId(source).equals(origin)&&evidence.origin().equals(origin),
            "retirement selection changed during source verification");
        int n=(int)(again.epoch&1);
        return sum("ROLL-RETIRE-1\n"+r.scope+"\n"+key+"\n"+pin.size+"\n"+pin.sha+"\n"
            +origin+"\n"+a.ticket+"\n"+changed(page(n))+"\n"+changed(bank(n))+"\n");
    }
    String retirePermit(String key,Pin pin,Terminal source)throws IOException{
        try(Guard ignored=lock(false)){return retirePermitLocked(key,pin,source);}
    }
    void withRetirement(String key,Pin pin,Terminal source,String exact,RetirementStep callback)throws IOException{
        require(hex64(exact)&&callback!=null,"missing retirement permit");
        try(Guard ignored=lock(false)){
            require(exact.equals(retirePermitLocked(key,pin,source)),"stale retirement permit");
            callback.run(); // no reader/writer may enter the bank until this returns
        }
    }
    Ticket inspect()throws IOException{try(Guard ignored=lock(true)){return new Ticket(observe());}}
    String pending()throws IOException{
        try(Guard ignored=lock(true)){Issued a=pendingLocked();require(!a.request.source.equals(ZERO),"no qualified terminal source");return a.ticket;}
    }
    Ticket advance(String exactTicket,Pin pin,Source source)throws IOException{return begin(exactTicket,pin,source,null);}
    Ticket advanceTerminal(String exactTicket,Pin pin,Terminal source)throws IOException{
        require(source!=null,"missing terminal source");return begin(exactTicket,pin,source,source);
    }
    private Ticket begin(String exactTicket,Pin pin,Source input,Terminal terminal)throws IOException{
        require(hex64(exactTicket),"invalid predecessor ticket");
        try(Guard ignored=lock(false)){
            Page p=observe();require(p.key.equals(exactTicket),"stale predecessor ticket");
            require(p.epoch<Long.MAX_VALUE,"epoch exhausted");
            String src=terminal==null?ZERO:sourceId(terminal);verifyInput(input,pin);
            require(observe().key.equals(exactTicket)&&(terminal==null||sourceId(terminal).equals(src)),"predecessor or terminal changed");
            int active=(int)(p.epoch&1),to=1-active;
            Intent t=new Intent(p.scope,p.epoch,to,p.key,sum(changed(page(active))),digest(bounded(page(to),PAGE)),
                sum(changed(page(to))),changed(bank(to)),pin,src,UUID.randomUUID(),changed(intent),changed(permit));
            issue(t);Issued a=pendingLocked();require(a.request.key.equals(t.key),"different issuance");return finishIssued(a,pin,input,terminal);
        }
    }
    Ticket retry(String exactIntentTicket,Pin pin,Terminal terminal)throws IOException{
        require(hex64(exactIntentTicket)&&terminal!=null,"missing explicit terminal retry");
        try(Guard ignored=lock(false)){
            Issued a=pendingLocked();Intent t=a.request;
            require(a.ticket.equals(exactIntentTicket),"stale retry ticket");
            require(equalPin(t.pin,pin)&&sourceId(terminal).equals(t.source),"different terminal source or pin");
            verifyInput(terminal,pin);
            require(pendingLocked().ticket.equals(a.ticket)&&sourceId(terminal).equals(t.source),"terminal or intent changed during verification");
            return finishIssued(a,pin,terminal,terminal);
        }
    }
    // The platform adapter opens one no-follow read-only descriptor. All three
    // operations address that SAME descriptor; bytes() borrows, rather than owns,
    // it. The factory must clean up any resources it opens before throwing.
    interface NativeFile extends Closeable {
        InputStream bytes()throws IOException;
        void rewind()throws IOException;
        String change()throws IOException;
    }
    interface NativeOpen<T extends NativeFile>{T open(Path p)throws IOException;}
    // A native backend can outlive a coroutine or Java scope. Until successful
    // native close acknowledgement AND descriptor close, keep the lease and
    // guard strongly reachable. A missing acknowledgement is an intentional
    // fail-closed hold, not permission to release via shutdown/finally or GC.
    private static final Set<NativeLease<?>> NATIVE_LIVE=ConcurrentHashMap.newKeySet();
    static final class NativeLease<T extends NativeFile> implements Closeable{
        final Ticket ticket;final T file;
        private final Closeable guard;
        private Object active;
        private boolean closeAttempted,closed;
        private NativeLease(Ticket ticket,T file,Closeable guard){
            this.ticket=ticket;this.file=file;this.guard=guard;NATIVE_LIVE.add(this);
        }
        synchronized Object enter()throws IOException {
            require(!closed&&!closeAttempted&&active==null,"native lease unavailable or active");
            return active=new Object();
        }
        synchronized void exited(Object token)throws IOException{
            require(active!=null&&active==token,"wrong or stale native lifetime token");
            active=null; // caller confirms native close completed successfully
        }
        public synchronized void close()throws IOException{
            if(closed)return;
            require(active==null,"native consumer still active");
            require(!closeAttempted,"native lease close uncertain");
            closeAttempted=true;
            // A throw here quarantines this lease until process death. A second
            // close of some wrappers can be a no-op success, not proof that the
            // first native descriptor close completed. Never call it again.
            file.close();
            guard.close();closed=true;NATIVE_LIVE.remove(this);
        }
    }
    <T extends NativeFile> NativeLease<T> openNative(String exactTicket,Pin expected,NativeOpen<T> factory)throws IOException{
        require(hex64(exactTicket)&&expected!=null&&factory!=null,"invalid native selection");
        Guard g=lock(true);NativeLease<T> lease=null;
        try{
            Page p=observe();require(p.key.equals(exactTicket),"stale native selection ticket");
            require(equalPin(expected,p.pin),"different native model pin");
            Path selected=bank((int)(p.epoch&1));
            String before=changed(selected);require(sum(before).equals(p.bodyStamp),"selected bank changed");
            T file=factory.open(selected);require(file!=null,"native descriptor unavailable");
            lease=new NativeLease<>(new Ticket(p),file,g);
            require(before.equals(file.change()),"native descriptor identity differs");
            // Never close the borrowed stream. Native uses the same verified,
            // rewound fd under this guard, not a newly opened selected path.
            file.rewind();transfer(file.bytes(),p.pin,null);file.rewind();
            require(before.equals(file.change())&&before.equals(changed(selected)),"native descriptor changed during verification");
            return lease;
        }catch(IOException|RuntimeException|Error failure){
            try{
                if(lease!=null)lease.close();else g.close();
            }catch(IOException|RuntimeException|Error release){failure.addSuppressed(release);}
            throw failure;
        }
    }
    static final class Reader implements Closeable{
        final Ticket ticket;final InputStream bytes;private final Closeable gate;private boolean closed;
        Reader(Ticket t,InputStream b,Closeable g){ticket=t;bytes=b;gate=g;}
        public synchronized void close()throws IOException{if(!closed){bytes.close();gate.close();closed=true;}}
    }
    Reader open()throws IOException{
        Guard g=lock(true);FileChannel c=null;boolean ok=false;
        try{
            Page p=observe();int i=(int)(p.epoch&1);c=FileChannel.open(bank(i),READ,NOFOLLOW_LINKS);InputStream in=Channels.newInputStream(c);
            transfer(in,p.pin,null);c.position(0);require(sum(changed(bank(i))).equals(p.bodyStamp),"selected descriptor changed");
            Reader r=new Reader(new Ticket(p),in,g);ok=true;return r;
        }finally{if(!ok)try{if(c!=null)c.close();}finally{g.close();}}
    }
}
