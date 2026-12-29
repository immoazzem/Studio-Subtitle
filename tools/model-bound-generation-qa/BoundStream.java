package com.studiosubtitle;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.LongConsumer;

/** Shared test-only transport: runs the actual first GET and the existing validated Range gate.
 * The receipt, marker, locks and generation-bound data files belong to the concrete coordinator. */
final class BoundStream {
    static final long FLOOR=32L*1024*1024;
    static final class Space extends IOException{final long need;Space(long n){super("insufficient private transfer space");need=n;}}
    static long round(long n,long block)throws IOException{
        BoundModelJob.must(n>0 && block>0,"unknown storage block size");
        try{return Math.multiplyExact(1+(n-1)/block,block);}catch(ArithmeticException e){throw new IOException("capacity overflow",e);}
    }
    static long need(long block,long retained,long total)throws IOException {
        BoundModelJob.must(retained>0,"unknown prefix allocation");
        try{return Math.addExact(FLOOR,Math.addExact(retained,round(total,block)));}
        catch(ArithmeticException e){throw new IOException("capacity overflow",e);}
    }
    static void admit(long actualFree,long ceiling,long need)throws IOException{
        if(actualFree<0 || ceiling<0 || Math.min(actualFree,ceiling)<need)throw new Space(need);
    }
    static final class Session implements AutoCloseable{
        private final BoundModelJob job; final LiveCapture live; private final PrivateCheckpoint.Asset asset;
        Session(BoundModelJob job,PrivateCheckpoint.Asset a,LongConsumer listener)throws IOException{
            this.job=job;asset=a;live=LiveCapture.start(job.dir,a,job.newPrefix(),listener);
        }
        BoundModelJob.State pause()throws IOException{
            var stopped=live.stopped(asset); // forced and joined the sole response writer; checks original inode/bytes
            var ack=job.pause(stopped.offset(),stopped.tag());
            BoundModelJob.must(ack.prefixKey.equals(stopped.key()) && ack.prefixHash.equals(stopped.prefix()),"wrong acknowledged prefix");
            return ack;
        }
        public void close()throws IOException{try{live.close();}finally{job.close();}}
    }
    static void resume(BoundModelJob job,PrivateCheckpoint.Asset asset)throws IOException{
        var p=job.paused(); Path candidate=job.newCandidate();
        try {
            CheckpointGate.resumeInto(asset.source(),job.prefix(),p.count,asset.total(),p.tag,
                HexFormat.of().parseHex(asset.pin()),candidate);
        } catch(CheckpointGate.Refused rejected){
            // A fully unwound, synchronous protocol rejection may discard its own candidate.
            // An interrupted write/disk failure leaves everything held; no speculative repair.
            job.rejectCandidate();throw rejected;
        }
        job.verified();
    }
}
