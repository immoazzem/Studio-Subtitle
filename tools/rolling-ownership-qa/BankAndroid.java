package com.studiosubtitle;
import android.content.Context;
import android.os.Process;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.UUID;

/** Disposable adapter only: holds the verified original/legacy/job fences around each operation.
 * No catalog origin, no user data, no constructor which takes an install or arbitrary file. */
final class BankAndroid {
    interface Work {void run(RollingBanks b)throws IOException;}
    interface Stop {void waitForObserver()throws IOException;}
    interface TerminalWork {void run(RollingBanks b,RepeatFixture.TerminalSource terminal)throws IOException;}
    static RollingBanks.Pin terminalPin()throws IOException{return new RollingBanks.Pin(OwnedFixturePublication.SIZE,OwnedFixturePublication.NEW);}
    static RollingBanks.Terminal terminal(RepeatFixture.TerminalSource t,Stop before,Stop after){
        return new RollingBanks.Terminal(){
            int pass;
            public String binding()throws IOException{return t.binding();}
            public InputStream open()throws IOException{
                byte[] b=t.bytes();
                if(++pass!=2||before==null||after==null)return new ByteArrayInputStream(b);
                return new FilterInputStream(new ByteArrayInputStream(b)){
                    boolean first=true;
                    public int read(byte[] target,int off,int len)throws IOException{
                        if(first)before.waitForObserver();else after.waitForObserver();
                        first=false;return super.read(target,off,Math.min(4096,len));
                    }
                };
            }
        };
    }
    private static final long MAX=98333;
    static byte[] body(int n)throws IOException{
        RollingBanks.require(n>=0&&n<=12,"unknown disposable fixture");int k=n==1||n==3?1:n%4;int[] sizes={24607,57391,98333,48129};
        byte[] b=new byte[sizes[k]];for(int i=0;i<b.length;i++)b[i]=(byte)(i*31+k*19+(i>>>9)*7);return b;
    }
    static RollingBanks.Pin pin(int n)throws IOException{byte[] b=body(n);return new RollingBanks.Pin(b.length,RollingBanks.digest(b));}
    static RollingBanks.Source source(int n)throws IOException{byte[] b=body(n);return ()->new ByteArrayInputStream(b);}
    static RollingBanks.Source shortSource(int n)throws IOException{byte[] b=body(n);return ()->new ByteArrayInputStream(b,0,b.length-1);}
    static RollingBanks.Source partial(int n,Stop stop)throws IOException{
        byte[] b=body(n);return new RollingBanks.Source(){
            int pass;
            public InputStream open(){
                if(++pass==1)return new ByteArrayInputStream(b);
                return new FilterInputStream(new ByteArrayInputStream(b)){
                    boolean first=true;
                    public int read(byte[] target,int off,int len)throws IOException{
                        if(!first)stop.waitForObserver();first=false;return super.read(target,off,Math.min(4096,len));
                    }
                };
            }
        };
    }
    private static String anchor(SlotLineage original)throws IOException{
        return RollingBanks.digest(("ROLL-ANDROID-ORIGIN-1\n"+original.q.originalJob+"\n"+
                original.q.original.retiredBinding(original.q.originalJob)+"\n"+original.legacy.read()+"\n").getBytes(StandardCharsets.US_ASCII));
    }
    static void with(Context ctx,UUID job,Work action)throws IOException{withTerminal(ctx,job,(b,t)->action.run(b));}
    static void withTerminal(Context ctx,UUID job,TerminalWork action)throws IOException{
        SlotAction.with(ctx,job,s->{
            // Nothing here repurposes or adopts the earlier two-publication slot.
            RollingBanks.require(s.inspect()==PrivateGenerations.State.RETIRED,"original qualified fixture missing");
            String enroll=anchor(s);Path root=s.q.root;
            RollingBanks.Evidence evidence=new RollingBanks.Evidence(){
                // The enclosing adapter holds the exact admission/job/legacy fences through
                // this synchronous action, and rechecks the original again before returning.
                public String origin(){return enroll;}
                public String stable(Path p)throws IOException{return QualifiedCreation.stable(p);}
                public String change(Path p)throws IOException{
                    try{
                        StructStat x=Os.lstat(p.toString());
                        RollingBanks.require(x.st_uid==Process.myUid()&&OsConstants.S_ISREG(x.st_mode)&&x.st_nlink==1,"unqualified change witness");
                        return x.st_dev+" "+x.st_ino+" "+x.st_ctim.tv_sec+" "+x.st_ctim.tv_nsec;
                    }catch(ErrnoException ex){throw new IOException("path-only evidence unavailable",ex);}
                }
            };
            // This is only a tiny-namespace free-space precondition, not a hard reservation.
            RollingBanks.require(s.q.space.unit(root)==4096&&s.q.space.free(root)>=(32L<<20)+(1L<<20),"disposable space hold");
            RollingBanks.require(s.q.terminal!=null,"missing archived source capability");
            action.run(new RollingBanks(root,MAX,evidence),s.q.terminal);
            RollingBanks.require(anchor(s).equals(enroll),"original changed");
        });
    }
}
