package com.studiosubtitle;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.UserDefinedFileAttributeView;
import java.util.*;
import java.util.concurrent.TimeUnit;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.*;

/** Real Linux filesystem/xattr controls: no Android, power-loss or hostile same-UID claim. */
public final class LinkFreeHost {
    private static int checks;
    private static final LinkFreeGate.Meta META = new LinkFreeGate.Meta() {
        public long[] identity(Path path) throws IOException {
            Map<String,Object> attrs = Files.readAttributes(path,"unix:dev,ino,nlink",NOFOLLOW_LINKS);
            return new long[]{((Number)attrs.get("dev")).longValue(),((Number)attrs.get("ino")).longValue(),((Number)attrs.get("nlink")).longValue()};
        }
        private UserDefinedFileAttributeView view(Path p) throws IOException {
            UserDefinedFileAttributeView v=Files.getFileAttributeView(p,UserDefinedFileAttributeView.class,NOFOLLOW_LINKS);
            if(v==null)throw new IOException("real user xattrs unavailable");
            return v;
        }
        public byte[] tag(Path p)throws IOException{
            UserDefinedFileAttributeView v=view(p);
            int n=v.size(LinkFreeGate.ATTR);
            if(n<0||n>4096)throw new IOException("unexpected host xattr extent");
            ByteBuffer b=ByteBuffer.allocate(n);
            if(v.read(LinkFreeGate.ATTR,b)!=n)throw new IOException("short host tag read");
            return b.array();
        }
        public void createTag(Path p,byte[] tag)throws IOException{
            // Java NIO lacks atomic XATTR_CREATE; all fixture writers are lease-serialized.
            // Real Android create-only semantics require its explicit Linux create flag.
            UserDefinedFileAttributeView v=view(p);
            if(v.list().contains(LinkFreeGate.ATTR))throw new FileAlreadyExistsException("host fixture tag exists");
            if(v.write(LinkFreeGate.ATTR,ByteBuffer.wrap(tag))!=tag.length)throw new IOException("short host xattr write");
        }
    };
    interface Attempt { void run() throws Exception; }
    static void yes(boolean condition,String label){if(!condition)throw new AssertionError(label);checks++;}
    static void refused(Attempt attempt,String reason)throws Exception{
        try{attempt.run();throw new AssertionError("accepted "+reason);}catch(IOException expected){checks++;}
    }
    static boolean bytes(Path p,byte[] expected)throws IOException{return Arrays.equals(Files.readAllBytes(p),expected);}
    static boolean same(long[] a,long[] b){return a[0]==b[0]&&a[1]==b[1];}
    static final class Fixture {
        final Path root,dir,target,stage,receipt,owner,archive;
        final UUID g;
        final byte[] marker;
        final long[] oldIdentity,candidateIdentity;
        Fixture(Path base)throws Exception{
            root=Files.createTempDirectory(base,"case-");dir=root.resolve(LinkFreeGate.DIR);
            target=dir.resolve(LinkFreeGate.TARGET);stage=dir.resolve(LinkFreeGate.STAGE);
            receipt=dir.resolve(LinkFreeGate.RECEIPT);archive=dir.resolve(LinkFreeGate.ARCHIVE);
            owner=root.resolve(LinkFreeGate.MARKER);
            g=gate().initialise();marker=Files.readAllBytes(owner);
            oldIdentity=META.identity(target);candidateIdentity=META.identity(stage);
            yes(!same(oldIdentity,candidateIdentity),"predecessor and candidate identity distinct");
            yes(bytes(target,LinkFreeGate.OLD)&&bytes(stage,LinkFreeGate.BODY),"seeded exact files");
            yes(gate().inspect(g).equals("STAGED"),"reopened initial stage");
        }
        LinkFreeGate gate(){return new LinkFreeGate(root,META);}
        void held()throws Exception{yes(bytes(owner,marker)&&!Files.exists(archive,NOFOLLOW_LINKS),"exact owner retained");}
        void old()throws Exception{yes(bytes(target,LinkFreeGate.OLD)&&same(META.identity(target),oldIdentity),"same exact old target");held();}
        void staged()throws Exception{old();yes(bytes(stage,LinkFreeGate.BODY)&&same(META.identity(stage),candidateIdentity),"same exact candidate");}
        void published()throws Exception{held();yes(bytes(target,LinkFreeGate.BODY)&&same(META.identity(target),candidateIdentity)&&!Files.exists(stage,NOFOLLOW_LINKS),"candidate renamed as exact destination");yes(gate().inspect(g).equals("PUBLISHED"),"cold published");}
        void publish()throws Exception{gate().publish(g,phase->{});}
        void rejectPublish(String reason)throws Exception{refused(this::publish,reason);old();}
        void rejectSettle(String reason)throws Exception{refused(()->gate().settle(g),reason);held();}
    }
    static void swap(Path base,Path path,byte[] pinned,boolean cloneTag)throws Exception{
        byte[] tag=META.tag(path);long[] before=META.identity(path);
        // Retain the original OUTSIDE the fixture root so the allocator cannot recycle
        // the inode and no unrelated in-slot entry can explain the refusal.
        Path saved=Files.createTempDirectory(base,"kept-inode-").resolve("original");
        Files.move(path,saved,StandardCopyOption.ATOMIC_MOVE);
        Files.write(path,pinned,CREATE_NEW,WRITE);
        if(cloneTag)META.createTag(path,tag);
        else refused(()->META.tag(path),"new inode unexpectedly carries old tag");
        yes(!same(before,META.identity(path))&&bytes(path,pinned),"actual equal-byte different inode");
        if(cloneTag)yes(Arrays.equals(tag,META.tag(path)),"substitute copies exact original xattr");
    }
    static void recycle(Path base)throws Exception{
        Fixture f=new Fixture(base);long[] original=META.identity(f.stage);boolean observed=false;int attempts=0;
        for(int n=0;n<256;n++){
            Files.delete(f.stage);Files.write(f.stage,LinkFreeGate.BODY,CREATE_NEW,WRITE);attempts++;
            if(same(original,META.identity(f.stage))){observed=true;break;}
        }
        refused(()->META.tag(f.stage),"recreated candidate tag unexpectedly retained");
        yes(bytes(f.stage,LinkFreeGate.BODY),"recreated candidate same bytes");
        refused(()->f.gate().inspect(f.g),"recreated candidate cold acceptance");
        f.rejectPublish("recreated candidate publish");
        System.out.println("Actual inode recycling attempts="+attempts+" reused="+observed+"; recreated same-byte untagged candidate refused"+(observed?" on recycled inode":"; no reuse observed"));
    }
    static void child(Path root,UUID g,String phase,Path ready)throws Exception{
        new LinkFreeGate(root,META).publish(g,p->{
            if(!phase.equals(p))return;
            try(FileChannel out=FileChannel.open(ready,CREATE_NEW,WRITE)){
                ByteBuffer b=ByteBuffer.wrap(phase.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                while(b.hasRemaining())out.write(b);
                out.force(true);
            }
            for(;;)try{Thread.sleep(25);}catch(InterruptedException e){throw new IOException("interrupted child",e);}
        });
    }
    static void killAt(Path base,Fixture f,String phase)throws Exception{
        Path ready=Files.createTempDirectory(base,"child-signal-").resolve("ready");
        String java=Path.of(System.getProperty("java.home"),"bin","java").toString();
        Process p=new ProcessBuilder(java,"-cp",System.getProperty("java.class.path"),LinkFreeHost.class.getName(),"child",f.root.toString(),f.g.toString(),phase,ready.toString()).inheritIO().start();
        try{
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(12);
            while(!Files.exists(ready)&&p.isAlive()&&System.nanoTime()<deadline)Thread.sleep(20);
            yes(Files.exists(ready)&&p.isAlive(),"actual child at "+phase);
            yes(Files.readString(ready).equals(phase),"exact child barrier signal");
            if(phase.equals("PRE_RENAME"))f.staged();else {f.held();yes(bytes(f.target,LinkFreeGate.BODY)&&same(META.identity(f.target),f.candidateIdentity),"live child after rename");}
            p.destroyForcibly();yes(p.waitFor(5,TimeUnit.SECONDS)&&!p.isAlive(),"literal subprocess kill");
            System.out.println("Actual host SIGKILL boundary="+phase+" child exit="+p.exitValue());
        }finally{if(p.isAlive()){p.destroyForcibly();p.waitFor(5,TimeUnit.SECONDS);}}
    }
    public static void main(String[] args)throws Exception{
        if(args.length==5&&args[0].equals("child")){child(Path.of(args[1]),UUID.fromString(args[2]),args[3],Path.of(args[4]));return;}
        Path base=Path.of(args[0]);
        // Interrupted/unsupported metadata must leave the real owner held, never
        // publish an incomplete record or retry with merely matching content.
        Path incomplete=Files.createTempDirectory(base,"unreceipted-");
        LinkFreeGate pending=new LinkFreeGate(incomplete,META);
        refused(()->pending.initialise(phase->{if(phase.equals("PRE_RECEIPT"))throw new IOException("simulated interruption before receipt");}),"pre-receipt interruption");
        UUID incompleteId=UUID.fromString(Files.readAllLines(incomplete.resolve(LinkFreeGate.MARKER)).get(1));
        byte[] incompleteOwner=Files.readAllBytes(incomplete.resolve(LinkFreeGate.MARKER));
        refused(()->pending.inspect(incompleteId),"unreceipted cold");
        refused(()->pending.publish(incompleteId,phase->{}),"unreceipted publish");
        refused(()->pending.settle(incompleteId),"unreceipted settle");
        yes(bytes(incomplete.resolve(LinkFreeGate.MARKER),incompleteOwner),"unreceipted owner unchanged");
        yes(bytes(incomplete.resolve(LinkFreeGate.DIR).resolve(LinkFreeGate.TARGET),LinkFreeGate.OLD)&&
            bytes(incomplete.resolve(LinkFreeGate.DIR).resolve(LinkFreeGate.STAGE),LinkFreeGate.BODY),"incomplete exact files retained");
        Path denied=Files.createTempDirectory(base,"denied-xattr-");
        LinkFreeGate.Meta unsupported=new LinkFreeGate.Meta(){
            public long[] identity(Path p)throws IOException{return META.identity(p);}
            public byte[] tag(Path p)throws IOException{return META.tag(p);}
            public void createTag(Path p,byte[] value)throws IOException{throw new IOException("injected xattr denial");}
        };
        LinkFreeGate blocked=new LinkFreeGate(denied,unsupported);
        refused(blocked::initialise,"denied xattr initialization");
        UUID deniedId=UUID.fromString(Files.readAllLines(denied.resolve(LinkFreeGate.MARKER)).get(1));
        byte[] deniedOwner=Files.readAllBytes(denied.resolve(LinkFreeGate.MARKER));
        refused(()->blocked.inspect(deniedId),"denied xattr cold");
        refused(()->blocked.publish(deniedId,phase->{}),"denied xattr publish");
        refused(()->blocked.settle(deniedId),"denied xattr settle");
        yes(bytes(denied.resolve(LinkFreeGate.MARKER),deniedOwner),"denied xattr owner retained");
        yes(bytes(denied.resolve(LinkFreeGate.DIR).resolve(LinkFreeGate.TARGET),LinkFreeGate.OLD)&&
            !Files.exists(denied.resolve(LinkFreeGate.DIR).resolve(LinkFreeGate.STAGE),NOFOLLOW_LINKS)&&
            !Files.exists(denied.resolve(LinkFreeGate.DIR).resolve(LinkFreeGate.RECEIPT),NOFOLLOW_LINKS),"no metadata fallback");

        Fixture normal=new Fixture(base);
        normal.rejectSettle("premature settlement");
        refused(()->normal.gate().publish(normal.g,phase->{if(phase.equals("PRE_RENAME"))throw new IOException("intentional stop before rename");}),"pre-rename barrier");
        normal.staged();yes(normal.gate().inspect(normal.g).equals("STAGED"),"cold staged after refusal");
        refused(()->normal.gate().publish(normal.g,phase->{if(phase.equals("POST_RENAME"))throw new IOException("intentional stop after rename");}),"post-rename barrier");
        normal.published();refused(normal::publish,"duplicate publication");normal.published();
        normal.gate().settle(normal.g);yes(!Files.exists(normal.owner,NOFOLLOW_LINKS)&&bytes(normal.archive,normal.marker),"exact owner archived");
        yes(normal.gate().inspect(normal.g).equals("SETTLED"),"cold idempotent settlement");
        refused(()->normal.gate().settle(normal.g),"duplicate settlement");
        refused(normal::publish,"publish after settlement");
        yes(normal.gate().inspect(normal.g).equals("SETTLED"),"duplicate commands change nothing");

        for(boolean copyTag:new boolean[]{false,true}){
            Fixture stage=new Fixture(base);swap(base,stage.stage,LinkFreeGate.BODY,copyTag);
            refused(()->stage.gate().inspect(stage.g),"cold equal-byte candidate substitute");stage.rejectPublish("equal-byte candidate substitute");
            Fixture previous=new Fixture(base);swap(base,previous.target,LinkFreeGate.OLD,copyTag);
            refused(()->previous.gate().inspect(previous.g),"cold equal-byte predecessor substitute");
            refused(previous::publish,"equal-byte predecessor substitute");previous.held();yes(bytes(previous.target,LinkFreeGate.OLD),"substitute not overwritten");
            Fixture installed=new Fixture(base);installed.publish();installed.published();swap(base,installed.target,LinkFreeGate.BODY,copyTag);
            refused(()->installed.gate().inspect(installed.g),"cold equal-byte destination substitute");installed.rejectSettle("equal-byte installed substitute");
        }
        Fixture wrongTag=new Fixture(base);UserDefinedFileAttributeView view=Files.getFileAttributeView(wrongTag.stage,UserDefinedFileAttributeView.class,NOFOLLOW_LINKS);
        byte[] tag=META.tag(wrongTag.stage);byte[] changed=tag.clone();changed[0]^=1;view.write(LinkFreeGate.ATTR,ByteBuffer.wrap(changed));
        yes(bytes(wrongTag.stage,LinkFreeGate.BODY)&&same(META.identity(wrongTag.stage),wrongTag.candidateIdentity),"wrong tag only");
        refused(()->wrongTag.gate().inspect(wrongTag.g),"wrong tag cold");wrongTag.rejectPublish("wrong tag publish");
        view.delete(LinkFreeGate.ATTR);refused(()->wrongTag.gate().inspect(wrongTag.g),"missing tag cold");wrongTag.rejectPublish("missing tag publish");
        Fixture malformed=new Fixture(base);byte[] receipt=Files.readAllBytes(malformed.receipt);byte[] corrupt=receipt.clone();corrupt[corrupt.length/2]^=1;
        Files.write(malformed.receipt,corrupt,TRUNCATE_EXISTING,WRITE);refused(()->malformed.gate().inspect(malformed.g),"damaged binding receipt");malformed.rejectPublish("damaged binding receipt");
        Files.delete(malformed.receipt);refused(()->malformed.gate().inspect(malformed.g),"missing binding receipt");malformed.rejectPublish("missing binding receipt");
        Fixture stale=new Fixture(base);Fixture other=new Fixture(base);Files.write(stale.receipt,Files.readAllBytes(other.receipt),TRUNCATE_EXISTING,WRITE);
        refused(()->stale.gate().inspect(stale.g),"foreign binding receipt");stale.rejectPublish("foreign binding receipt");
        Fixture staleOwner=new Fixture(base);Files.write(staleOwner.owner,other.marker,TRUNCATE_EXISTING,WRITE);
        refused(()->staleOwner.gate().inspect(staleOwner.g),"foreign owner");refused(staleOwner::publish,"foreign owner");
        yes(bytes(staleOwner.target,LinkFreeGate.OLD)&&bytes(staleOwner.owner,other.marker),"foreign owner and old target not rewritten");
        Fixture symlink=new Fixture(base);Path outsider=Files.createTempFile(base,"outside-",".bin");Files.write(outsider,LinkFreeGate.BODY,TRUNCATE_EXISTING,WRITE);
        Files.delete(symlink.stage);Files.createSymbolicLink(symlink.stage,outsider);
        refused(()->symlink.gate().inspect(symlink.g),"symlink candidate");symlink.rejectPublish("symlink candidate");yes(bytes(outsider,LinkFreeGate.BODY),"outside untouched");
        recycle(base);
        Fixture killed=new Fixture(base);killAt(base,killed,"PRE_RENAME");killed.staged();yes(killed.gate().inspect(killed.g).equals("STAGED"),"cold reopen after actual pre-rename kill");
        killAt(base,killed,"POST_RENAME");killed.published();killed.gate().settle(killed.g);yes(killed.gate().inspect(killed.g).equals("SETTLED"),"explicit settle after actual post-rename kill");
        System.out.println("Link-free host checks: "+checks+" passed; real user xattrs, exact-byte substitutions, owner retention and two process-kill barriers.");
    }
}
