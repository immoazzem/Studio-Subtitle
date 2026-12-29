package com.studiosubtitle;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.security.MessageDigest;
import java.util.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.*;

/** Synthetic-fixture-only discard. The caller holds the existing coordinator mutex and this
 * exact generation's writer lease throughout. Never enumerates/deletes other generations;
 * accepts no path, URL, allowlist, caller-specified verifier or installed destination. */
final class QaDiscard {
    static final BoundModelJob.Spec SPEC=new BoundModelJob.Spec("qa-scale-original.bin","http://127.0.0.1:37375/scale",
        33554469,"7e39e7bc161be926590e8964169a5e78492e2c1f8878c20eec287cb3a1fff9ce");
    private static final String[] DATA={"qa-explicit-retry.bin","qa-candidate.bin","chunks.sqlite"};
    private static final String[] PIN={"25daa6dcef3736faac41da9d4fbf1d82abb43278c2c60588f1166c16dde49f5a",
        "1e6db8b80f4a476c50322ae441cdec5555820e110ca2417bd23d2058cf91cfa8"};
    private static final String LOCK="writer.lock", PLAN="qa-discard.intent", TEMP=PLAN+".new";
    private static final int LIMIT=2048, MAGIC=0x51414431;
    private static final FileAttribute<?> MODE=PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"));
    static void need(boolean ok,String why)throws IOException{if(!ok)throw new IOException("QA discard held: "+why);}
    static final class Id{
        final long dev,ino,size;
        Id(long dev,long ino,long size){this.dev=dev;this.ino=ino;this.size=size;}
        boolean sameObject(Id b){return b!=null && dev==b.dev && ino==b.ino;}
        boolean same(Id b){return sameObject(b) && size==b.size;}
    }
    private static final class Plan{
        final Id[] id=new Id[3];final String[] hash=new String[3];
    }
    private static Set<String> names(Path d)throws IOException{
        Set<String> r=new HashSet<>();Set<String> known=new HashSet<>(Arrays.asList(DATA));
        Collections.addAll(known,LOCK,PLAN,TEMP);
        try(DirectoryStream<Path> ls=Files.newDirectoryStream(d)){
            for(Path x:ls){String n=x.getFileName().toString();need(known.contains(n) && r.add(n),"unrecognized generation entry");}
        }
        need(r.contains(LOCK) && !(r.contains(PLAN) && r.contains(TEMP)),"invalid lock or intent inventory");
        return r;
    }
    private static int firstPresent(Set<String> r)throws IOException{
        int i=0;while(i<DATA.length && !r.contains(DATA[i]))i++;
        for(int k=i;k<DATA.length;k++)need(r.contains(DATA[k]),"out-of-order payload absence");
        return i;
    }
    private static Id directory(BoundModelJob j)throws IOException{return DiscardPlatform.inspect(j.dir,true);}
    private static Id child(BoundModelJob j,String n,long ceiling)throws IOException{
        Id a=DiscardPlatform.inspect(j.dir.resolve(n),false);
        need(a.dev==directory(j).dev && a.size>=0 && a.size<=ceiling,"wrong device or extent");return a;
    }
    private static Id lock(BoundModelJob j)throws IOException{return child(j,LOCK,0);}
    private static long max(int k){return k==0?4L<<20:k==1?8L<<20:40L<<20;}
    private static void fields(int k,Id id,String hash)throws IOException{
        need(id.dev>0 && id.ino>0 && id.size>0 && id.size<=max(k) &&
            (k==2 || (id.size==max(k) && PIN[k].equals(hash))) && hash.matches("[0-9a-f]{64}"),"unexpected payload identity");
    }
    private static Plan describe(BoundModelJob j,UUID g)throws IOException{
        Set<String> n=names(j.dir);need(firstPresent(n)==0 && !n.contains(PLAN),"initial inventory not whole");
        Plan p=new Plan();for(int k=0;k<3;k++){
            p.id[k]=child(j,DATA[k],max(k));Path f=j.dir.resolve(DATA[k]);
            p.hash[k]=BoundModelJob.hash(f);fields(k,p.id[k],p.hash[k]);
            need(p.id[k].same(child(j,DATA[k],max(k))),"object changed while identifying");
        }
        // No guessed partial or DB receipt. Verify the full sealed, exact-generation source,
        // including its contiguous per-row evidence, first prefix, whole pin and fixed ETag.
        DiscardPlatform.verifySealed(j.dir.resolve(DATA[2]),g);
        return p;
    }
    private static byte[] pack(BoundModelJob j,UUID g,Plan p)throws IOException{
        Id dir=directory(j),lease=lock(j);
        var body=new ByteArrayOutputStream();try(var out=new DataOutputStream(body)){
            out.writeInt(MAGIC);out.writeUTF(SPEC.identity(g));out.writeLong(dir.dev);out.writeLong(dir.ino);out.writeLong(lease.ino);
            for(int k=0;k<3;k++){out.writeLong(p.id[k].dev);out.writeLong(p.id[k].ino);out.writeLong(p.id[k].size);out.writeUTF(p.hash[k]);}
        }
        byte[] before=body.toByteArray();body.write(BoundModelJob.sha().digest(before));
        byte[] all=body.toByteArray();need(all.length>32 && all.length<=LIMIT,"plan bound");return all;
    }
    private static byte[] bounded(BoundModelJob j,String name)throws IOException{
        Id a=child(j,name,LIMIT);ByteBuffer b=ByteBuffer.allocate((int)a.size);
        try(var fd=FileChannel.open(j.dir.resolve(name),READ,NOFOLLOW_LINKS)){
            while(b.hasRemaining())need(fd.read(b)>0,"short plan");
            need(fd.read(ByteBuffer.allocate(1))==-1 && fd.size()==a.size,"overlong plan");
        }
        need(a.same(child(j,name,LIMIT)),"plan changed");return b.array();
    }
    private static Plan readPlan(BoundModelJob j,UUID g)throws IOException{
        byte[] raw=bounded(j,PLAN);int n=raw.length-32;need(n>0,"torn plan");
        var sum=BoundModelJob.sha();sum.update(raw,0,n);
        need(MessageDigest.isEqual(sum.digest(),Arrays.copyOfRange(raw,n,raw.length)),"damaged plan");
        Id dir=directory(j),lease=lock(j);Plan p=new Plan();Set<Long> inodes=new HashSet<>();
        inodes.add(lease.ino);inodes.add(dir.ino);inodes.add(child(j,PLAN,LIMIT).ino);
        try(var in=new DataInputStream(new ByteArrayInputStream(raw,0,n))){
            need(in.readInt()==MAGIC && SPEC.identity(g).equals(in.readUTF()) && in.readLong()==dir.dev &&
                in.readLong()==dir.ino && in.readLong()==lease.ino,"wrong generation, directory or permanent lock");
            for(int k=0;k<3;k++){
                p.id[k]=new Id(in.readLong(),in.readLong(),in.readLong());p.hash[k]=in.readUTF();fields(k,p.id[k],p.hash[k]);
                need(p.id[k].dev==dir.dev && inodes.add(p.id[k].ino),"aliased receipt identity");
            }
            need(in.read()==-1,"trailing plan data");
        }
        return p;
    }
    private static void commitPlan(BoundModelJob j,UUID g,boolean staged)throws IOException{
        byte[] exact=pack(j,g,describe(j,g));Path tmp=j.dir.resolve(TEMP);
        byte[] prefix=staged?bounded(j,TEMP):new byte[0];
        need(prefix.length<=exact.length && Arrays.equals(prefix,Arrays.copyOf(exact,prefix.length)),"unrecognized partial intent");
        // A crash before the atomic rename leaves ALL payloads intact. Only explicit
        // continuation can finish an exact prefix of the independently re-derived record.
        Set<OpenOption> mode=new HashSet<>(Arrays.asList(WRITE,NOFOLLOW_LINKS));if(!staged)mode.add(CREATE_NEW);
        try(FileChannel f=FileChannel.open(tmp,mode,MODE)){
            need(f.size()==prefix.length,"staging changed");f.position(prefix.length);
            ByteBuffer b=ByteBuffer.wrap(exact,prefix.length,exact.length-prefix.length);
            while(b.hasRemaining())need(f.write(b)>0,"stalled plan write");f.force(true);
        }
        BoundModelJob.syncDir(j.dir);need(Arrays.equals(exact,bounded(j,TEMP)),"unverified staging");
        need(ExclusiveTransferSlot.attributes(j.dir.resolve(PLAN))==null,"unexpected committed intent");
        Files.move(tmp,j.dir.resolve(PLAN),StandardCopyOption.ATOMIC_MOVE);BoundModelJob.syncDir(j.dir);
    }
    private static void matches(BoundModelJob j,Plan p,int k)throws IOException{
        String n=DATA[k];need(p.id[k].same(child(j,n,max(k))) &&
            p.hash[k].equals(BoundModelJob.hash(j.dir.resolve(n))) && p.id[k].same(child(j,n,max(k))),"survivor differs from committed plan");
    }
    static void discard(BoundModelJob j,UUID g,boolean continuation,ExclusiveTransferSlot.Step afterFirst)throws IOException{
        Set<String> n=names(j.dir);boolean staged=n.contains(TEMP),planned=n.contains(PLAN);
        if(continuation){need(staged || planned,"nothing to explicitly continue");}
        else{need(!staged && !planned,"existing discard requires explicit continuation");}
        if(!planned){commitPlan(j,g,staged);n=names(j.dir);}
        need(n.contains(PLAN) && !n.contains(TEMP),"missing committed intent");
        Plan p=readPlan(j,g);int start=firstPresent(n);
        // Validate ALL remaining originals before removing any; a damaged late file never
        // licenses deleting an earlier one. The cooperative writer lease stays held.
        for(int k=start;k<3;k++)matches(j,p,k);
        for(int k=start;k<3;k++){
            matches(j,p,k);Files.delete(j.dir.resolve(DATA[k]));BoundModelJob.syncDir(j.dir);
            need(firstPresent(names(j.dir))==k+1,"deletion not confirmed");
            if(k==0 && afterFirst!=null)afterFirst.run();
        }
        BoundModelJob.syncDir(j.dir); // also after a crash between the last unlink and its sync
    }
    static void settled(BoundModelJob j,UUID g)throws IOException{
        Set<String> n=names(j.dir);
        need(n.size()==2 && n.contains(LOCK) && n.contains(PLAN),"private data not settled");
        readPlan(j,g); // leave only this small proof and the permanent writer-lock inode
    }
}
