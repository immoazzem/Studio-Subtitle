package com.studiosubtitle;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.util.*;

/** Linux-only adapter. /proc/self/fd is used only to find the real, open fixture file. */
final class NativeLeaseHost {
    static void check(boolean b, String description)throws IOException {if(!b)throw new IOException(description);}
    static void refused(RunnableIO op,String expected)throws IOException{
        try {op.run();} catch(IOException e){check(e.getMessage().contains(expected),"unexpected refusal: "+e.getMessage());return;}
        throw new AssertionError("expected refusal: "+expected);
    }
    interface RunnableIO {void run()throws IOException;}
    static final class Descriptor implements RollingBanks.NativeFile {
        final FileInputStream in;
        final Path proc;
        final boolean failClose;
        boolean closed;
        int closeCalls;
        Descriptor(Path selected,boolean fail)throws IOException {
            this.failClose=fail;
            Set<String> before=fds();
            in=new FileInputStream(selected.toFile());
            Path candidate=null;
            for(String n:fds()) {
                if(before.contains(n))continue;
                Path f=Path.of("/proc/self/fd",n);
                try {
                    if(Files.isSameFile(f,selected)){
                        check(candidate==null,"ambiguous fixture descriptor");candidate=f;
                    }
                }catch(NoSuchFileException ignored){}
            }
            if(candidate==null){in.close();throw new IOException("no new fixture descriptor");}
            proc=candidate;
        }
        // Do not include the directory listing's own transient fds in the snapshot.
        static Set<String> fds()throws IOException {
            ArrayList<Path> all=new ArrayList<>();
            try(DirectoryStream<Path> ds=Files.newDirectoryStream(Path.of("/proc/self/fd"))){for(Path p:ds)all.add(p);}
            Set<String> live=new HashSet<>();for(Path p:all)if(Files.exists(p))live.add(p.getFileName().toString());
            return live;
        }
        public InputStream bytes(){return in;}
        public void rewind()throws IOException{in.getChannel().position(0);}
        public String change()throws IOException{
            Map<String,Object> a=Files.readAttributes(proc,"unix:dev,ino,ctime,nlink,isRegularFile");
            check(Boolean.TRUE.equals(a.get("isRegularFile"))&&((Number)a.get("nlink")).longValue()==1,"unqualified file descriptor");
            java.time.Instant t=((FileTime)a.get("ctime")).toInstant();
            return a.get("dev")+" "+a.get("ino")+" "+t.getEpochSecond()+" "+t.getNano();
        }
        public void close()throws IOException{
            if(++closeCalls==1&&failClose)throw new IOException("descriptor close failed");
            in.close();closed=true;
        }
    }
    static void failedClose(RollingBanks.NativeLease<Descriptor> lease,Object token,RollingBanks banks)throws IOException {
        lease.exited(token);
        refused(lease::close,"descriptor close failed");
        // The wrapper would report success on a second close. Ambiguous first
        // close must be terminal: never call through a second time to clear it.
        refused(lease::close,"uncertain");
        check(lease.file.closeCalls==1,"uncertain descriptor was called again");
        refused(lease::enter,"unavailable");
        refused(banks::inspect,"busy");
    }
    static void failedOpenClose(RollingBanks banks,String key,RollingBanks.Pin pin)throws IOException{
        RollingBanks.NativeLease<Descriptor> lease=banks.openNative(key,pin,p->new Descriptor(p,true));
        failedClose(lease,lease.enter(),banks);
        // Caller will deliberately drop its references and request GC before the
        // external observer's write attempt. Only quarantine retains the lease.
    }
    public static void main(String[] a)throws Exception{
        Path root=Path.of(a[0]);
        String op=a[2],key=a[3];
        byte[] b=BankCli.body(Integer.parseInt(a[4]));
        RollingBanks.Pin pin=new RollingBanks.Pin(b.length,RollingBanks.digest(b));
        RollingBanks banks=new RollingBanks(root,98333,new BankCli.Host(root,a[1],op));
        try{
            if(op.equals("close-error")){
                failedOpenClose(banks,key,pin);
                System.gc();
                BankCli.barrier();return;
            }
            RollingBanks.NativeLease<Descriptor> l=banks.openNative(key,pin,p->{
                if(op.equals("must-not-open"))throw new AssertionError("stale selection entered opener");
                return new Descriptor(op.equals("wrong-file")?root.resolve("original"):p,op.equals("close-error"));
            });
            check(l.file.in.getChannel().position()==0,"descriptor not rewound");
            check(RollingBanks.digest(l.file.bytes().readAllBytes()).equals(pin.sha),"held bytes not selected pin");
            l.file.rewind();
            if(op.equals("read-release")){
                l.close();check(l.file.closed&&!l.file.in.getFD().valid(),"descriptor still live");
                l.close();check(l.file.closeCalls==1,"clean close not idempotent");
                refused(l::enter,"unavailable");
                banks.inspect();
                System.out.println("RELEASED");return;
            }
            Object token=l.enter();
            refused(()->l.exited(new Object()),"token");
            refused(l::enter,"active");
            refused(l::close,"active");
            refused(banks::inspect,"busy");
            BankCli.barrier();
            l.exited(token);
            refused(()->l.exited(token),"token");
            l.close();check(l.file.closed&&!l.file.in.getFD().valid(),"descriptor still live");
            banks.inspect();
            System.out.println("RELEASED");
        }catch(IOException e){System.out.println("HOLD "+e.getMessage());System.exit(9);}
    }
}
