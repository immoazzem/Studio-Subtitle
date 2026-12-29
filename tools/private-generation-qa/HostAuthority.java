package com.studiosubtitle;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.TimeUnit;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Host-only explicit independent authority adapter. Android never loads this class or executable. */
final class HostAuthority {
    static String change(Path p,boolean pair)throws IOException{
        if(pair)throw new IOException("no metadata pairs");
        Map<String,Object> a=Files.readAttributes(p,"unix:dev,ino,ctime,nlink,isRegularFile",NOFOLLOW_LINKS);
        if(!Boolean.TRUE.equals(a.get("isRegularFile"))||((Number)a.get("nlink")).longValue()!=1)throw new IOException("invalid original object");
        java.time.Instant t=((FileTime)a.get("ctime")).toInstant();
        return a.get("dev")+" "+a.get("ino")+" "+t.getEpochSecond()+" "+t.getNano();
    }
    static String stable(Path p)throws IOException {
        String exe=System.getProperty("studio.qa.creation.probe","");
        if(exe.isEmpty())throw new IOException("qualified creation probe unavailable");
        Process proc=new ProcessBuilder(exe,p.toString()).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        try{
            if(!proc.waitFor(5,TimeUnit.SECONDS)){proc.destroyForcibly();throw new IOException("qualified probe timed out");}
            byte[] raw=proc.getInputStream().readNBytes(256);
            if(proc.exitValue()!=0||raw.length==0||raw.length>=256)throw new IOException("unqualified creation witness");
            String text=new String(raw,StandardCharsets.US_ASCII);
            if(!text.endsWith("\n"))throw new IOException("invalid witness output");
            return text.substring(0,text.length()-1);
        }catch(InterruptedException e){proc.destroyForcibly();Thread.currentThread().interrupt();throw new IOException("interrupted witness",e);}
    }
    static String digest(byte[] b)throws IOException{
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));}
        catch(java.security.NoSuchAlgorithmException e){throw new AssertionError(e);}
    }
    static String context(Path root,UUID job)throws IOException {
        Path o=root.resolve("external.owner"),t=root.resolve("terminal.proof");
        String a=stable(o),b=stable(t);
        byte[] owner=Files.readAllBytes(o),db=Files.readAllBytes(t);
        if(owner.length>512||db.length>32768||!a.equals(stable(o))||!b.equals(stable(t)))throw new IOException("host context changed");
        return digest(("PG-EXTERNAL-1\n"+job+"\n"+a+"\n"+b+"\n"+db.length+"\n"+digest(owner)+"\n"+digest(db)+"\n").getBytes(StandardCharsets.US_ASCII));
    }
    static PrivateGenerations store(Path dir,PrivateGenerations.Pin old,PrivateGenerations.Pin next,
                                    String mode,PrivateGenerations.TraceSink trace){
        return new PrivateGenerations(dir,old,next,HostAuthority::change,
          path->{
            if(mode.equals("unqualified"))throw new IOException("qualified identity unavailable");
            String actual=stable(path);
            if(path.getFileName().toString().equals("retire.ready")){
                String[] tuple=actual.split(" ");
                if(mode.equals("generation-unavailable"))tuple[4]="0";
                if(mode.equals("generation-changed"))tuple[4]=Long.parseLong(tuple[4])==0xffffffffL?"1":Long.toString(Long.parseLong(tuple[4])+1);
                if(mode.equals("birth-changed"))tuple[3]=Long.parseLong(tuple[3])==999999999L?"1":Long.toString(Long.parseLong(tuple[3])+1);
                return String.join(" ",tuple);
            }
            return actual;
          },
          job->context(dir.getParent(),job),trace);
    }
}
