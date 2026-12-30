package com.studiosubtitle;

import java.io.*;
import java.nio.channels.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardOpenOption.READ;

/**
 * Disposable Pipeline adapter only. The actual bound terminal SQLite job remains
 * under its original lease. Legacy bytes are an independent synthetic provider
 * fixture; the Android admission quiescence check is reached by the QA seed action.
 */
final class OwnedFixturePublication {
    enum State { CLEAN, STAGED, PUBLISHED, SETTLED }
    // Keep the old controller's bounded diagnostic vocabulary. The historical
    // pre-rename wait now precedes only the tiny active-pointer commit.
    enum Step { ENTRY, DISPATCH_REJECT_PHASE, DISPATCH_REJECT_GENERATION, OWNER_HINT, LEASE,
        REOPEN_SQL, CHECK_ID, OWNER_PIN, SLOT_STATE, PRE_RENAME_WAIT, WAIT_ARMED, WAIT_NOT_ARMED,
        PRE_RENAME_VERIFY, FINAL_VERIFY, LEASE_CLOSE, COMPLETE }
    static final class Trace {
        private final java.util.function.Consumer<String> sink;
        private Step current=Step.ENTRY;
        private boolean refused;
        Trace(java.util.function.Consumer<String> sink){this.sink=sink;}
        void at(Step step){current=step;try{sink.accept("PHASE="+step.name());}catch(RuntimeException ignored){}}
        private static String kind(Throwable e){
            String s=e.getClass().getSimpleName();
            return s.matches("[A-Za-z][A-Za-z0-9_]{0,62}")?s:"Other";
        }
        void refusal(Throwable e){
            if(refused)return;
            refused=true;Throwable root=e;
            for(int i=0;i<4&&root.getCause()!=null&&root.getCause()!=root;i++)root=root.getCause();
            try{sink.accept("REFUSE="+current.name()+" TYPE="+kind(e)+" ROOT="+kind(root));}catch(RuntimeException ignored){}
        }
    }
    interface Source { void write(OutputStream output) throws IOException; }
    interface Check { void run() throws IOException; }
    static final int SIZE=24607;
    static final String OLD="ed3bab97db97d2cbb6d4df91b9e30980de213d3bf9ea893b177deeca69e20532";
    static final String NEW="6f9073902d18081233fe8745c5bb0ae12411ab08988e79dbdd74a4913ed49e1b";
    static final String DIR="studio-private-generations-v1", LEGACY_DIR="studio-private-legacy-v1";
    static final UUID LEGACY_ID=UUID.fromString("c7695af3-b2ce-4d6a-bd80-2f7011ac7362");
    private static void require(boolean b,String reason)throws IOException{BoundModelJob.must(b,reason);}
    private static Path owner(Path root){return root.resolve("studio-model-owner-v1");}
    private static Path archive(Path root,UUID g){return root.resolve("studio-private-settled-"+g);}
    private static PrivateGenerations store(Path root)throws IOException{
        return new PrivateGenerations(root.resolve(DIR),
            new PrivateGenerations.Pin(SIZE,OLD),new PrivateGenerations.Pin(SIZE,NEW),OwnedFixturePublication::creationStamp,
            QualifiedCreation::stable,g->externalContext(root,g),OwnedFixturePublication::traceStore);
    }
    private static void traceStore(String phase){
        // Only fixed diagnostic tokens from the disposable store; no path, raw error, or data.
        String token=phase!=null&&phase.matches("[A-Z][A-Z0-9_]{0,47}")?phase:"UNRECOGNIZED_PHASE";
        try{android.util.Log.i("OwnedPubDiag","STORE="+token);}catch(RuntimeException ignored){}
    }
    private static String creationStamp(Path p,boolean metadataPair)throws IOException{
        try{
            android.system.StructStat stat=android.system.Os.lstat(p.toString());
            require(!metadataPair&&android.system.OsConstants.S_ISREG(stat.st_mode)&&stat.st_nlink==1,
                "invalid private creation inode");
            return stat.st_dev+" "+stat.st_ino+" "+stat.st_ctim.tv_sec+" "+stat.st_ctim.tv_nsec;
        }catch(android.system.ErrnoException e){throw new IOException("private creation stamp unavailable",e);}
    }
    private static boolean exists(Path p)throws IOException{return ExclusiveTransferSlot.attributes(p)!=null;}
    private static byte[] marker(UUID g){
        return ("STUDIO_MODEL_OWNER 2\n"+OwnedFixtureWorker.SPEC.identity(g)+"\n").getBytes(StandardCharsets.US_ASCII);
    }
    private static void markerPin(Path p,UUID g)throws IOException{
        byte[] expected=marker(g);
        BasicFileAttributes a=ExclusiveTransferSlot.attributes(p);
        require(a!=null&&a.isRegularFile()&&a.size()==expected.length,"unknown external owner receipt");
        try(InputStream in=Files.newInputStream(p,READ,NOFOLLOW_LINKS)){
            byte[] actual=new byte[expected.length];int count=0;
            while(count<actual.length){int n=in.read(actual,count,actual.length-count);require(n>0,"short external owner");count+=n;}
            require(in.read()==-1&&Arrays.equals(expected,actual),"external owner identity changed");
        }
    }
    /** Context registered with the operation only after the worker's original terminal
     * SQLite checks. Read raw bytes boundedly after SQL close; this never opens SQLite
     * or its mutex. Unknown/dirty inventory holds. The owner rename preserves its tuple. */
    private static long sqliteExtent(Path db)throws IOException{
        require(OwnedFixtureChunks.NAME.equals(db.getFileName().toString()),"unexpected terminal name");
        Set<String> want=new HashSet<>(Arrays.asList("writer.lock",OwnedFixtureChunks.NAME));
        try(DirectoryStream<Path> entries=Files.newDirectoryStream(db.getParent())){
            for(Path child:entries)require(want.remove(child.getFileName().toString()),"unknown terminal inventory");
        }
        require(want.isEmpty(),"incomplete terminal inventory");
        BasicFileAttributes a=Files.readAttributes(db,BasicFileAttributes.class,NOFOLLOW_LINKS);
        require(a.isRegularFile()&&a.size()>0&&a.size()<=OwnedFixtureChunks.FILE_ALLOWANCE,"invalid terminal extent");
        return a.size();
    }
    private static String sqliteDigest(Path db,long n)throws IOException{
        java.security.MessageDigest digest=BoundModelJob.sha();
        try(InputStream in=Files.newInputStream(db,READ,NOFOLLOW_LINKS)){
            byte[] chunk=new byte[4096];long count=0;
            while(count<n){
                int r=in.read(chunk,0,(int)Math.min(chunk.length,n-count));
                require(r>0,"short terminal SQLite");
                count+=r;digest.update(chunk,0,r);
            }
            require(in.read()==-1,"unexpected terminal extent");
        }
        return BoundModelJob.hex(digest.digest());
    }
    private static String externalContext(Path root,UUID g)throws IOException{
        Objects.requireNonNull(g);
        boolean live=exists(owner(root)), archived=exists(archive(root,g));
        require(live!=archived,"ambiguous external context");
        Path receipt=live?owner(root):archive(root,g);
        Path db=BoundModelJob.location(root,g).resolve(OwnedFixtureChunks.NAME);
        markerPin(receipt,g);
        String ownerStamp=QualifiedCreation.stable(receipt);
        long dbSize=sqliteExtent(db);
        String dbStamp=QualifiedCreation.stable(db);
        String dbHash=sqliteDigest(db,dbSize);
        require(dbSize==sqliteExtent(db)&&dbStamp.equals(QualifiedCreation.stable(db)),"terminal SQLite changed");
        markerPin(receipt,g);
        require(live==exists(owner(root))&&archived==exists(archive(root,g))&&
            ownerStamp.equals(QualifiedCreation.stable(receipt)),"owner context changed");
        String canonical="PG-EXTERNAL-1\n"+g+"\n"+ownerStamp+"\n"+dbStamp+"\n"+dbSize+"\n"+
            BoundModelJob.digest(marker(g))+"\n"+dbHash+"\n";
        String context=BoundModelJob.digest(canonical.getBytes(StandardCharsets.US_ASCII));
        // Independent host test compares only these bounded synthetic fixture tuples
        // against its own raw owner/SQLite readbacks. No path or source data is logged.
        try{
            android.util.Log.i("OwnedPubDiag","CONTEXT_OWNER="+ownerStamp);
            android.util.Log.i("OwnedPubDiag","CONTEXT_SQLITE="+dbStamp);
            android.util.Log.i("OwnedPubDiag","CONTEXT_SHA="+context);
        }catch(RuntimeException ignored){}
        return context;
    }
    /** Called only by an explicit instrumentation seed under the real empty-inventory
     * Android admission mutex. No legacy file is ever adopted by path/tag/hash. */
    static void seedPredecessor(Path root)throws IOException{
        require(!exists(root.resolve(DIR))&&!exists(root.resolve(LEGACY_DIR))&&!exists(owner(root)),"fixture not virgin");
        byte[] bytes=new byte[SIZE];Arrays.fill(bytes,(byte)'O');
        Path legacy=root.resolve(LEGACY_DIR);
        LegacyInput.seedFixture(legacy,LEGACY_ID,bytes);
        try(LegacyInput source=LegacyInput.open(legacy,LEGACY_ID,SIZE,OLD,Long.MAX_VALUE,new LegacyAndroid())){
            store(root).bootstrap(source,Long.MAX_VALUE);
        }
        store(root).verifyBase();
    }
    /** The external owner hint is not authority. Check the exact existing transfer or archive
     * while the store lock is held, in addition to its local receipt and active-pointer checks. */
    private static void readerOwner(Path root,UUID g,String digest)throws IOException{
        boolean live=exists(owner(root)), archived=exists(archive(root,g));
        require(live!=archived,"missing or duplicate read authority");
        if(archived) require(NEW.equals(digest)&&exists(root.resolve(DIR).resolve("settled")),"premature archive for active reader");
        markerPin(live?owner(root):archive(root,g),g);
    }
    static <T extends Closeable> PrivateGenerations.ReadLease<T> acquireReader(Path root,UUID g,PrivateGenerations.Opener<T> acquire)throws IOException{
        Objects.requireNonNull(g);Objects.requireNonNull(acquire);
        // The raw terminal-context read must not open/close a SQLite inode while a
        // cooperative job transaction owns it. Hold the original job lease only
        // through selection, never through the caller's subsequent model consumption.
        PrivateGenerations.ReadLease<T> result=null;
        try(BoundModelJob j=new BoundModelJob(root,g,OwnedFixtureWorker.SPEC)){
            require(j.dir.equals(BoundModelJob.location(root,g)),"wrong reader context");
            result=store(root).openActive(g,(path,size,digest)->{
                readerOwner(root,g,digest);
                T held=Objects.requireNonNull(acquire.open(path,size,digest));
                try { readerOwner(root,g,digest);return held; }
                catch(IOException|RuntimeException|Error e){
                    try{held.close();}catch(IOException close){e.addSuppressed(close);}throw e;
                }
            });
        }catch(IOException|RuntimeException|Error e){
            if(result!=null)try{result.close();}catch(IOException close){e.addSuppressed(close);}
            throw e;
        }
        return result;
    }
    static boolean fresh(Path root)throws IOException{
        if(!exists(root.resolve(DIR))) return !exists(root.resolve(LEGACY_DIR));
        store(root).verifyBase();
        return true;
    }
    static State state(Path root,UUID g)throws IOException{
        if(!exists(root.resolve(DIR))){
            require(!exists(root.resolve(LEGACY_DIR))&&!exists(archive(root,g))&&exists(owner(root)),"unknown missing generation store");
            markerPin(owner(root),g);return State.CLEAN; // ordinary transfer-only fixture; publication requires explicit bootstrap
        }
        PrivateGenerations.State s=store(root).inspect(g);
        boolean live=exists(owner(root)), archived=exists(archive(root,g));
        require(!(live&&archived),"duplicate external owner receipts");
        switch(s){
            case BASE:
                require(!archived,"unexpected archived owner");
                if(live)markerPin(owner(root),g);
                return State.CLEAN;
            case STAGED:
                require(live&&!archived,"staged external owner missing");
                markerPin(owner(root),g);return State.STAGED;
            case COMMITTED:
                require(live&&!archived,"committed external owner missing");
                markerPin(owner(root),g);return State.PUBLISHED;
            case SETTLED:
                // If the process died after local commit/settle but before archive
                // rename, expose explicit Settle again, never release on cold read.
                require(live||archived,"settled external owner receipt missing");
                markerPin(live?owner(root):archive(root,g),g);
                return live?State.PUBLISHED:State.SETTLED;
            case RETIRE_INTENT:
            case RETIRE_UNLINKED:
            case RETIRED:
                require(!live&&archived,"retirement without settled archive");
                markerPin(archive(root,g),g);
                return State.SETTLED;
            default: throw new IOException("unknown local state");
        }
    }
    static void publish(BoundModelJob job,UUID g,Source source,Check beforePointer,Trace trace)throws IOException{
        Path root=job.dir.getParent();
        trace.at(Step.CHECK_ID);
        require(job.dir.equals(BoundModelJob.location(root,g))&&job.spec.total==SIZE&&NEW.equals(job.spec.pin),"wrong terminal source");
        trace.at(Step.OWNER_PIN);markerPin(owner(root),g);
        trace.at(Step.SLOT_STATE);
        require(exists(root.resolve(DIR)),"explicit predecessor bootstrap required");
        State p=state(root,g);require(p==State.CLEAN||p==State.STAGED,"already committed");
        PrivateGenerations.Source terminal=new PrivateGenerations.Source(){
            public void copy(OutputStream out)throws IOException {source.write(out);}
            public void recheck()throws IOException {
                trace.at(Step.PRE_RENAME_VERIFY);
                markerPin(owner(root),g);
                OwnedFixtureChunks.closed(job,g,OwnedFixtureWorker.SPEC,true);
            }
        };
        try{
            PrivateGenerations.State s=store(root).publish(g,terminal,Long.MAX_VALUE,()->{
                trace.at(Step.PRE_RENAME_WAIT);beforePointer.run();
            });
            trace.at(Step.FINAL_VERIFY);
            require(s==PrivateGenerations.State.COMMITTED&&state(root,g)==State.PUBLISHED,"pointer commit not independently verified");
        }catch(IOException|RuntimeException e){trace.refusal(e);throw e;}
    }
    /** Explicit debug retirement only: hold admission vacant, then the original terminal SQLite
     * writer lease, then the private store writer lease. No reader or cold reopen invokes it. */
    static void retire(Path root,UUID g,PrivateGenerations.RetirementBoundary boundary)throws IOException{
        Objects.requireNonNull(g);Objects.requireNonNull(boundary);
        new ExclusiveTransferSlot(root).legacy(()->{
            require(!exists(owner(root)), "unsettled model owner");
            Path receipt=archive(root,g);
            markerPin(receipt,g);
            String archiveStamp=creationStamp(receipt,false);
            try(BoundModelJob j=new BoundModelJob(root,g,OwnedFixtureWorker.SPEC)){
                Path sqlite=j.dir.resolve(OwnedFixtureChunks.NAME);
                String dbStamp=creationStamp(sqlite,false);
                long dbSize=Files.readAttributes(sqlite,BasicFileAttributes.class,NOFOLLOW_LINKS).size();
                PrivateGenerations.Check verify=()->{
                    require(!exists(owner(root)),"unexpected live owner");
                    markerPin(receipt,g);
                    require(archiveStamp.equals(creationStamp(receipt,false)),"archived owner replaced");
                    OwnedFixtureChunks.closed(j,g,OwnedFixtureWorker.SPEC,true);
                    require(dbStamp.equals(creationStamp(sqlite,false))&&
                        dbSize==Files.readAttributes(sqlite,BasicFileAttributes.class,NOFOLLOW_LINKS).size(),
                        "terminal SQLite replaced");
                };
                verify.run();
                store(root).retire(g,verify,boundary);
                verify.run();
            }
        });
    }
    interface RepeatOperation {void run(RepeatFixture q)throws IOException;}
    /** This callback is reached only by an explicit disposable Pipeline action; the
     * original archived transfer keeps the original admission and job writer fences. */
    static void repeat(Path root,UUID g,RepeatOperation action)throws IOException{
        repeat(root,g,RepeatTrace.NONE,action);
    }
    static void repeat(Path root,UUID g,RepeatTrace trace,RepeatOperation action)throws IOException{
        trace.phase("ADMISSION_BEGIN");Path admission=root.resolve("studio-model-admission-v1.lock");
        BasicFileAttributes a=Files.readAttributes(admission,BasicFileAttributes.class,NOFOLLOW_LINKS);
        require(a.isRegularFile()&&a.size()==0,"missing original admission mutex");
        new ExclusiveTransferSlot(root).legacy(()->{
            trace.phase("ADMISSION_LOCKED");require(!exists(owner(root)),"original transfer not archived");
            Path receipt=archive(root,g);markerPin(receipt,g);trace.phase("ORIGINAL_OWNER_VERIFIED");
            try(BoundModelJob j=new BoundModelJob(root,g,OwnedFixtureWorker.SPEC)){
                OwnedFixtureChunks.closed(j,g,OwnedFixtureWorker.SPEC,true);
                trace.phase("ORIGINAL_SQL_VERIFIED");PrivateGenerations base=store(root);String before=base.retiredBinding(g);trace.phase("ORIGINAL_RETIRED_VERIFIED");
                RepeatFixture q=new RepeatFixture(root,g,base,new PrivateGenerations.Pin(SIZE,NEW),
                    OwnedFixturePublication::creationStamp,QualifiedCreation::stable,new LegacyAndroid(),new RepeatAndroidSpace(),
                    Arrays.asList(root.resolve(DIR),root.resolve(LEGACY_DIR),receipt,j.dir,admission));
                // A repeatable source under the actual archived terminal writer lease. Never
                // manufacture these bytes from the HTTP fixture or accept a caller path.
                Path sql=j.dir.resolve(OwnedFixtureChunks.NAME);
                String sqliteStamp=QualifiedCreation.stable(sql);
                q.terminal=new RepeatFixture.TerminalSource(){
                    public String binding()throws IOException{
                        require(before.equals(base.retiredBinding(g))&&sqliteStamp.equals(QualifiedCreation.stable(sql)),"terminal source changed");
                        return BoundModelJob.digest(("ROLL-ANDROID-TERMINAL-1\n"+g+"\n"+before+"\n"+sqliteStamp+"\n"+SIZE+"\n"+NEW+"\n").getBytes(StandardCharsets.US_ASCII));
                    }
                    public byte[] bytes()throws IOException{
                        String expected=binding();byte[] bytes=new byte[SIZE];int[] written={0};
                        OwnedFixtureChunks.copyTerminal(j,g,OwnedFixtureWorker.SPEC,new OutputStream(){
                            @Override public void write(int b)throws IOException{
                                require(written[0]<bytes.length,"terminal source exceeds fixture cap");bytes[written[0]++]=(byte)b;
                            }
                            @Override public void write(byte[] b,int o,int n)throws IOException{
                                require(n>=0&&n<=bytes.length-written[0],"terminal source exceeds fixture cap");
                                System.arraycopy(b,o,bytes,written[0],n);written[0]+=n;
                            }
                        });
                        require(written[0]==SIZE&&NEW.equals(BoundModelJob.digest(bytes))&&expected.equals(binding()),"terminal source changed or incomplete");
                        return bytes;
                    }
                };
                q.trace=trace;action.run(q);
                require(before.equals(base.retiredBinding(g)),"original retired context changed");
                OwnedFixtureChunks.closed(j,g,OwnedFixtureWorker.SPEC,true);
            }
        });
    }
    /** Caller holds admission and the original SQLite generation writer lease.
     * First persist local settlement, then release existing external owner by
     * atomic archive rename. Both local generations remain untouched. */
    static void settle(BoundModelJob job,UUID g)throws IOException{
        Path root=job.dir.getParent();
        require(job.dir.equals(BoundModelJob.location(root,g))&&job.spec.total==SIZE&&NEW.equals(job.spec.pin),"wrong settlement generation");
        require(state(root,g)==State.PUBLISHED,"no committed generation");
        markerPin(owner(root),g);
        require(!exists(archive(root,g)),"unexpected archive receipt");
        require(store(root).settle(g)==PrivateGenerations.State.SETTLED,"local settlement not verified");
        markerPin(owner(root),g);
        Files.move(owner(root),archive(root,g),ATOMIC_MOVE);
        BoundModelJob.syncDir(root);
        require(!exists(owner(root))&&state(root,g)==State.SETTLED,"external archive not verified");
    }
}
