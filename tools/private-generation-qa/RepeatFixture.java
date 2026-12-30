package com.studiosubtitle;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.*;
import java.util.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Two and only two synthetic follow-on namespaces. This experiment measures the cost of
 * retaining a proof chain; it is intentionally NOT a reusable model store, migration, or GC.
 * All callers hold original external admission throughout each individual mutation. */
final class RepeatFixture {
    static final String PREFIX="studio-repeat-qa-v1-";
    static final String SECOND="23553e3b9ef61d6ab256b3bdaa417395fe09624b472fef51d8cffcc7ce278eca",
        THIRD="149e571485d20d117dfbede8fcdd9c53e099535fe44a488f1c498eb88ccca0ee";
    static final UUID TWO=UUID.fromString("b1ba0702-3523-46f4-ab3c-92998b42f102"),
        THREE=UUID.fromString("8ffa0103-2f24-484d-901a-1f27780eb203");
    static final class Item {
        final long dev,ino,bytes,alloc;final boolean dir;
        Item(long dev,long ino,long bytes,long alloc,boolean dir){this.dev=dev;this.ino=ino;this.bytes=bytes;this.alloc=alloc;this.dir=dir;}
    }
    interface Space {Item item(Path p)throws IOException;long unit(Path p)throws IOException;long free(Path p)throws IOException;}
    static final class Budget {
        final long retained,needed,minimum,usable,unit;
        final RepeatQuote quote;
        Budget(RepeatQuote quote,long usable){
            this.quote=quote;this.retained=quote.retained;this.needed=Math.addExact(RepeatQuote.FLOOR,quote.growth);
            this.minimum=quote.minimum;this.usable=usable;this.unit=quote.unit;
        }
    }
    // Only the fixture adapter can supply this capability, while it owns the original job lease.
    interface TerminalSource { String binding() throws IOException; byte[] bytes() throws IOException; }
    TerminalSource terminal;
    RepeatTrace trace=RepeatTrace.NONE;
    PrivateGenerations.Check outsideStage; // optional disposable observer barrier, never an authority
    final Path root; final UUID originalJob;final PrivateGenerations original;
    final PrivateGenerations.Pin foundation;
    final PrivateGenerations.CreationStamp change;final PrivateGenerations.StableStamp stable;
    final LegacyInput.Platform fd;final Space space;final List<Path> selected;
    RepeatFixture(Path root,UUID job,PrivateGenerations original,PrivateGenerations.Pin foundation,
                  PrivateGenerations.CreationStamp change,PrivateGenerations.StableStamp stable,
                  LegacyInput.Platform fd,Space space,List<Path> selected){
        this.root=root;this.originalJob=job;this.original=original;this.foundation=foundation;
        this.change=change;this.stable=stable;this.fd=fd;this.space=space;this.selected=new ArrayList<>(selected);
    }
    private static void check(boolean b,String why)throws IOException{if(!b)throw new IOException(why);}
    private static MessageDigest md(){try{return MessageDigest.getInstance("SHA-256");}catch(NoSuchAlgorithmException e){throw new AssertionError(e);}}
    private static String hex(byte[] xs){StringBuilder b=new StringBuilder();for(byte x:xs){b.append(Character.forDigit((x&255)>>>4,16));b.append(Character.forDigit(x&15,16));}return b.toString();}
    private void number(int n)throws IOException{check(n==2||n==3,"two-round experiment limit");}
    private UUID id(int n){return n==1?originalJob:n==2?TWO:THREE;}
    private PrivateGenerations.Pin pin(int n){return n==1?foundation:n==2?new PrivateGenerations.Pin(57391,SECOND):new PrivateGenerations.Pin(98333,THIRD);}
    private Path path(int n){return root.resolve(PREFIX+n);}
    private boolean exists(Path p)throws IOException{try{Files.readAttributes(p,BasicFileAttributes.class,NOFOLLOW_LINKS);return true;}catch(NoSuchFileException e){return false;}}
    private void known()throws IOException{
        try(DirectoryStream<Path> entries=Files.newDirectoryStream(root,PREFIX+"*")){
            for(Path p:entries)check(p.equals(path(2))||p.equals(path(3)),"unregistered experiment namespace");
        }
        try(DirectoryStream<Path> entries=Files.newDirectoryStream(root,RepeatQuote.SAMPLE+"*")){
            for(Path p:entries)check(p.equals(root.resolve(RepeatQuote.SAMPLE+2))||p.equals(root.resolve(RepeatQuote.SAMPLE+3)),"unknown quote specimen namespace");
        }
    }
    private PrivateGenerations store(int n)throws IOException{
        if(n==1)return original;number(n);
        return new PrivateGenerations(path(n),pin(n-1),pin(n),change,stable,job->{
            check(job.equals(id(n)),"foreign follow-on request");
            // Validation recurses at most twice; the original terminal SQLite and archived
            // owner remain in the root of trust. Never resurrect an incomplete prior issuance.
            String previous=store(n-1).retiredBinding(id(n-1));
            String raw="PG-REPEAT-1\n"+originalJob+"\n"+n+"\n"+job+"\n"+previous+"\n"+pin(n).hex+"\n";
            return hex(md().digest(raw.getBytes(StandardCharsets.US_ASCII)));
        },trace::phase);
    }
    private void count(Path p,long dev,Set<String> seen,boolean top,String series,Map<Path,Item> rows)throws IOException{
        Item a=space.item(p);
        check(a.dev==dev&&a.ino>0&&a.bytes>=0&&a.alloc>=0&&seen.add(a.dev+":"+a.ino)&&rows.put(p,a)==null,"unqualified repeat allocation");
        trace.item(series,root,p,a);
        if(a.dir){
            check(top,"nested experiment inventory");int count=0;
            try(DirectoryStream<Path> entries=Files.newDirectoryStream(p)){
                for(Path child:entries){check(++count<=12,"oversize experiment inventory");count(child,dev,seen,false,series,rows);}
            }
        }
    }
    private Map<Path,Item> inventory(String series)throws IOException{
        known();Item parent=space.item(root);check(parent.dir&&parent.dev>0,"missing private volume");
        Set<String> seen=new HashSet<>();Map<Path,Item> rows=new LinkedHashMap<>();
        for(Path p:selected){
            check(p.getParent().equals(root),"unbounded accounting scope");count(p,parent.dev,seen,true,series,rows);
        }
        for(int n=2;n<=3;n++){
            // Test setup, never this publisher, creates the exact reference shapes. They are
            // charged as retained inputs; missing/incomplete evidence cannot create a side.
            count(root.resolve(RepeatQuote.SAMPLE+n),parent.dev,seen,true,series,rows);
            if(exists(path(n)))count(path(n),parent.dev,seen,true,series,rows);
        }
        return rows;
    }
    private boolean extFamily(Map<Path,Item> rows)throws IOException{
        // 0xEF53 is ext-family magic, not a unique ext4 identifier. The two complete
        // same-volume specimen layouts are required separately.
        // Existing retired marker has a read-only, UID-checked fstatfs witness on the
        // very inode measured in this inventory. No load from a sample or mutex FD.
        Path p=selected.get(0).resolve("retired");Item a=rows.get(p);
        if(a==null||a.dir)return false;
        String[] v=stable.read(p).split(" ");
        return v.length==7&&v[0].equals(Long.toString(a.dev))&&v[1].equals(Long.toString(a.ino))&&v[6].equals("61267");
    }
    Budget budget(int n)throws IOException{return budget(n,null);}
    private Budget budget(int n,String series)throws IOException{
        number(n);
        try{
            Map<Path,Item> rows=inventory(series);
            RepeatQuote q=RepeatQuote.qualify(rows,root,space.unit(root),extFamily(rows),n,pin(1).size,pin(2).size,pin(3).size);
            long usable=space.free(root);check(usable>=0,"usable space unavailable");
            return new Budget(q,usable);
        }catch(ArithmeticException e){throw new IOException("unqualified repeat allocation",e);}
    }
    private void admit(Budget b,long quota)throws IOException{
        check(quota>=b.minimum&&b.usable>=b.quote.freeRequired,"capacity hold before registration");
    }
    private void tailBudget(long quota,Budget before,int n,boolean record)throws IOException{
        trace.phase(record?"TAIL_GATE_BEGIN":"RECHECK_GATE_BEGIN");
        try{
            long free=space.free(root);
            Map<Path,Item> rows=inventory(record?"TAIL":"RECHECK");
            long actual=0;for(Item i:rows.values())actual=Math.addExact(actual,i.alloc);
            trace.cap(record?"TAIL":"RECHECK",quota,free,actual,RepeatQuote.FLOOR,0);
            check(space.unit(root)==before.unit&&extFamily(rows),"unqualified repeat allocation");
            check(actual==before.quote.staged(rows,path(n),pin(n-1).size,pin(n).size),"unqualified repeat allocation");
            check(free>=RepeatQuote.FLOOR+RepeatQuote.INNER_SPARE&&quota>=Math.addExact(actual,RepeatQuote.FLOOR),"capacity changed");
        }catch(ArithmeticException e){throw new IOException("unqualified repeat allocation",e);}
        trace.phase(record?"TAIL_GATE_PASSED":"RECHECK_GATE_PASSED");
    }
    /** One already-open, no-follow verified descriptor; byte equality never establishes provenance. */
    final class Handle implements Closeable,PrivateGenerations.Source {
        final LegacyInput.Handle file;final LegacyInput.Stamp named;
        final String witness,digest;final Path path;final long length;
        Handle(Path p,long size,String digest)throws IOException{
            path=p;length=size;this.digest=digest;witness=stable.read(p);named=fd.stat(p);file=fd.open(p);
            try{recheck();}catch(IOException|RuntimeException e){file.close();throw e;}
        }
        private void identity()throws IOException{
            check(named.size==length&&named.same(file.stat())&&named.same(fd.stat(path))&&witness.equals(stable.read(path)),"retained source identity changed");
        }
        private void read(OutputStream out)throws IOException{
            identity();file.channel().position(0);ByteBuffer b=ByteBuffer.allocate(4096);MessageDigest hash=md();long left=length;
            while(left>0){b.clear();b.limit((int)Math.min(left,b.capacity()));int n=file.channel().read(b);check(n>0,"short retained source");
                if(out!=null)out.write(b.array(),0,n);hash.update(b.array(),0,n);left-=n;}
            b.clear();b.limit(1);check(file.channel().read(b)==-1&&hex(hash.digest()).equals(digest),"retained source pin changed");identity();
        }
        public void recheck()throws IOException{read(null);}
        public void copy(OutputStream out)throws IOException{read(Objects.requireNonNull(out));}
        public void close()throws IOException{file.close();}
    }
    private PrivateGenerations.ReadLease<Handle> read(int n)throws IOException{return store(n).openActive(id(n),Handle::new);}
    String verify(int n)throws IOException{
        inspect(n);
        try(PrivateGenerations.ReadLease<Handle> active=read(n)){return active.value().digest;}
    }
    PrivateGenerations.ReadLease<Handle> publish(int n,long quota)throws IOException{
        trace.phase("PUBLISH_ENTER");number(n);known();trace.phase("CHECK_FRESH_NAMESPACE");check(!exists(path(n))&&(n!=2||!exists(path(3))),"never adopt an existing or out-of-order stage");
        check(!originalJob.equals(TWO)&&!originalJob.equals(THREE),"fixture job collision");
        trace.phase("PARENT_BIND_BEGIN");String bound=store(n-1).retiredBinding(id(n-1));trace.phase("PARENT_BOUND");Budget b=budget(n,"QUOTE");
        trace.cap("QUOTE",quota,b.usable,b.retained,b.needed,b.unit);
        admit(b,quota);
        PrivateGenerations dst=store(n);PrivateGenerations.ReadLease<Handle> held=null;
        trace.phase("QUOTA_ADMITTED");trace.phase("PARENT_READER_BEGIN");
        try(PrivateGenerations.ReadLease<Handle> previous=read(n-1)){
            trace.phase("PARENT_READER_HELD");
            Handle src=previous.value();
            check(src.digest.equals(pin(n-1).hex)&&src.length==pin(n-1).size,"wrong registered predecessor");
            // Cooperative admission remains held from caller quote through settlement.
            // Re-sample after acquiring the predecessor read lease and before the first write.
            Budget fresh=budget(n,null);admit(fresh,quota);
            check(RepeatQuote.same(b.quote.before,fresh.quote.before)&&b.minimum==fresh.minimum,"unqualified repeat allocation");
            trace.phase("FRESH_QUOTE_VERIFIED");
            trace.phase("BOOTSTRAP_BEGIN");dst.bootstrapFresh(src,Long.MAX_VALUE);trace.phase("BOOTSTRAP_VERIFIED");
            trace.phase("COPIED_READER_BEGIN");held=read(n);trace.phase("COPIED_READER_HELD");check(held.value().digest.equals(src.digest)&&!held.value().named.same(src.named),"expected separate registered predecessor copy");
            final PrivateGenerations.Source next=new PrivateGenerations.Source(){
                public void recheck()throws IOException{src.recheck();check(bound.equals(store(n-1).retiredBinding(id(n-1))),"prior registration changed");}
                public void copy(OutputStream out)throws IOException{
                    byte[] chunk=new byte[4096];int size=(int)pin(n).size;
                    for(int start=0;start<size;){int count=Math.min(chunk.length,size-start);
                        for(int i=0;i<count;i++){int x=start+i;chunk[i]=(byte)(x*31+n*19+(x>>>9)*7);}
                        out.write(chunk,0,count);start+=count;}
                }
            };
            check(dst.publish(id(n),next,Long.MAX_VALUE,()->{
                tailBudget(quota,b,n,true);
                if(outsideStage!=null){outsideStage.run();tailBudget(quota,b,n,false);}
            })==PrivateGenerations.State.COMMITTED,"no follow-on commit");
            trace.phase("SETTLE_BEGIN");check(dst.settle(id(n))==PrivateGenerations.State.SETTLED,"no explicit follow-on settlement");
            trace.phase("SETTLED_VERIFIED");held.value().recheck();trace.phase("HELD_RECHECKED");return held;
        }catch(IOException|RuntimeException|Error e){if(held!=null)try{held.close();}catch(IOException close){e.addSuppressed(close);}throw e;}
    }
    void retire(int n)throws IOException{
        number(n);known();String bound=store(n-1).retiredBinding(id(n-1));PrivateGenerations dst=store(n);
        dst.retire(id(n),()->check(bound.equals(store(n-1).retiredBinding(id(n-1))),"registered parent changed"),state->{});
        check(dst.inspect(id(n))==PrivateGenerations.State.RETIRED,"retirement not verified");
    }
    String inspect(int n)throws IOException{
        number(n);known();PrivateGenerations.State s=store(n).inspect(id(n));
        check(s==PrivateGenerations.State.SETTLED||s==PrivateGenerations.State.RETIRE_INTENT||
            s==PrivateGenerations.State.RETIRE_UNLINKED||s==PrivateGenerations.State.RETIRED,"follow-on not completely issued and settled");
        return s.name();
    }
}
