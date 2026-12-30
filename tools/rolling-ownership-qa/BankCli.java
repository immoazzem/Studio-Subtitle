package com.studiosubtitle;
import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.util.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Host-only bridge. All paths and data below belong to a new disposable test root. */
final class BankCli {
    static byte[] body(int n){int k=n==1||n==3?1:n%4;int[] sizes={24607,57391,98333,48129};byte[] b=new byte[sizes[k]];
        for(int i=0;i<b.length;i++)b[i]=(byte)(i*31+k*19+(i>>>9)*7);return b;}
    static void barrier()throws IOException{System.out.println("BARRIER");System.out.flush();if(System.in.read()<0)throw new EOFException();}
    static final class Host implements RollingBanks.Evidence{
        final Path root;final String exe,op;
        Host(Path p,String e,String o){root=p;exe=e;op=o;}
        public String stable(Path p)throws IOException{
            if(op.equals("unsupported"))throw new IOException("creation identity unavailable");
            try{
                Process q=new ProcessBuilder(exe,p.toString()).start();byte[] report=q.getInputStream().readNBytes(256);
                if(!q.waitFor(5,java.util.concurrent.TimeUnit.SECONDS)||q.exitValue()!=0||report.length>=256)throw new IOException("unqualified creation identity");
                return new String(report,java.nio.charset.StandardCharsets.US_ASCII).trim();
            }catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException(e);}
        }
        public String change(Path p)throws IOException{
            Map<String,Object> a=Files.readAttributes(p,"unix:dev,ino,ctime,nlink,isRegularFile,uid",NOFOLLOW_LINKS);
            if(!Boolean.TRUE.equals(a.get("isRegularFile"))||!a.get("uid").equals(Files.getAttribute(root,"unix:uid",NOFOLLOW_LINKS))||((Number)a.get("nlink")).longValue()!=1)throw new IOException("unqualified inode");
            java.time.Instant t=((FileTime)a.get("ctime")).toInstant();return a.get("dev")+" "+a.get("ino")+" "+t.getEpochSecond()+" "+t.getNano();
        }
        public String origin()throws IOException{
            StringBuilder b=new StringBuilder("HOST-FOUNDATION\n"+(op.equals("foreign")?"other":"fresh")+"\n");
            for(String n:new String[]{"original","legacy","terminal.sqlite"}){Path p=root.resolve(n);b.append(stable(p)).append('\n').append(change(p)).append('\n').append(RollingBanks.digest(Files.readAllBytes(p))).append('\n');}
            return RollingBanks.digest(b.toString().getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        }
    }
    public static void main(String[] a)throws Exception{
        Path root=Path.of(a[0]);String op=a[2];RollingBanks store=new RollingBanks(root,98333,new Host(root,a[1],op));
        byte[] b=body(a.length>=5?Integer.parseInt(a[4]):0);
        try{
            RollingBanks.Pin p=new RollingBanks.Pin(b.length,RollingBanks.digest(b));RollingBanks.Source s=()->new ByteArrayInputStream(b);
            switch(op){
            case "fresh":System.out.println(store.fresh(p,s).key);break;
            case "inspect":System.out.println(store.inspect().key);break;
            case "read":case "reader":
                try(RollingBanks.Reader r=store.open()){
                    if(op.equals("reader"))barrier();System.out.println(r.ticket.epoch+" "+RollingBanks.digest(r.bytes.readAllBytes()));
                }break;
            default:
                if(op.equals("short"))s=()->new ByteArrayInputStream(b,0,b.length-1);
                if(op.equals("long"))s=()->new ByteArrayInputStream(Arrays.copyOf(b,b.length+1));
                if(op.equals("wrong"))p=new RollingBanks.Pin(b.length,RollingBanks.digest(new byte[]{4}));
                if(op.equals("overlimit"))p=new RollingBanks.Pin(98334,p.sha);
                if(op.equals("partial"))s=new RollingBanks.Source(){
                    int calls;
                    public InputStream open(){if(++calls==1)return new ByteArrayInputStream(b);
                        return new FilterInputStream(new ByteArrayInputStream(b)){
                            boolean first=true;
                            public int read(byte[] target,int off,int len)throws IOException{
                                if(!first)barrier();first=false;return super.read(target,off,Math.min(len,4096));
                            }
                        };}};
                RollingBanks.Ticket x=store.advance(a[3],p,s);if(op.equals("committed"))barrier();System.out.println(x.key);
            }
        }catch(IOException e){System.out.println("HOLD "+e.getMessage());System.exit(9);}
    }
}
