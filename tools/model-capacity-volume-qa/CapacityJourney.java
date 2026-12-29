package com.studiosubtitle;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.*;

/** QA-only process entry point. Only the narrow private tmpfs fixture is accepted.
 * The real, unchanged ExclusiveTransferSlot and BoundModelJob own the marker, leases,
 * paused receipt and original candidate. The explicit retry below is NOT a product API. */
public final class CapacityJourney {
    static final int TOTAL=(2<<20)+37,PREFIX=256<<10,PART=512<<10,CAP=8<<20;
    static final String PIN="693adf6af19630b43687b7742cfe83dc8f57ac04612145ea7a3d4d3c770c4ddd";
    static final String HEAD="d12f52e46a8185f1bdd78f33d57578228026c56544f174581cfb9ba3fe1e3962";
    static final String SHORT="89fc6903dd7242020e3e4f99ae3bf6ade1919e3c27d5cbb21d90cda265e6e8a5";
    static final BoundModelJob.Spec SPEC=new BoundModelJob.Spec("capacity-fixture.bin","qa-local-capacity-v1",TOTAL,PIN);
    final Path root,adm,nativeProbe;final ExclusiveTransferSlot slot;
    CapacityJourney(Path root,Path probe)throws Exception{
        this.root=root.toRealPath();this.nativeProbe=probe.toRealPath();this.adm=this.root.resolve("admission");slot=new ExclusiveTransferSlot(adm);
        runProbe("inspect"); // C rechecks exact mount, distinct st_dev, 8 MiB and 256 inodes on every invocation.
    }
    void runProbe(String... args)throws Exception{
        List<String> cmd=new ArrayList<>();cmd.add(nativeProbe.toString());Collections.addAll(cmd,args);
        Process p=new ProcessBuilder(cmd).directory(root.toFile()).inheritIO().start();int rc=p.waitFor();
        if(rc!=0)throw new IOException("private volume guard/write probe failed with exit "+rc);
    }
    static void yes(boolean condition,String why)throws IOException{if(!condition)throw new IOException("capacity fixture held: "+why);}
    Path vol(String name){return root.resolve(name);}
    static void put(Path p,byte[] data)throws IOException{
        try(FileChannel c=FileChannel.open(p,CREATE_NEW,WRITE,NOFOLLOW_LINKS)){bytes(c,data,data.length);c.force(true);}
    }
    static void bytes(FileChannel out,byte[] data,int count)throws IOException{
        ByteBuffer b=ByteBuffer.wrap(data,0,count);while(b.hasRemaining())yes(out.write(b)>0,"stalled output");
    }
    static byte[] str(String s){return s.getBytes(StandardCharsets.US_ASCII);}
    static String txt(Path p)throws IOException{return new String(Files.readAllBytes(p),StandardCharsets.US_ASCII);}
    UUID owner()throws IOException{return UUID.fromString(txt(vol("owner.id")));}
    UUID other()throws IOException{return UUID.fromString(txt(vol("other.id")));}
    static String key(Path p)throws IOException{
        BasicFileAttributes a=Files.readAttributes(p,BasicFileAttributes.class,NOFOLLOW_LINKS);
        yes(a.isRegularFile() && a.fileKey()!=null,"file identity unavailable");
        return a.fileKey().toString();
    }
    Path generation(UUID g){return BoundModelJob.location(adm,g);}
    Path retry(UUID g){return generation(g).resolve("qa-explicit-retry.bin");}
    Path pressure(){return vol("fixture-pressure");}
    static void checkHash(Path p,long n,String hash)throws IOException{
        yes(Files.isRegularFile(p,NOFOLLOW_LINKS) && Files.size(p)==n && BoundModelJob.hash(p).equals(hash),"wrong size or digest "+p.getFileName());
    }
    // These bytes describe one synthetic duplicate source, not a catalog model or network endpoint.
    void makeSource()throws IOException{
        try(FileChannel f=FileChannel.open(vol("source.bin"),CREATE_NEW,WRITE,NOFOLLOW_LINKS)){
            byte[] b=new byte[8192];for(int pos=0;pos<TOTAL;){
                int n=Math.min(b.length,TOTAL-pos);for(int i=0;i<n;i++){int k=pos+i;b[i]=(byte)((k%251*29+(k/4096)%251+17)%251);}
                bytes(f,b,n);pos+=n;
            }f.force(true);
        }checkHash(vol("source.bin"),TOTAL,PIN);
    }
    static void copy(Path src,int len,FileChannel dst)throws IOException{
        try(InputStream in=Files.newInputStream(src,NOFOLLOW_LINKS)){
            byte[] b=new byte[8192];for(int left=len;left>0;){int n=in.read(b,0,Math.min(b.length,left));yes(n>0,"short source");bytes(dst,b,n);left-=n;}
        }
    }
    void seed()throws Exception{
        try(DirectoryStream<Path> ds=Files.newDirectoryStream(root)){yes(!ds.iterator().hasNext(),"volume not empty");}
        makeSource();Files.createDirectory(adm);
        put(vol("installed-internal.sentinel"),str("existing internal fixture\n"));put(vol("installed-path.sentinel"),str("existing model-path fixture\n"));
        UUID g=slot.claim(SPEC,()->{}),h=UUID.randomUUID();yes(!g.equals(h),"duplicate generation");
        BoundModelJob.initialize(adm,h);put(generation(h).resolve("unrelated.sentinel"),str("unrelated generation remains\n"));
        put(vol("owner.id"),str(g.toString()));put(vol("other.id"),str(h.toString()));put(pressure(),new byte[0]);
        // Use the real receipt and hardlink creation; no synthetic complete flag.
        try(BoundModelJob job=slot.open(g,SPEC)){
            try(FileChannel c=FileChannel.open(job.newPrefix(),WRITE,NOFOLLOW_LINKS)){copy(vol("source.bin"),PREFIX,c);c.force(true);}
            BoundModelJob.State s=job.pause(PREFIX,"\"qa-capacity-v1\"");
            yes(s.count==PREFIX && s.prefixHash.equals(HEAD) && !s.complete(),"wrong paused receipt");
        }
        BoundModelJob.syncDir(root);
    }
    String identities(BoundModelJob job)throws IOException{
        Path m=adm.resolve("studio-model-owner-v1"),r=job.dir.resolve("receipt"),s=vol("source.bin");
        return "CAPACITY-FIXTURE 1\n"+owner()+"\n"+other()+"\n"+key(m)+"\n"+BoundModelJob.hash(m)+"\n"+
                 key(r)+"\n"+BoundModelJob.hash(r)+"\n"+key(job.prefix())+"\n"+key(job.candidate())+"\n"+key(s)+"\n";
    }
    void pressureWrite()throws Exception{
        try(BoundModelJob job=slot.open(owner(),SPEC)){
            Path dest=job.newCandidate();yes(Files.size(dest)==0,"candidate not empty");
            put(vol("identities"),str(identities(job)+key(pressure())+"\n"));BoundModelJob.syncDir(root);
            runProbe("fill",dest.toString());
            checkHash(dest,PART,SHORT);yes(root.toFile().getUsableSpace()==0,"not exhausted");
        }
    }
    static Set<String> entries(Path p)throws IOException{
        Set<String> n=new TreeSet<>();try(DirectoryStream<Path> ds=Files.newDirectoryStream(p)){for(Path x:ds)n.add(x.getFileName().toString());}
        return n;
    }
    static Set<String> names(String... s){return new TreeSet<>(Arrays.asList(s));}
    void invariant(BoundModelJob job,boolean relieved,boolean complete)throws IOException{
        UUID g=owner(),h=other();yes(job.dir.equals(generation(g)) && !g.equals(h),"wrong generation");
        yes(Files.isSameFile(job.prefix(),job.dir.resolve("prefix.part.anchor")) &&
            Files.isSameFile(job.candidate(),job.dir.resolve("candidate.bin.anchor")),"detached anchor");
        String recorded=txt(vol("identities")),current=identities(job);
        yes(recorded.startsWith(current) && recorded.length()>current.length()+1,"bound identities/receipts changed");
        String pk=recorded.substring(current.length(),recorded.length()-1);yes(!pk.contains("\n"),"invalid pressure key");
        Set<String> inv=names("writer.lock","receipt","prefix.part","prefix.part.anchor","candidate.bin","candidate.bin.anchor");
        if(complete)inv.add("qa-explicit-retry.bin");yes(entries(job.dir).equals(inv),"unknown private entries");
        yes(entries(generation(h)).equals(names("writer.lock","unrelated.sentinel")),"changed sibling inventory");
        yes(txt(generation(h).resolve("unrelated.sentinel")).equals("unrelated generation remains\n") &&
            txt(vol("installed-internal.sentinel")).equals("existing internal fixture\n") &&
            txt(vol("installed-path.sentinel")).equals("existing model-path fixture\n"),"installed/sibling sentinel mismatch");
        checkHash(vol("source.bin"),TOTAL,PIN);checkHash(job.prefix(),PREFIX,HEAD);checkHash(job.candidate(),PART,SHORT);
        if(relieved)yes(Files.notExists(pressure(),NOFOLLOW_LINKS),"pressure still present");
        else yes(pk.equals(key(pressure())) && Files.size(pressure())>0 && Files.size(pressure())<=CAP,"wrong pressure");
        if(complete)checkHash(retry(g),TOTAL,PIN);
    }
    interface TryIO{void run()throws IOException;}
    static void held(TryIO op)throws IOException{
        try{op.run();}catch(ExclusiveTransferSlot.Held expected){return;}throw new AssertionError("lost owner exclusion");
    }
    static void rejected(TryIO op)throws IOException{
        try{op.run();}catch(IOException expected){return;}throw new AssertionError("unverified state treated as terminal");
    }
    void holds()throws IOException{
        UUID g=owner(),h=other();
        held(()->slot.legacy(()->{throw new AssertionError("legacy enqueue allowed");}));
        held(()->slot.claim(SPEC,()->{throw new AssertionError("new owner allowed");}));
        held(()->{try(BoundModelJob ignored=slot.open(h,SPEC)){throw new AssertionError("wrong owner opened");}});
        held(()->slot.release(h,SPEC));rejected(()->slot.release(g,SPEC));
    }
    void observe(boolean relieved,boolean complete)throws IOException{
        holds();try(BoundModelJob job=slot.open(owner(),SPEC)){invariant(job,relieved,complete);}
    }
    static final class NoHeadroom extends IOException{}
    void recover(UUID requested,boolean relieved)throws IOException{
        try(BoundModelJob job=slot.open(requested,SPEC)){
            invariant(job,relieved,false);
            if(root.toFile().getUsableSpace()<TOTAL+4096L)throw new NoHeadroom();
            // Explicit work only: never adopt, overwrite or delete the cold partial candidate.
            Path dst=retry(requested);try(FileChannel f=FileChannel.open(dst,CREATE_NEW,WRITE,NOFOLLOW_LINKS)){
                copy(vol("source.bin"),TOTAL,f);f.force(true);
            }
            BoundModelJob.syncDir(job.dir);checkHash(dst,TOTAL,PIN);invariant(job,true,true);
            // Intentionally no verified()/release()/installer call: this is not publication.
        }
    }
    void relieve()throws IOException{
        try(BoundModelJob job=slot.open(owner(),SPEC)){
            invariant(job,false,false);long n=Files.size(pressure());yes(root.toFile().getUsableSpace()==0,"not full");
            Files.delete(pressure());BoundModelJob.syncDir(root);yes(root.toFile().getUsableSpace()>=n,"pressure not released");
            System.out.println("EXTERNAL_FIXTURE_PRESSURE_RELEASED bytes="+n+" available="+root.toFile().getUsableSpace());
        }
    }
    public static void main(String[] args)throws Exception{
        if(args.length!=3)throw new IllegalArgumentException("require fixed phase, tmpfs, probe");
        CapacityJourney t=new CapacityJourney(Paths.get(args[1]),Paths.get(args[2]));String phase=args[0];
        switch(phase){
          case "seed":t.seed();break;
          case "pressure":t.pressureWrite();break;
          case "observe-full":t.observe(false,false);yes(t.root.toFile().getUsableSpace()==0,"capacity changed");break;
          case "reject-recovery-full":{
            boolean refused=false;try{t.recover(t.owner(),false);}catch(NoHeadroom expected){refused=true;}
            yes(refused && Files.notExists(t.retry(t.owner()),NOFOLLOW_LINKS),"an unqualified retry began");break;}
          case "release-fixture-pressure":t.relieve();break;
          case "observe-space":t.observe(true,false);yes(t.root.toFile().getUsableSpace()>TOTAL,"no restored space");break;
          case "wrong-owner-space":held(()->t.recover(t.other(),true));break;
          case "baseline-no-recovery":
            t.holds();if(Files.notExists(t.retry(t.owner()),NOFOLLOW_LINKS)){
                new PrintStream(new FileOutputStream(FileDescriptor.err),true).println("BASELINE: ordinary release did not recover the bytes");
                System.exit(21);
            }break;
          case "explicit-recover":t.recover(t.owner(),true);break;
          case "inspect-complete":t.observe(true,true);break;
          default:throw new IllegalArgumentException("unsupported phase");
        }
        System.out.println("PASS phase="+phase);
    }
}
