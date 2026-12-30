package com.studiosubtitle;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.util.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.*;

/**
 * QA-only write-once relinquishment receipt. This class never removes, renames,
 * recreates, or modifies the original owner marker, SQL, or bank. The caller
 * must hold the exact transfer-generation writer and admission fences, plus
 * RollingBanks.withRetirement's exclusive guard while preparing or committing.
 * These files are an additional fail-closed admission fence, not a new allocator.
 * A partly created permit/decision may be inspected but never repaired here.
 */
final class OwnerRetirement {
    static final String PERMIT="studio-transfer-retire-permit", DECISION="studio-transfer-retire-decision";
    private static final String ZERO="0".repeat(64);
    private static final Set<PosixFilePermission> RW=PosixFilePermissions.fromString("rw-------"),
        RO=PosixFilePermissions.fromString("r--------");
    private final Path root,permit,decision;
    private final RollingBanks.Evidence evidence;
    OwnerRetirement(Path privateRoot,RollingBanks.Evidence e)throws IOException {
        root=privateRoot.toRealPath();permit=root.resolve(PERMIT);decision=root.resolve(DECISION);
        evidence=Objects.requireNonNull(e);
    }
    private static void need(boolean ok,String why)throws IOException{RollingBanks.require(ok,why);}
    private static byte[] ascii(String value){return value.getBytes(StandardCharsets.US_ASCII);}
    private static String sha(String value){return RollingBanks.digest(ascii(value));}
    private static boolean hex(String value){return value!=null&&value.matches("[0-9a-f]{64}")&&!value.equals(ZERO);}
    private static BasicFileAttributes attrs(Path p)throws IOException {
        try{return Files.readAttributes(p,BasicFileAttributes.class,NOFOLLOW_LINKS);}
        catch(NoSuchFileException absent){return null;}
    }
    private static void mode(Path p,Set<PosixFilePermission> expected)throws IOException{
        BasicFileAttributes a=attrs(p);
        need(a!=null&&a.isRegularFile()&&Files.getPosixFilePermissions(p,NOFOLLOW_LINKS).equals(expected),"unqualified retirement file");
    }
    private static boolean isMode(Path p,Set<PosixFilePermission> expected)throws IOException {
        BasicFileAttributes a=attrs(p);
        return a!=null&&a.isRegularFile()&&Files.getPosixFilePermissions(p,NOFOLLOW_LINKS).equals(expected);
    }
    private static String[] fields(String value,int count)throws IOException{
        need(value!=null&&value.length()<=192,"missing retirement identity");
        String[] f=value.split(" ",-1);need(f.length==count,"invalid retirement identity");
        try{for(String v:f)need(Long.parseLong(v)>=0&&Long.toString(Long.parseLong(v)).equals(v),"invalid retirement identity");}
        catch(NumberFormatException bad){throw new IOException("invalid retirement identity",bad);}return f;
    }
    private static boolean sameInode(String stable,String changed)throws IOException{
        String[] s=fields(stable,7),c=fields(changed,4);
        return s[0].equals(c[0])&&s[1].equals(c[1]);
    }
    private String stable(Path p)throws IOException{
        String s=evidence.stable(p);String[] f=fields(s,7);
        need(!f[0].equals("0")&&!f[1].equals("0")&&!f[2].equals("0")&&Long.parseLong(f[3])>0
            &&Long.parseLong(f[3])<1_000_000_000&&Long.parseLong(f[4])>0
            &&Long.parseLong(f[4])<=0xffffffffL&&Long.parseLong(f[5])<=0xffffffffL
            &&f[6].equals("61267"),"unqualified retirement creation identity");
        return s;
    }
    private String changed(Path p)throws IOException{
        String s=evidence.change(p);String[] f=fields(s,4);
        need(!f[0].equals("0")&&!f[1].equals("0")&&!f[2].equals("0")&&Long.parseLong(f[3])<1_000_000_000,
            "unqualified retirement change stamp");return s;
    }
    private static boolean after(String now,String old)throws IOException{
        String[] n=fields(now,4),o=fields(old,4);
        long ns=Long.parseLong(n[2]),os=Long.parseLong(o[2]);
        return n[0].equals(o[0])&&n[1].equals(o[1])&&(ns>os||ns==os&&Long.parseLong(n[3])>Long.parseLong(o[3]));
    }
    private static byte[] checked(String payload){return ascii(payload+sha(payload)+"\n");}
    private String selection(UUID generation,String key,String origin,String bankPermit)throws IOException{
        need(generation!=null&&hex(key)&&hex(origin)&&hex(bankPermit)&&origin.equals(evidence.origin()),"different retirement source or permit");
        return generation+"\n"+key+"\n"+origin+"\n"+bankPermit+"\n";
    }
    private static byte[] read(Path p,int maximum)throws IOException {
        BasicFileAttributes a=attrs(p);need(a!=null&&a.isRegularFile()&&a.size()<=maximum,"invalid retirement receipt length");
        byte[] b=new byte[(int)a.size()];
        try(DataInputStream in=new DataInputStream(Files.newInputStream(p,READ,NOFOLLOW_LINKS))){
            in.readFully(b);need(in.read()==-1,"retirement receipt length changed");}
        return b;
    }
    private static FileChannel create(Path p)throws IOException {
        return FileChannel.open(p,new HashSet<OpenOption>(Arrays.asList(CREATE_NEW,WRITE,NOFOLLOW_LINKS)),PosixFilePermissions.asFileAttribute(RW));
    }
    private static void write(FileChannel fd,byte[] b)throws IOException {
        ByteBuffer data=ByteBuffer.wrap(b);while(data.hasRemaining())need(fd.write(data)>0,"short retirement write");
        fd.force(true);
    }
    private void syncDirectory()throws IOException {
        try(FileChannel fd=FileChannel.open(root,READ,NOFOLLOW_LINKS)){fd.force(true);}
    }
    private static void seal(Path p,FileChannel fd)throws IOException {
        PosixFileAttributeView view=Files.getFileAttributeView(p,PosixFileAttributeView.class,NOFOLLOW_LINKS);
        need(view!=null,"retirement permissions unavailable");view.setPermissions(RO);fd.force(true);mode(p,RO);
    }
    private static final class Offer {
        final String offer,decisionId,emptyChange;
        final boolean committed;
        Offer(String o,String s,String c,boolean done){offer=o;decisionId=s;emptyChange=c;committed=done;}
    }
    private byte[] decisionBytes(String selection,String offer){
        return checked("OWNER-RETIRE-DECISION-1\n"+selection+offer+"\n");
    }
    private Offer inspect(String selection)throws IOException {
        mode(permit,RO);
        String permitId=stable(permit),permitChange=changed(permit);
        byte[] raw=read(permit,2048);
        String[] f=new String(raw,StandardCharsets.US_ASCII).split("\n",-1);
        need(f.length==10&&f[0].equals("OWNER-RETIRE-PERMIT-1")&&f[9].isEmpty(),"partial retirement permit");
        String empty=f[7],decisionId=stable(decision),now=changed(decision);
        String payload="OWNER-RETIRE-PERMIT-1\n"+selection+permitId+"\n"+decisionId+"\n"+empty+"\n";
        need(Arrays.equals(raw,checked(payload)),"foreign retirement permit or replaced receipt");
        need(sameInode(permitId,permitChange)&&sameInode(decisionId,empty)&&sameInode(decisionId,now),
            "different retirement inode");
        String[] ps=fields(permitId,7),ds=fields(decisionId,7);
        need(ps[0].equals(ds[0])&&!ps[1].equals(ds[1])&&ps[5].equals(ds[5]),"aliased retirement records");
        need(permitId.equals(stable(permit))&&permitChange.equals(changed(permit)),"retirement permit changed while reading");
        String offer=sha("OWNER-RETIRE-OFFER-1\n"+RollingBanks.digest(raw)+"\n"+permitChange+"\n");
        boolean done=isMode(decision,RO);
        if(done){
            need(after(now,empty)&&Arrays.equals(read(decision,2048),decisionBytes(selection,offer)),"foreign or incomplete retirement decision");
        }else{
            mode(decision,RW);
            need(now.equals(empty)&&read(decision,0).length==0,"interrupted decision is not a blank offer");
        }
        need(decisionId.equals(stable(decision))&&now.equals(changed(decision)),"retirement decision changed while reading");
        return new Offer(offer,decisionId,empty,done);
    }
    String prepare(UUID generation,String key,String origin,String bankPermit)throws IOException {
        String s=selection(generation,key,origin,bankPermit);
        need(attrs(permit)==null&&attrs(decision)==null,"existing retirement evidence must never be overwritten");
        try(FileChannel fd=create(decision)){fd.force(true);}
        syncDirectory();
        String decisionId=stable(decision),blankChange=changed(decision);
        mode(decision,RW);
        need(sameInode(decisionId,blankChange)&&read(decision,0).length==0,"unqualified blank decision");
        try(FileChannel fd=create(permit)){
            String permitId=stable(permit);
            byte[] data=checked("OWNER-RETIRE-PERMIT-1\n"+s+permitId+"\n"+decisionId+"\n"+blankChange+"\n");
            write(fd,data);seal(permit,fd);
        }
        syncDirectory();
        need(s.equals(selection(generation,key,origin,bankPermit)),"changed retirement source");
        Offer result=inspect(s);
        need(!result.committed,"unexpected precommitted retirement");
        return result.offer;
    }
    String offered(UUID generation,String key,String origin,String bankPermit)throws IOException{
        return inspect(selection(generation,key,origin,bankPermit)).offer;
    }
    void commit(UUID generation,String key,String origin,String bankPermit,String offer)throws IOException {
        String s=selection(generation,key,origin,bankPermit);
        Offer issued=inspect(s);
        need(hex(offer)&&offer.equals(issued.offer)&&!issued.committed,"stale or already committed retirement offer");
        try(FileChannel fd=FileChannel.open(decision,WRITE,NOFOLLOW_LINKS)){
            need(issued.decisionId.equals(stable(decision))&&issued.emptyChange.equals(changed(decision))&&fd.size()==0,
                "blank retirement decision changed");
            mode(decision,RW);write(fd,decisionBytes(s,offer));seal(decision,fd);
        }
        syncDirectory();committed(generation,key,origin,bankPermit,offer);
    }
    void committed(UUID generation,String key,String origin,String bankPermit,String offer)throws IOException {
        Offer inspected=inspect(selection(generation,key,origin,bankPermit));
        need(hex(offer)&&offer.equals(inspected.offer)&&inspected.committed,"exact retirement decision is not committed");
    }
}
