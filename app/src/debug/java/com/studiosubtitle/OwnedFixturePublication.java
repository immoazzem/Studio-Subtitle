package com.studiosubtitle;

import java.io.*;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.util.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.*;
import static java.nio.file.StandardOpenOption.*;

/** Single synthetic, pre-seeded noBackup slot. Not in an installed-model directory.
 * A fresh candidate is never adopted from its name/length, and nothing is unlinked
 * to "make room" for a rename. Same-UID malicious writers and power cuts are not tested. */
final class OwnedFixturePublication {
    enum State { CLEAN, STAGED, PUBLISHED, SETTLED }
    // Diagnostic only: a fixed operation vocabulary, bounded exception class names and
    // no paths, messages, source data, stack traces or authorization inputs.
    enum Step { ENTRY, DISPATCH_REJECT_PHASE, DISPATCH_REJECT_GENERATION, OWNER_HINT, LEASE,
        REOPEN_SQL, CHECK_ID, OWNER_PIN, SLOT_STATE, OLD_PIN, CREATE, STREAM, FORCE, CLOSE_CANDIDATE,
        READBACK, LINK, DIR_SYNC, STAGED_VERIFY, PRE_RENAME_WAIT, WAIT_ARMED, WAIT_NOT_ARMED,
        PRE_RENAME_VERIFY, RENAME, FINAL_SYNC, FINAL_VERIFY, LEASE_CLOSE, COMPLETE }
    static final class Trace {
        private final java.util.function.Consumer<String> sink;
        private Step current=Step.ENTRY;
        private boolean refused;
        Trace(java.util.function.Consumer<String> sink){this.sink=sink;}
        private void emit(String fixed){try{sink.accept(fixed);}catch(RuntimeException ignored){/* not authority */}}
        void at(Step step){current=step;emit("PHASE="+step.name());}
        private static String kind(Throwable e){
            String s=e.getClass().getSimpleName();
            return s.matches("[A-Za-z][A-Za-z0-9_]{0,62}")?s:"Other";
        }
        void refusal(Throwable e){
            if(refused)return;
            refused=true;
            Throwable root=e;
            for(int i=0;i<4&&root.getCause()!=null&&root.getCause()!=root;i++)root=root.getCause();
            emit("REFUSE="+current.name()+" TYPE="+kind(e)+" ROOT="+kind(root));
        }
    }
    interface Source { void write(OutputStream output) throws IOException; }
    interface Check { void run() throws IOException; }
    private static final int SIZE=24607;
    private static final String OLD="ed3bab97db97d2cbb6d4df91b9e30980de213d3bf9ea893b177deeca69e20532";
    private static final String NEW="6f9073902d18081233fe8745c5bb0ae12411ab08988e79dbdd74a4913ed49e1b";
    private static final String DIR="studio-owned-publication-fixture-v1", DEST="synthetic-slot.bin";
    private static void require(boolean b,String reason)throws IOException{BoundModelJob.must(b,reason);}
    private static String candidate(UUID g){return "candidate-"+g+".part";}
    private static String anchor(UUID g){return "candidate-"+g+".anchor";}
    private static String archive(UUID g){return "owner-settled-"+g;}
    private static Path owner(Path root){return root.resolve("studio-model-owner-v1");}
    // Hard limit the opened read, as well as its earlier stat. Never follow a file symlink.
    private static void pin(Path path,int size,String expected)throws IOException{
        BasicFileAttributes a=ExclusiveTransferSlot.attributes(path);
        require(a!=null&&a.isRegularFile()&&a.size()==size,"wrong fixture file or extent");
        MessageDigest hash=BoundModelJob.sha();int count=0;byte[] buffer=new byte[4096];
        try(InputStream in=Files.newInputStream(path,READ,NOFOLLOW_LINKS)){
            for(int n;(n=in.read(buffer,0,Math.min(buffer.length,size-count+1)))!=-1;){
                require(n>0&&n<=size-count,"oversized fixture");hash.update(buffer,0,n);count+=n;
            }
        }
        require(count==size&&expected.equals(BoundModelJob.hex(hash.digest())),"fixture independent pin");
    }
    private static byte[] marker(UUID g){
        String key=BoundModelJob.digest("http://127.0.0.1:37372/model".getBytes(StandardCharsets.UTF_8));
        return ("STUDIO_MODEL_OWNER 2\n"+g+"\nqa-owned-original.bin\n"+key+"\n"+SIZE+"\n"+NEW+"\n").getBytes(StandardCharsets.US_ASCII);
    }
    private static void markerPin(Path p,UUID g)throws IOException{
        byte[] expected=marker(g);pin(p,expected.length,BoundModelJob.digest(expected));
    }
    private static Set<String> entries(Path dir)throws IOException{
        BasicFileAttributes d=ExclusiveTransferSlot.attributes(dir);
        require(d!=null&&d.isDirectory(),"unknown synthetic directory");
        Set<String> names=new HashSet<>();
        try(DirectoryStream<Path> stream=Files.newDirectoryStream(dir)){
            for(Path p:stream){require(names.size()<4,"unknown fixture inventory");names.add(p.getFileName().toString());}
        }
        return names;
    }
    static boolean fresh(Path root)throws IOException{
        Path d=root.resolve(DIR);
        if(ExclusiveTransferSlot.attributes(d)==null)return true;
        require(entries(d).equals(Collections.singleton(DEST)),"publication history has no generation");
        pin(d.resolve(DEST),SIZE,OLD);return true;
    }
    static State state(Path root,UUID g)throws IOException{
        Path d=root.resolve(DIR);
        if(ExclusiveTransferSlot.attributes(d)==null)return State.CLEAN; // transfer only, not a publication slot
        Set<String> names=entries(d);Path target=d.resolve(DEST),a=d.resolve(anchor(g)),c=d.resolve(candidate(g));
        if(names.equals(Collections.singleton(DEST))){pin(target,SIZE,OLD);return State.CLEAN;}
        if(names.equals(new HashSet<>(Arrays.asList(DEST,candidate(g),anchor(g))))){
            pin(target,SIZE,OLD);pin(c,SIZE,NEW);requireRegular(a);
            require(Files.isSameFile(c,a),"candidate not held by exact generation anchor");return State.STAGED;
        }
        boolean settled=names.contains(archive(g));
        Set<String> expect=new HashSet<>(Arrays.asList(DEST,anchor(g)));if(settled)expect.add(archive(g));
        require(names.equals(expect),"unknown, foreign or incomplete fixture inventory");
        pin(target,SIZE,NEW);requireRegular(a);require(Files.isSameFile(target,a),"wrong installed fixture inode");
        if(settled){markerPin(d.resolve(archive(g)),g);return State.SETTLED;}
        return State.PUBLISHED;
    }
    private static void requireRegular(Path path)throws IOException{
        BasicFileAttributes a=ExclusiveTransferSlot.attributes(path);
        require(a!=null&&a.isRegularFile(),"nonregular generation witness");
    }
    static void publish(BoundModelJob job,UUID g,Source source,Check beforeRename)throws IOException{
        publish(job,g,source,beforeRename,new Trace(line->{}));
    }
    static void publish(BoundModelJob job,UUID g,Source source,Check beforeRename,Trace trace)throws IOException{
        try{publishChecked(job,g,source,beforeRename,trace);}
        catch(IOException|RuntimeException e){trace.refusal(e);throw e;}
    }
    private static void publishChecked(BoundModelJob job,UUID g,Source source,Check beforeRename,Trace trace)throws IOException{
        Path root=job.dir.getParent(),d=root.resolve(DIR),c=d.resolve(candidate(g)),a=d.resolve(anchor(g));
        trace.at(Step.CHECK_ID);
        require(job.dir.equals(BoundModelJob.location(root,g))&&job.spec.total==SIZE&&NEW.equals(job.spec.pin),"wrong publication generation");
        trace.at(Step.OWNER_PIN);markerPin(owner(root),g);
        trace.at(Step.SLOT_STATE);State current=state(root,g);
        if(current==State.CLEAN){
            // Refuse an unseeded or unknown destination; never create/replace it by guesswork.
            trace.at(Step.OLD_PIN);pin(d.resolve(DEST),SIZE,OLD);
            Set<OpenOption> flags=new HashSet<>(Arrays.asList(CREATE_NEW,WRITE,NOFOLLOW_LINKS));
            trace.at(Step.CREATE);
            try(FileChannel out=FileChannel.open(c,flags,PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))){
                trace.at(Step.STREAM);source.write(Channels.newOutputStream(out));
                trace.at(Step.FORCE);out.force(true);trace.at(Step.CLOSE_CANDIDATE);
            }
            trace.at(Step.READBACK);pin(c,SIZE,NEW);
            trace.at(Step.LINK);Files.createLink(a,c);
            trace.at(Step.DIR_SYNC);BoundModelJob.syncDir(d);
        }else require(current==State.STAGED,"publication already performed");
        trace.at(Step.STAGED_VERIFY);require(state(root,g)==State.STAGED,"unverified publication candidate");
        trace.at(Step.PRE_RENAME_WAIT);beforeRename.run(); // optional bounded diagnostic wait; has no authority to approve bytes
        // Reopen the complete representation after any wait. The generation lease remains held.
        trace.at(Step.PRE_RENAME_VERIFY);markerPin(owner(root),g);require(state(root,g)==State.STAGED,"candidate or predecessor changed");
        trace.at(Step.RENAME);Files.move(c,d.resolve(DEST),ATOMIC_MOVE,REPLACE_EXISTING);
        trace.at(Step.FINAL_SYNC);BoundModelJob.syncDir(d);
        trace.at(Step.FINAL_VERIFY);require(state(root,g)==State.PUBLISHED,"finalized destination not independently verified");
    }
    /** Caller holds BOTH admission + exact generation writer leases and has just reopened and
     * pinned the full SQLite receipt. One rename releases the owner AND leaves its exact
     * archived receipt. No unlink window, external target, or free-standing release callback. */
    static void settle(BoundModelJob job,UUID g)throws IOException{
        Path root=job.dir.getParent(),d=root.resolve(DIR);
        require(job.dir.equals(BoundModelJob.location(root,g))&&job.spec.total==SIZE&&NEW.equals(job.spec.pin),"wrong settlement generation");
        require(state(root,g)==State.PUBLISHED,"finalized fixture not confirmed");markerPin(owner(root),g);
        require(ExclusiveTransferSlot.attributes(d.resolve(archive(g)))==null,"duplicate settlement");
        Files.move(owner(root),d.resolve(archive(g)),ATOMIC_MOVE);
        BoundModelJob.syncDir(d);BoundModelJob.syncDir(root);
        require(ExclusiveTransferSlot.attributes(owner(root))==null&&state(root,g)==State.SETTLED,"settlement not confirmed");
    }
}
