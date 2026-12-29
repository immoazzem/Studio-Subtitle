package com.studiosubtitle;

import java.io.IOException;
import java.io.InputStream;
import java.net.SocketTimeoutException;
import java.util.concurrent.TimeUnit;

/** The literal fixture's original and range bodies use identical Pause/EOF rules. */
final class OwnedFixtureBody {
    interface Sink {
        void put(long position, byte[] bytes, int count) throws IOException;
        boolean paused();
        boolean cancelled();
    }
    private static void need(boolean ok,String why)throws IOException{if(!ok)throw new IOException("Fixture body held: "+why);}
    static long read(InputStream in,long start,long total,Sink sink)throws IOException {
        need(start>=0 && start<total && total==OwnedFixtureHeaders.TOTAL,"extent");
        byte[] bytes=new byte[4096];
        long position=start, idle=System.nanoTime();
        while(position<total){
            need(!sink.cancelled(),"cancelled");
            if(sink.paused()){
                need(position>start,"no new bytes");
                return position;
            }
            int n;
            try{n=in.read(bytes,0,(int)Math.min(bytes.length,total-position));}
            catch(SocketTimeoutException wait){
                need(wait.bytesTransferred==0,"ambiguous timed read");
                need(System.nanoTime()-idle<TimeUnit.SECONDS.toNanos(90),"idle");
                continue; // a read timeout by itself is never a Pause
            }
            need(n>0,"truncated body"); // EOF is never an implicit checkpoint
            sink.put(position,bytes,n);
            position+=n;
            idle=System.nanoTime();
        }
        // If the final read raced Pause, prefer a *verified* full body, never an inflated partial.
        // For this Connection: close fixed peer the socket itself must finish; do not infer EOF from size.
        while(true){
            need(!sink.cancelled(),"cancelled");
            try{need(in.read()==-1,"extra data");return position;}
            catch(SocketTimeoutException wait){
                need(wait.bytesTransferred==0 && System.nanoTime()-idle<TimeUnit.SECONDS.toNanos(5),"missing EOF");
            }
        }
    }
}
