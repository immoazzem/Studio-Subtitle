package com.studiosubtitle;

import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** Host-only controlled reader, using a true read-only Linux FD and /proc/self/fd identity. */
public final class ActiveReaderHost {
    static final int PREFIX=8193;
    static void require(boolean ok,String why)throws IOException { if(!ok)throw new IOException(why); }
    static String sha(byte[] b)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));}
    static class Lease implements Closeable {
        final LegacyInput.Handle h;
        final LegacyInput.Stamp stamp;
        final byte[] full;
        Lease(Path p,long n,String sha)throws IOException{
            var platform=new LegacyHost.Linux();
            stamp=platform.stat(p);require(stamp.size==n,"bad extent");
            h=platform.open(p);
            try {
                require(stamp.same(h.stat()),"opened wrong FD");
                full=read((int)n);
                require(h.channel().read(ByteBuffer.allocate(1))==-1,"overrun");
                require(sha(full).equals(sha),"bad hash");
                require(stamp.same(platform.stat(p))&&stamp.same(h.stat()),"changed FD");
                h.channel().position(0);
            }catch(Exception e){h.close();throw new IOException("FD validation failed",e);}
        }
        byte[] read(int n)throws IOException{
            ByteBuffer bytes=ByteBuffer.allocate(n);
            while(bytes.hasRemaining())require(h.channel().read(bytes)>0,"short body");
            require(stamp.same(h.stat()),"FD identity changed");return bytes.array();
        }
        public void close()throws IOException{h.close();}
    }
    static PrivateGenerations.ReadLease<Lease> open(PrivateGenerations store, UUID job,String mode,Path dir)throws Exception{
        final Lease[] acquired={null};
        try{return store.openActive(job,(path,size,sha)->{
            Lease lease=new Lease(path,size,sha);acquired[0]=lease;
            try {
                if(mode.equals("decoy")) Files.write(dir.resolve("unknown"),new byte[0],StandardOpenOption.CREATE_NEW);
                return lease;
            }catch(IOException|RuntimeException e){lease.close();throw e;}
        });}
        catch(IOException e){
            if(acquired[0]!=null&&acquired[0].h.channel().isOpen())throw new AssertionError("acquired FD leaked after refusal",e);
            throw e;
        }
    }
    public static void main(String[] a)throws Exception{
        Path dir=Path.of(a[0],"store");UUID job=UUID.fromString(a[1]);String mode=a[2];
        var store=HostAuthority.store(dir,GenerationHost.OLD,GenerationHost.NEW,mode,p->{});
        try(PrivateGenerations.ReadLease<Lease> handle=open(store,job,mode,dir)){
            Lease lease=handle.value();
            byte[] prefix=lease.read(PREFIX);
            System.out.println("OPEN "+lease.stamp.device+" "+lease.stamp.inode+" "+sha(prefix));System.out.flush();
            if(mode.equals("hold")) require(System.in.read()=='q',"missing release");
            byte[] tail=lease.read(lease.full.length-PREFIX);
            require(lease.h.channel().read(ByteBuffer.allocate(1))==-1,"unexpected tail");
            byte[] full=Arrays.copyOf(prefix,lease.full.length);System.arraycopy(tail,0,full,PREFIX,tail.length);
            require(Arrays.equals(full,lease.full),"descriptor changed after handback");
            System.out.println("FINISH "+lease.stamp.device+" "+lease.stamp.inode+" "+sha(tail)+" "+sha(full));
        }catch(IOException e){System.out.println("HOLD "+e.getMessage());System.exit(9);}
    }
}
