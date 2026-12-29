package com.studiosubtitle;

import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;
import java.io.*;
import java.net.*;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.UUID;

/** Instrumentation-only generator input: fixed immutable loopback representation, never a product URL.
 * Distinct P and R rows retain the earlier generation/stream-bound evidence; Android never generates
 * source bytes or loads the whole model, and independently verifies the host pin before materializing. */
final class ScaleSeed {
    static final String URL="http://127.0.0.1:37375/scale";
    static final int PREFIX=8<<20;
    static final BoundModelJob.Spec SPEC=new BoundModelJob.Spec("qa-scale-original.bin",URL,33554469,
        "7e39e7bc161be926590e8964169a5e78492e2c1f8878c20eec287cb3a1fff9ce");
    static HttpURLConnection request()throws IOException{
        HttpURLConnection c=(HttpURLConnection)new URL(URL).openConnection(Proxy.NO_PROXY);
        c.setRequestMethod("GET");c.setUseCaches(false);c.setInstanceFollowRedirects(false);
        c.setConnectTimeout(8000);c.setReadTimeout(20000);
        c.setRequestProperty("Accept-Encoding","identity");c.setRequestProperty("Connection","close");return c;
    }
    static String firstHeaders(HttpURLConnection c)throws IOException{
        ScaleChunks.need(c.getResponseCode()==200,"first response");
        String tag=CheckpointGate.single(c,"ETag",CheckpointGate.Reason.VALIDATOR),
            enc=CheckpointGate.single(c,"Content-Encoding",CheckpointGate.Reason.ENCODING),
            type=CheckpointGate.single(c,"Content-Type",CheckpointGate.Reason.RANGE);
        ScaleChunks.need(ScaleChunks.strong(tag) && "\"large-A\"".equals(tag) &&
            Long.toString(SPEC.total).equals(CheckpointGate.single(c,"Content-Length",CheckpointGate.Reason.LENGTH)) &&
            CheckpointGate.single(c,"Content-Range",CheckpointGate.Reason.RANGE)==null &&
            CheckpointGate.single(c,"Transfer-Encoding",CheckpointGate.Reason.LENGTH)==null &&
            (enc==null || "identity".equalsIgnoreCase(enc)) &&
            (type==null || !type.toLowerCase(Locale.ROOT).startsWith("multipart/")),"unexpected original headers");
        return tag;
    }
    // readFully prevents short socket reads from proliferating DB rows. No body buffer >64 KiB.
    static String append(SQLiteDatabase db,UUID g,String stream,String kind,DataInputStream in,long pos,long end)throws IOException{
        byte[] buf=new byte[ScaleChunks.CHUNK];MessageDigest sum=BoundModelJob.sha();
        for(;pos<end;){
            int n=(int)Math.min((long)buf.length,end-pos);in.readFully(buf,0,n);
            ScaleChunks.put(db,SPEC.identity(g),stream,kind,pos,buf,n);sum.update(buf,0,n);pos+=n;
        }
        return BoundModelJob.hex(sum.digest());
    }
    static void populate(StudioModelAdmission co,UUID g)throws IOException{
        long start=ResourceMeter.tick();String token=UUID.randomUUID().toString();
        try(var j=co.open(g,SPEC)){
            ScaleChunks.admit(j,Long.MAX_VALUE,false);ResourceMeter.sample(j.dir,"before-prefix");
            try(SQLiteDatabase db=ScaleChunks.create(j)){
                db.beginTransaction();
                try{
                    ScaleChunks.schema(db);HttpURLConnection c=request();String tag,prefix;
                    try{
                        tag=firstHeaders(c);
                        try(var in=new DataInputStream(c.getInputStream())){prefix=append(db,g,token,"P",in,0,PREFIX);}
                    }finally{c.disconnect();}
                    db.execSQL("INSERT INTO receipt(k,identity,stream,tag,prefix,psum,phase) VALUES(1,?,?,?,?,?,1)",
                        new Object[]{SPEC.identity(g),token,tag,PREFIX,prefix});
                    ScaleChunks.verify(db,g,SPEC,false);ScaleChunks.sample(j.dir,"scaled-prefix-dirty");
                    ResourceMeter.sample(j.dir,"prefix-dirty");
                    db.setTransactionSuccessful();
                }finally{db.endTransaction();}
            }
            BoundModelJob.syncDir(j.dir);ResourceMeter.sample(j.dir,"prefix-closed");
            ScaleChunks.closed(j,g,SPEC,false);
        }
        ResourceMeter.elapsed("prefix-download-commit-reopen",start);
        start=ResourceMeter.tick();
        try(var j=co.open(g,SPEC)){
            ScaleChunks.admit(j,Long.MAX_VALUE,true);
            var receipt=ScaleChunks.closed(j,g,SPEC,false);
            ScaleChunks.need(receipt.count==PREFIX && token.equals(receipt.stream),"wrong original prefix");
            HttpURLConnection c=request();
            try{
                c.setRequestProperty("Range","bytes="+receipt.count+"-"+(SPEC.total-1));
                c.setRequestProperty("If-Match",receipt.tag);
                CheckpointGate.checkHeaders(c,receipt.count,SPEC.total,receipt.tag);
                try(SQLiteDatabase db=ScaleChunks.connectExisting(j.dir.resolve(ScaleChunks.NAME))){
                    db.beginTransaction();
                    try{
                        var locked=ScaleChunks.verify(db,g,SPEC,false);
                        ScaleChunks.need(locked.count==receipt.count && locked.tag.equals(receipt.tag) &&
                                locked.stream.equals(receipt.stream),"prefix changed");
                        try(var in=new DataInputStream(c.getInputStream())){
                            append(db,g,locked.stream,"R",in,locked.count,SPEC.total);
                            ScaleChunks.need(in.read()==-1,"extra suffix");
                        }
                        db.execSQL("UPDATE receipt SET phase=2 WHERE k=1 AND phase=1");
                        ScaleChunks.verify(db,g,SPEC,true);
                        ScaleChunks.sample(j.dir,"scaled-suffix-dirty");ResourceMeter.sample(j.dir,"suffix-dirty");
                        db.setTransactionSuccessful();
                    }finally{db.endTransaction();}
                }
            }finally{c.disconnect();}
            BoundModelJob.syncDir(j.dir);ResourceMeter.sample(j.dir,"sealed-closed");
            ScaleChunks.closed(j,g,SPEC,true);
        }catch(SQLiteException e){throw new IOException("unexpected fixture SQLite error",e);}
        ResourceMeter.elapsed("range-download-commit-reopen",start);
    }
}
