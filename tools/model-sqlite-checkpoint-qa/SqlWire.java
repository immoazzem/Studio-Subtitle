package com.studiosubtitle;

import android.content.Context;
import android.database.sqlite.*;
import java.io.*;
import java.net.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.function.LongConsumer;

/** Instrumentation-only transport. Fixed literal loopback, pinned tiny representation, no redirection
 * or legacy row adoption. Each writer holds the exact acquisition generation's real writer lease. */
final class SqlWire {
    static final String URL="http://127.0.0.1:37372/model";
    static final BoundModelJob.Spec SPEC=new BoundModelJob.Spec("qa-owned-original.bin",URL,24607,
        "6f9073902d18081233fe8745c5bb0ae12411ab08988e79dbdd74a4913ed49e1b");
    final StudioModelAdmission co;
    SqlWire(Context c){co=new StudioModelAdmission(c,new StudioStore(c).getModels());}
    void release(UUID g)throws IOException{co.release(g,SPEC);}
    SqlChunks.Receipt inspect(UUID g,boolean terminal)throws IOException {
        try(var j=co.open(g,SPEC)){return SqlChunks.closed(j,g,SPEC,terminal);}
    }
    private static HttpURLConnection request()throws IOException{
        HttpURLConnection c=(HttpURLConnection)new URL(URL).openConnection(Proxy.NO_PROXY);
        c.setRequestMethod("GET");c.setUseCaches(false);c.setInstanceFollowRedirects(false);
        c.setConnectTimeout(5000);c.setReadTimeout(4000);
        c.setRequestProperty("Accept-Encoding","identity");c.setRequestProperty("Connection","close");return c;
    }
    private static String firstHeaders(HttpURLConnection c)throws IOException{
        SqlChunks.need(c.getResponseCode()==200,"first status");
        String tag=CheckpointGate.single(c,"ETag",CheckpointGate.Reason.VALIDATOR),
            enc=CheckpointGate.single(c,"Content-Encoding",CheckpointGate.Reason.ENCODING),
            type=CheckpointGate.single(c,"Content-Type",CheckpointGate.Reason.RANGE);
        SqlChunks.need(SqlChunks.strong(tag) && 
            Long.toString(SPEC.total).equals(CheckpointGate.single(c,"Content-Length",CheckpointGate.Reason.LENGTH)) &&
            CheckpointGate.single(c,"Content-Range",CheckpointGate.Reason.RANGE)==null &&
            CheckpointGate.single(c,"Transfer-Encoding",CheckpointGate.Reason.LENGTH)==null &&
            (enc==null || "identity".equalsIgnoreCase(enc)) && (type==null || !type.toLowerCase(Locale.ROOT).startsWith("multipart/")),"first headers");
        return tag;
    }
    Capture start(UUID g,LongConsumer progress)throws IOException{
        var job=co.open(g,SPEC);
        try{SqlChunks.admit(job,Long.MAX_VALUE,false);return new Capture(job,g,progress);}
        catch(IOException|RuntimeException|Error ex){job.close();throw ex;}
    }
    final class Capture implements AutoCloseable {
        final BoundModelJob job;final UUID g;final Thread worker;
        volatile boolean stopping,requested;volatile Throwable error;
        Capture(BoundModelJob j,UUID g,LongConsumer progress){
            this.job=j;this.g=g;
            worker=new Thread(()->{try{write(progress);}catch(Throwable e){error=e;}},"qa-sqlite-original-stream");
            worker.start();
        }
        boolean alive(){return worker.isAlive();}
        private void write(LongConsumer progress)throws IOException{
            String stream=UUID.randomUUID().toString(), id=SPEC.identity(g);
            try(SQLiteDatabase db=SqlChunks.create(job)){
                db.beginTransaction();
                try{
                    SqlChunks.schema(db);
                    HttpURLConnection c=request();long pos=0;int rows=0;MessageDigest first=BoundModelJob.sha();
                    String tag;
                    try{
                        tag=firstHeaders(c);byte[] buf=new byte[SqlChunks.CHUNK];
                        try(InputStream in=c.getInputStream()){
                            while(!stopping){
                                int n;
                                try{n=in.read(buf);}catch(SocketTimeoutException e){if(stopping)break;throw e;}
                                if(stopping)break;
                                SqlChunks.need(n>0 && pos+n<SPEC.total && ++rows<=SqlChunks.MAX_ROWS,"not a partial bounded first GET");
                                SqlChunks.put(db,id,stream,"P",pos,buf,n);first.update(buf,0,n);pos+=n;progress.accept(pos);
                            }
                        }
                    }finally{c.disconnect();}
                    SqlChunks.need(requested && pos>0,"no explicit Pause");
                    db.execSQL("INSERT INTO receipt(k,identity,stream,tag,prefix,psum,phase) VALUES(1,?,?,?,?,?,1)",
                        new Object[]{id,stream,tag,pos,BoundModelJob.hex(first.digest())});
                    SqlChunks.verify(db,g,SPEC,false);SqlChunks.sample(job.dir,"prefix-dirty");
                    db.setTransactionSuccessful();
                }finally{db.endTransaction();}
            }catch(SQLiteException e){throw new IOException("initial SQLite transaction",e);}
            BoundModelJob.syncDir(job.dir);SqlChunks.sample(job.dir,"prefix-closed");
        }
        private void join()throws IOException {
            boolean interrupt=false;
            for(;;){try{worker.join();break;}catch(InterruptedException e){interrupt=true;}}
            if(interrupt){Thread.currentThread().interrupt();throw new IOException("interrupted join");}
        }
        SqlChunks.Receipt pause()throws IOException {
            requested=true;stopping=true;join();
            if(error!=null)throw new IOException("original writer failed",error);
            job.close();return inspect(g,false);
        }
        public void close()throws IOException{stopping=true;try{join();}finally{job.close();}}
    }
    void resume(UUID g,long ceiling)throws IOException{
        try(var j=co.open(g,SPEC)){
            SqlChunks.admit(j,ceiling,true);
            var receipt=SqlChunks.closed(j,g,SPEC,false);
            HttpURLConnection c=request();
            try{
                c.setRequestProperty("Range","bytes="+receipt.count+"-"+(SPEC.total-1));c.setRequestProperty("If-Match",receipt.tag);
                // Use the original strict response/independent returned-validator gate, before any body read or journal write.
                CheckpointGate.checkHeaders(c,receipt.count,SPEC.total,receipt.tag);
                try(SQLiteDatabase db=SqlChunks.connectExisting(j.dir.resolve(SqlChunks.NAME))){
                    db.beginTransaction();
                    try {
                        SqlChunks.Receipt locked=SqlChunks.verify(db,g,SPEC,false);
                        SqlChunks.need(locked.stream.equals(receipt.stream)&&locked.tag.equals(receipt.tag)&&locked.count==receipt.count,"changed checkpoint");
                        long pos=receipt.count;int rows=0;byte[] buf=new byte[SqlChunks.CHUNK];
                        try(InputStream in=c.getInputStream()){
                            while(pos<SPEC.total){
                                int n=in.read(buf,0,(int)Math.min((long)buf.length,SPEC.total-pos));
                                SqlChunks.need(n>0 && ++rows<=SqlChunks.MAX_ROWS,"short suffix");
                                SqlChunks.put(db,SPEC.identity(g),receipt.stream,"R",pos,buf,n);pos+=n;
                            }
                            SqlChunks.need(in.read()==-1,"extra suffix");
                        }
                        db.execSQL("UPDATE receipt SET phase=2 WHERE k=1 AND phase=1");
                        SqlChunks.sample(j.dir,"candidate-dirty");
                        SqlChunks.verify(db,g,SPEC,true);
                        db.setTransactionSuccessful();
                    }finally{db.endTransaction();}
                }catch(SQLiteException e){throw new IOException("SQLite resume transaction",e);}
            }finally{c.disconnect();}
            BoundModelJob.syncDir(j.dir);SqlChunks.sample(j.dir,"candidate-closed");SqlChunks.closed(j,g,SPEC,true);
        }
    }
}
