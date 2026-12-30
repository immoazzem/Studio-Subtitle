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
    private static final String[] OBJECTS={"bank0","bank1","page0","page1","readers"};
    private static final Set<String> NAMES=Collections.unmodifiableSet(new HashSet<>(Arrays.asList(OBJECTS)));
    private static final Set<PosixFilePermission> DIR=PosixFilePermissions.fromString("rwx------"),
        RW=PosixFilePermissions.fromString("rw-------"),RO=PosixFilePermissions.fromString("r--------");
    private static final Set<Path> LOCAL=ConcurrentHashMap.newKeySet();
    private final Path root,d,seal,guard; private final Evidence evidence; private final long max;
    RollingBanks(Path privateRoot,long maximumBodyBytes,Evidence e)throws IOException{
        require(maximumBodyBytes>0&&maximumBodyBytes<=(Long.MAX_VALUE-2L*PAGE-2048)/2,"invalid capacity");
        root=privateRoot.toRealPath(); d=root.resolve(DIRECTORY);seal=root.resolve(ENROLLMENT);guard=d.resolve("readers");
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
        StringBuilder h=new StringBuilder("ROLL-ENROLL-1\n").append(origin).append('\n').append(max).append('\n');
        Set<String> all=new HashSet<>();String dev=null;
        for(Path p:Arrays.asList(seal,bank(0),bank(1),page(0),page(1),guard)){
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
        require(g.length==5&&g[4].isEmpty(),"incomplete enrollment");for(int i=0;i<4;i++)require(hex64(g[i]),"incomplete genesis witness");return new Reg(h,g);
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
    private void writePage(int i,Page p)throws IOException{
        try(FileChannel fd=FileChannel.open(page(i),WRITE,NOFOLLOW_LINKS)){bytes(fd,p.data);fd.truncate(PAGE);fd.force(true);}
    }
    // The fresh enrollment capability is never inferred from absent or damaged rolling pages.
    Ticket fresh(Pin first,Source source)throws IOException{
        outer();require(!exists(d)&&!exists(seal),"never adopt existing enrollment");String origin=evidence.origin();require(hex64(origin),"unknown original");verifyInput(source,first);
        Files.createDirectory(d,PosixFilePermissions.asFileAttribute(DIR));
        for(String n:OBJECTS)try(FileChannel f=create(d.resolve(n))){f.force(true);}
        try(FileChannel receipt=create(seal)){
            String h=header();require(h.startsWith("ROLL-ENROLL-1\n"+origin+"\n"),"origin changed");
            copy(0,source,first);Page p=new Page(sum(h),0,UUID.randomUUID().toString(),first,sum(changed(bank(0))),ZERO,ZERO);
            writePage(0,p);require(h.equals(header()),"initial context changed");
            String tail=p.key+"\n"+sum(changed(page(0)))+"\n"+sum(changed(bank(1)))+"\n"+sum(changed(page(1)))+"\n";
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
    private Page observe()throws IOException{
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
    Ticket inspect()throws IOException{try(Guard ignored=lock(true)){return new Ticket(observe());}}
    Ticket advance(String exactTicket,Pin pin,Source source)throws IOException{
        require(hex64(exactTicket),"invalid predecessor ticket");
        try(Guard ignored=lock(false)){
            Page current=observe();require(current.key.equals(exactTicket),"stale predecessor ticket");
            require(current.epoch<Long.MAX_VALUE,"epoch exhausted");verifyInput(source,pin);require(observe().key.equals(exactTicket),"predecessor changed");
            int old=(int)(current.epoch&1),i=1-old;String oldBody=changed(bank(i)),parentStamp=changed(page(old));
            copy(i,source,pin);String currentBody=changed(bank(i));require(after(currentBody,oldBody),"insufficient body change clock");
            Reg r=registration();require(r.scope.equals(current.scope)&&changed(page(old)).equals(parentStamp),"changed enrollment or active predecessor");
            Page next=new Page(r.scope,current.epoch+1,UUID.randomUUID().toString(),pin,sum(currentBody),current.key,sum(parentStamp));
            writePage(i,next);
            require(observe().key.equals(next.key),"unqualified new head");return new Ticket(next);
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
