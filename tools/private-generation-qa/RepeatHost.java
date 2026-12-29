package com.studiosubtitle;

import java.io.*;
import java.nio.file.*;
import java.nio.channels.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

final class RepeatHost {
    static class Disk implements RepeatFixture.Space {
        public RepeatFixture.Item item(Path p)throws IOException{
            Process s=new ProcessBuilder("stat","--printf=%d %i %f %s %b %B %h","--",p.toString()).start();
            try{
                String[] a=new String(s.getInputStream().readNBytes(256),StandardCharsets.US_ASCII).split(" ");
                if(s.waitFor()!=0||a.length!=7)throw new IOException("unavailable filesystem allocation");
                int mode=Integer.parseInt(a[2],16)&0170000;boolean dir=mode==0040000;
                if(!dir&&(mode!=0100000||!a[6].equals("1")))throw new IOException("not a single identified file");
                return new RepeatFixture.Item(Long.parseLong(a[0]),Long.parseLong(a[1]),Long.parseLong(a[3]),
                    Math.multiplyExact(Long.parseLong(a[4]),Long.parseLong(a[5])),dir);
            }catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException(e);}
        }
        public long unit(Path p)throws IOException{return Files.getFileStore(p).getBlockSize();}
        public long free(Path p)throws IOException{return Files.getFileStore(p).getUsableSpace();}
    }
    public static void main(String[] args)throws Exception{
        Path root=Path.of(args[0]);UUID job=UUID.fromString(args[1]);int n=Integer.parseInt(args[2]);String op=args[3],mode=args[5];
        PrivateGenerations base=HostAuthority.store(root.resolve("store"),GenerationHost.OLD,GenerationHost.NEW,mode,x->{});
        RepeatFixture q=new RepeatFixture(root,job,base,GenerationHost.NEW,HostAuthority::change,HostAuthority::stable,new LegacyHost.Linux(),
            new Disk(){public RepeatFixture.Item item(Path p)throws IOException{
                RepeatFixture.Item a=super.item(p);return mode.equals("trace-cost")?new RepeatFixture.Item(a.dev,a.ino,a.bytes,a.alloc+4096,a.dir):a;
            }public long free(Path p)throws IOException{return mode.equals("low-free")?1:super.free(p);}},List.of(root.resolve("store"),root.resolve("legacy"),root.resolve("external.owner"),root.resolve("terminal.proof")));
        if(mode.equals("trace-cost")||mode.equals("trace-foreign"))q.trace=RepeatTrace.open(root,ProcessHandle.current().pid(),1);
        q.trace.phase("CLICK");
        try(FileChannel mutex=FileChannel.open(root.resolve("repeat-admission.lock"),StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS);FileLock lock=mutex.tryLock()){
            if(lock==null)throw new IOException("external admission busy");
            if(op.equals("fixture-base")){
                PrivateGenerations.Pin next=new PrivateGenerations.Pin(57391,RepeatFixture.SECOND);
                HostAuthority.store(root.resolve(RepeatFixture.PREFIX+2),GenerationHost.NEW,next,mode,x->{}).bootstrap(
                    new GenerationHost.Input(root.resolve("source"),-1),Long.MAX_VALUE);
            }else if(op.equals("verify")){System.out.println(q.verify(n));}
            else if(op.equals("publish")){
                try(PrivateGenerations.ReadLease<RepeatFixture.Handle> held=q.publish(n,Long.parseLong(args[4]))){
                    System.out.println(q.inspect(n));System.out.println("ACTIVE "+q.verify(n));
                    try{q.retire(n);throw new AssertionError("retired with old descriptor");}
                    catch(PrivateGenerations.ReadersBusy expected){System.out.println("BUSY");}
                    held.value().recheck();
                }
            }else if(op.equals("retire")){q.retire(n);System.out.println(q.inspect(n));System.out.println("ACTIVE "+q.verify(n));}
            else if(op.equals("inspect")){System.out.println(q.inspect(n));System.out.println("ACTIVE "+q.verify(n));}
            else throw new IllegalArgumentException();
        }catch(IOException e){q.trace.failed(e);q.trace.close();System.out.println("HOLD "+e.getMessage());System.exit(9);}finally{q.trace.close();}
    }
}
