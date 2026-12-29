package com.studiosubtitle;
import android.content.Context;
import android.os.StatFs;
import android.system.Os;
import android.system.StructStat;
import android.util.Log;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.LongConsumer;

/** ONLY compiled into the disposable API 35 instrumentation variant. No release entry or URL. */
final class BoundDevice {
    static final String URL="http://127.0.0.1:37372/model";
    final StudioModelAdmission coordinator; final PrivateCheckpoint.Asset asset;
    final BoundModelJob.Spec spec;
    BoundDevice(Context ctx)throws IOException{
        coordinator=new StudioModelAdmission(ctx,new StudioStore(ctx).getModels());
        asset=PrivateCheckpoint.Asset.parse(URL,"24607","6f9073902d18081233fe8745c5bb0ae12411ab08988e79dbdd74a4913ed49e1b");
        spec=new BoundModelJob.Spec("qa-owned-original.bin",URL,asset.total(),asset.pin());
    }
    UUID claim(){return coordinator.acquireOwned(spec);}
    void release(UUID g)throws IOException{coordinator.release(g,spec);}
    BoundModelJob.State inspect(UUID g)throws IOException{try(var j=coordinator.open(g,spec)){return j.paused();}}
    static final class Sample {
        final long free,need;Sample(long f,long n){free=f;need=n;}
    }
    Sample sample(BoundModelJob j,boolean resumed)throws IOException{
        try{
            StatFs fs=new StatFs(j.dir.toString());long block=fs.getBlockSizeLong(),free=fs.getAvailableBytes();
            StructStat volume=Os.lstat(j.dir.toString());long planned=BoundStream.round(asset.total(),block);
            long retained=planned,bytes=0,allocated=0;
            if(resumed){
                var p=j.paused();StructStat stage=Os.lstat(j.prefix().toString());
                BoundModelJob.must(stage.st_dev==volume.st_dev && stage.st_size==p.count && stage.st_blocks>0,"unconfirmed allocated stage");
                allocated=Math.multiplyExact(stage.st_blocks,512L);bytes=p.count;
                // Free already excludes the actual stage. Deliberately take NO capacity credit for
                // it. Keep an additional prefix-sized cushion plus a whole rounded candidate.
                retained=Math.max(allocated,BoundStream.round(bytes,block));
            }
            long need=BoundStream.need(block,retained,asset.total());
            Log.i("BoundModelQA","SPACE resume="+resumed+" block="+block+" free="+free+" prefix="+bytes+" allocated="+allocated+
                " retainedBudget="+retained+" candidateBudget="+planned+" floor="+BoundStream.FLOOR+" need="+need);
            return new Sample(free,need);
        }catch(android.system.ErrnoException|ArithmeticException e){throw new IOException("unconfirmed stage capacity",e);}
    }
    long resumeNeed(UUID g)throws IOException{try(var j=coordinator.open(g,spec)){return sample(j,true).need;}}
    BoundStream.Session capture(UUID g,LongConsumer progress)throws IOException{
        var j=coordinator.open(g,spec);
        try{
            var s=sample(j,false);BoundStream.admit(s.free,Long.MAX_VALUE,s.need);return new BoundStream.Session(j,asset,progress);
        }catch(IOException|RuntimeException|Error e){j.close();throw e;}
    }
    void resume(UUID g,long ceiling)throws IOException{
        try(var j=coordinator.open(g,spec)){
            var s=sample(j,true);BoundStream.admit(s.free,ceiling,s.need);BoundStream.resume(j,asset);
        }
    }
}
