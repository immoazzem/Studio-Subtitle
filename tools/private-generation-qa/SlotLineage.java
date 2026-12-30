package com.studiosubtitle;

import java.io.*;
import java.nio.channels.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.security.*;
import java.util.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.*;
import static com.studiosubtitle.PrivateGenerations.State;

/** Fixed synthetic lineage only. The caller holds the original admission + job fence for
 * each action. The permanent original store is a read-only root, NOT a cleanup candidate.
 * The two enrolled bodies live in ONE independently registered PrivateGenerations store. */
final class SlotLineage {
    static final String DIR="studio-slot-qa-v1", FIRST="studio-slot-qa-first", SWITCH="studio-slot-qa-switch";
    static final long B2=57391, B3=98333;
    static final UUID JOB=UUID.fromString("0bbd79a8-ff39-4d49-91a2-35e08a94c3d1");
    interface Legacy {String read() throws IOException;}
    interface Boundary {void hit(String state) throws IOException;}
    private static final Set<PosixFilePermission> RW=PosixFilePermissions.fromString("rw-------"),RO=PosixFilePermissions.fromString("r--------");
    final RepeatFixture q; final Path d,first,sw; final Legacy legacy;
    private final PrivateGenerations store;
    Boundary boundary=x->{};
    SlotLineage(RepeatFixture q,Legacy legacy){
        this.q=q;this.legacy=legacy;d=q.root.resolve(DIR);first=q.root.resolve(FIRST);sw=q.root.resolve(SWITCH);
        store=new PrivateGenerations(d,new PrivateGenerations.Pin(B2,RepeatFixture.SECOND),new PrivateGenerations.Pin(B3,RepeatFixture.THIRD),
            q.change,q.stable,job->{need(JOB.equals(job),"unknown slot job");return hash(firstReceipt(false));},x->{});
    }
    private static void need(boolean b,String why)throws IOException{if(!b)throw new IOException(why);}
    static String hash(String s){
        try{byte[] v=MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.US_ASCII));StringBuilder out=new StringBuilder();
            for(byte b:v)out.append(Character.forDigit((b&255)>>>4,16)).append(Character.forDigit(b&15,16));return out.toString();}
        catch(NoSuchAlgorithmException e){throw new AssertionError(e);}
    }
    private static boolean exists(Path p)throws IOException{
        try{Files.readAttributes(p,BasicFileAttributes.class,NOFOLLOW_LINKS);return true;}catch(NoSuchFileException e){return false;}
    }
    private void known()throws IOException{
        try(DirectoryStream<Path> xs=Files.newDirectoryStream(q.root,"studio-slot-qa-*")){
            for(Path p:xs)need(p.equals(d)||p.equals(first)||p.equals(sw)||p.equals(q.root.resolve(SlotSeed.NAME)),"unknown rolling namespace");
        }
        // No migration/adoption of the older independently active histories.
        need(!exists(q.root.resolve(RepeatFixture.PREFIX+2))&&!exists(q.root.resolve(RepeatFixture.PREFIX+3)),"separate repeat histories not eligible");
    }
    private String origin()throws IOException{
        need(!JOB.equals(q.originalJob),"fixture job collision");
        String terminal=q.original.retiredBinding(q.originalJob),old=legacy.read();
        need(old!=null&&old.matches("[a-f0-9]{64}"),"unqualified legacy context");
        return q.originalJob+"\n"+terminal+"\n"+old+"\n";
    }
    private String stamp(Path p)throws IOException{
        String s=q.stable.read(p);need(PrivateGenerations.qualified(s),"unqualified slot identity");
        RepeatFixture.Item a=q.space.item(p);String[] t=s.split(" ");
        need(!a.dir&&t[0].equals(Long.toString(a.dev))&&t[1].equals(Long.toString(a.ino))&&t[6].equals("61267"),"unsupported slot identity");return s;
    }
    private String dirId()throws IOException{
        RepeatFixture.Item p=q.space.item(q.root),a=q.space.item(d);
        need(p.dir&&a.dir&&a.dev==p.dev&&a.ino>0&&a.bytes==4096&&Files.getPosixFilePermissions(d,NOFOLLOW_LINKS).equals(PosixFilePermissions.fromString("rwx------")),"unqualified rolling directory");
        return a.dev+" "+a.ino+"\n";
    }
    static String text(Path p)throws IOException{
        BasicFileAttributes a=Files.readAttributes(p,BasicFileAttributes.class,NOFOLLOW_LINKS);
        need(a.isRegularFile()&&a.size()>0&&a.size()<=1024&&Files.getPosixFilePermissions(p,NOFOLLOW_LINKS).equals(RO),"incomplete rolling receipt");
        byte[] data=new byte[(int)a.size()];
        try(DataInputStream in=new DataInputStream(Files.newInputStream(p,READ,NOFOLLOW_LINKS))){in.readFully(data);need(in.read()==-1,"unstable rolling receipt");}
        return new String(data,StandardCharsets.US_ASCII);
    }
    interface Record {String make()throws IOException;}
    static void issue(Path p,Record r)throws IOException{
        try(FileChannel ch=FileChannel.open(p,new HashSet<OpenOption>(Arrays.asList(CREATE_NEW,WRITE,NOFOLLOW_LINKS)),PosixFilePermissions.asFileAttribute(RW))){
            String v=r.make();byte[] b=v.getBytes(StandardCharsets.US_ASCII);need(b.length>0&&b.length<=1024,"rolling receipt too large");
            Channels.newOutputStream(ch).write(b);Files.setPosixFilePermissions(p,RO);ch.force(true);
        }
        try(FileChannel ch=FileChannel.open(p.getParent(),READ,NOFOLLOW_LINKS)){ch.force(true);}
    }
    private String firstPrefix()throws IOException{
        Path bo=d.resolve("base.owner"),bc=d.resolve("base.creation");
        return "SLOT-ROOT-1\n"+origin()+dirId()+stamp(first)+"\n"+stamp(bo)+"\n"+stamp(bc)+"\n"+hash(text(bo)+text(bc))+"\n";
    }
    private String firstReceipt(boolean oldActive)throws IOException{
        String raw=text(first),header=firstPrefix();need(raw.startsWith(header)&&raw.endsWith("\n"),"unissued rolling root");
        String active=raw.substring(header.length(),raw.length()-1);
        need(PrivateGenerations.qualified(active)&&(!oldActive||active.equals(stamp(d.resolve("active")))),"replaced rolling predecessor pointer");return raw;
    }
    private String switchReceipt(boolean staged,boolean settled)throws IOException{
        Path pointer=d.resolve(staged?"pointer.next":"active"),journal=d.resolve(settled?"settled":"operation"),issuance=d.resolve("retire.issuance");
        return "SLOT-SWITCH-1\n"+hash(firstReceipt(staged))+"\n"+stamp(sw)+"\n"+stamp(pointer)+"\n"+stamp(journal)+"\n"+stamp(issuance)+"\n"+
            hash(text(pointer)+text(journal)+text(issuance))+"\n";
    }
    private void switched(boolean staged,boolean settled)throws IOException{
        need(text(sw).equals(switchReceipt(staged,settled)),"unissued rolling switch");
    }
    private static long rounded(long bytes){return Math.multiplyExact(Math.floorDiv(Math.addExact(bytes,4095),4096),4096);}
    static final class Budget {final long min,retained,peak,used,free;
        Budget(long min,long retained,long peak,long used,long free){this.min=min;this.retained=retained;this.peak=peak;this.used=used;this.free=free;}}
    Budget quote()throws IOException{
        known();
        try{
            RepeatFixture.Budget b=q.budget(2);long ext=b.quote.extra;
            // Complete maximum for this two-update grammar: one directory, two locks,
            // nine one-block receipt files (seven inside + two outside), only two bodies.
            long peak=Math.addExact(Math.addExact(10L*4096,Math.addExact(rounded(B2),rounded(B3))),14L*ext);
            long used=0;Set<String> seen=new HashSet<>();
            for(RepeatFixture.Item i:b.quote.before.values())seen.add(i.dev+":"+i.ino);
            List<Path> own=new ArrayList<>();
            for(Path p:Arrays.asList(d,first,sw))if(exists(p))own.add(p);
            if(exists(d)){
                dirId();
                try(DirectoryStream<Path> xs=Files.newDirectoryStream(d)){for(Path p:xs){need(own.size()<14,"oversize rolling inventory");own.add(p);}}
            }
            long dev=q.space.item(q.root).dev;
            for(Path p:own){
                RepeatFixture.Item i=q.space.item(p);
                need(i.dev==dev&&i.ino>0&&i.dir==p.equals(d)&&i.bytes>=0&&i.alloc==Math.addExact(rounded(i.bytes),ext)&&seen.add(i.dev+":"+i.ino),"unqualified rolling allocation");
                used=Math.addExact(used,i.alloc);
            }
            need(used<=peak,"rolling allocation exceeds maximum");long min=Math.addExact(Math.addExact(b.retained,peak),RepeatQuote.FLOOR);
            return new Budget(min,b.retained,peak,used,b.usable);
        }catch(ArithmeticException e){throw new IOException("unqualified rolling allocation",e);}
    }
    private void admit(long quota)throws IOException{
        Budget b=quote();need(quota>=b.min&&b.free>=Math.addExact(RepeatQuote.FLOOR+RepeatQuote.INNER_SPARE,b.peak-b.used),"slot capacity hold");
    }
    private PrivateGenerations.Source synthetic(int n,String bound){
        return new PrivateGenerations.Source(){
            public void recheck()throws IOException{need(bound.equals(origin()),"rolling origin changed");}
            public void copy(OutputStream out)throws IOException{
                byte[] b=new byte[4096];int end=n==2?(int)B2:(int)B3;
                for(int x=0;x<end;){int len=Math.min(b.length,end-x);for(int i=0;i<len;i++){int v=x+i;b[i]=(byte)(v*31+n*19+(v>>>9)*7);}out.write(b,0,len);x+=len;}
            }
        };
    }
    void enroll(long quota)throws IOException{
        known();need(!exists(d)&&!exists(first)&&!exists(sw),"never adopt rolling enrollment");String anchor=origin();admit(quota);
        store.bootstrapFresh(synthetic(2,anchor),Long.MAX_VALUE);
        admit(quota);need(anchor.equals(origin()),"rolling origin changed");store.verifyBase();
        issue(first,()->firstPrefix()+stamp(d.resolve("active"))+"\n");need(inspect()==State.BASE,"first rolling publication not verified");
    }
    State inspect()throws IOException{
        known();quote();need(exists(d)&&exists(first),"rolling registration absent");firstReceipt(false);
        State s=store.inspect(JOB);
        if(s==State.BASE){need(!exists(sw),"unexpected switch issuance");firstReceipt(true);}
        else switched(s==State.STAGED,s!=State.STAGED&&s!=State.COMMITTED);
        return s;
    }
    PrivateGenerations.ReadLease<RepeatFixture.Handle> open()throws IOException{
        State before=inspect();PrivateGenerations.ReadLease<RepeatFixture.Handle> h=store.openActive(JOB,(p,size,hx)->q.new Handle(p,size,hx));
        try{need(before==inspect(),"rolling selection changed");h.value().recheck();return h;}
        catch(IOException|RuntimeException|Error e){try{h.close();}catch(IOException c){e.addSuppressed(c);}throw e;}
    }
    void third(long quota)throws IOException{
        State initial=inspect();need(initial==State.BASE||initial==State.STAGED,"no new rolling transition");admit(quota);String bound=origin();
        State s=store.publish(JOB,synthetic(3,bound),Long.MAX_VALUE,()->{
            admit(quota);firstReceipt(true);
            if(initial==State.BASE)issue(sw,()->switchReceipt(true,false));
            switched(true,false);admit(quota);boundary.hit("STAGED");
            switched(true,false);admit(quota);
        });
        need(s==State.COMMITTED&&inspect()==s,"rolling pointer not committed");boundary.hit("COMMITTED");settle(quota);
    }
    void settle(long quota)throws IOException{
        need(inspect()==State.COMMITTED,"no explicit rolling settlement");admit(quota);
        need(store.settle(JOB)==State.SETTLED&&inspect()==State.SETTLED,"rolling settlement not verified");
    }
    void retire(long quota)throws IOException{
        State s=inspect();need(s==State.SETTLED||s==State.RETIRE_INTENT||s==State.RETIRE_UNLINKED||s==State.RETIRED,"rolling successor not settled");
        admit(quota);
        // Exactly the original store's explicit unlink routine, local writer + exclusive
        // cooperative reader lock. No collection by traversal, UUID guess or byte equality.
        store.retire(JOB,()->{switched(false,true);admit(quota);},state->boundary.hit(state.name()));
        need(inspect()==State.RETIRED,"rolling retirement not verified");
    }
}
