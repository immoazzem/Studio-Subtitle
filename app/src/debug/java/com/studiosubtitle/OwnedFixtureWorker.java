package com.studiosubtitle;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** Release-excluded, literal-loopback tiny fixture. No arbitrary URL, model publication,
 * legacy row adoption, automatic retry, owner release, or shipping catalog change. */
final class OwnedFixtureWorker {
    static final String URL="http://127.0.0.1:37372/model";
    static final BoundModelJob.Spec SPEC=new BoundModelJob.Spec("qa-owned-original.bin",URL,OwnedFixtureHeaders.TOTAL,
        "6f9073902d18081233fe8745c5bb0ae12411ab08988e79dbdd74a4913ed49e1b");
    private final StudioModelAdmission admission;
    OwnedFixtureWorker(Context context){
        Context c=context.getApplicationContext();admission=new StudioModelAdmission(c,new StudioStore(c).getModels());
    }
    static void requireSupported(int runtimeApi)throws IOException {
        if(runtimeApi < android.os.Build.VERSION_CODES.TIRAMISU)
            throw new IOException("Local QA transfer requires Android 13 or later");
    }
    UUID claim()throws IOException{
        requireSupported(android.os.Build.VERSION.SDK_INT); // before taking ownership or creating any journal
        return admission.acquireOwned(SPEC);
    }
    long inspect(UUID generation)throws IOException{
        requireSupported(android.os.Build.VERSION.SDK_INT);
        try(var job=admission.open(generation,SPEC)){
            return OwnedFixtureChunks.inspect(job,generation,SPEC);
        }
    }
    Capture start(UUID generation)throws IOException{
        requireSupported(android.os.Build.VERSION.SDK_INT);
        BoundModelJob job=admission.open(generation,SPEC);
        try{
            OwnedFixtureChunks.admit(job,Long.MAX_VALUE,false);
            return new Capture(job,generation);
        }catch(IOException|RuntimeException|Error e){job.close();throw e;}
    }
    final class Capture implements AutoCloseable {
        private final UUID generation;
        private final Thread worker;
        private volatile long received;
        private volatile boolean stopping,pauseRequested;
        private volatile Throwable error;
        private volatile Socket activeSocket;
        Capture(BoundModelJob job,UUID generation){
            this.generation=generation;
            worker=new Thread(()->{
                try(BoundModelJob lease=job){write(lease);}
                catch(Throwable failure){error=failure;}
            },"qa-owned-pipeline-original");
            worker.start();
        }
        public boolean alive(){return worker.isAlive();}
        public boolean isAlive(){return alive();}
        // Diagnostic only: not durable progress, no acknowledgment before pause() returns.
        public boolean hasReceivedPrefix(){return received>0 && alive() && !stopping && error==null;}
        public long receivedPrefixDiagnostics(){return received;}
        public long received(){return received;}
        private void write(BoundModelJob job)throws IOException{
            String stream=UUID.randomUUID().toString(),id=SPEC.identity(generation);
            try(SQLiteDatabase db=OwnedFixtureChunks.create(job)){
                db.beginTransaction();
                try{
                    OwnedFixtureChunks.schema(db);
                    long pos=0;int rows=0;String tag;
                    MessageDigest first=BoundModelJob.sha();
                    // Raw socket only for the first, deliberately withheld response. A short
                    // SO_TIMEOUT lets us observe Pause while peer withholds bytes; a timeout
                    // alone never means Pause. No buffered body data is thrown away on a pause.
                    try(Socket socket=new Socket(Proxy.NO_PROXY)){
                        activeSocket=socket;
                        OwnedFixtureChunks.need(!stopping,"original cancelled before GET");
                        socket.connect(new InetSocketAddress("127.0.0.1",37372),5000);
                        socket.setSoTimeout(5000);
                        OutputStream out=socket.getOutputStream();
                        out.write(("GET /model HTTP/1.1\r\nHost: 127.0.0.1:37372\r\nAccept-Encoding: identity\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                        out.flush();
                        InputStream in=socket.getInputStream();tag=OwnedFixtureHeaders.first(in);
                        socket.setSoTimeout(400);byte[] buf=new byte[OwnedFixtureChunks.CHUNK];
                        long idle=System.nanoTime();
                        while(!stopping){
                            int n;
                            try{n=in.read(buf);}
                            catch(SocketTimeoutException waiting){
                                OwnedFixtureChunks.need(waiting.bytesTransferred==0,"uncertain partial socket read");
                                if(stopping)break;
                                OwnedFixtureChunks.need(System.nanoTime()-idle<TimeUnit.SECONDS.toNanos(90),"first body idle");
                                continue;
                            }
                            // Bytes actually returned while Pause was racing the read still belong
                            // to this original prefix. A complete or truncated first GET is not Paused.
                            OwnedFixtureChunks.need(n>0 && pos+n<SPEC.total && ++rows<=OwnedFixtureChunks.MAX_ROWS,"not a bounded partial first GET");
                            OwnedFixtureChunks.put(db,id,stream,"P",pos,buf,n);first.update(buf,0,n);pos+=n;received=pos;idle=System.nanoTime();
                        }
                    }finally{activeSocket=null;} // response and socket closed before durable receipt is created
                    OwnedFixtureChunks.need(pauseRequested && pos>0,"no explicit Pause");
                    db.execSQL("INSERT INTO receipt(k,identity,stream,tag,prefix,psum,phase) VALUES(1,?,?,?,?,?,1)",
                        new Object[]{id,stream,tag,pos,BoundModelJob.hex(first.digest())});
                    OwnedFixtureChunks.verify(db,generation,SPEC,false);
                    OwnedFixtureChunks.sample(job.dir,"prefix-dirty");
                    db.setTransactionSuccessful();
                }finally{db.endTransaction();}
            }catch(SQLiteException e){throw new IOException("initial SQLite transaction",e);}
            BoundModelJob.syncDir(job.dir);OwnedFixtureChunks.sample(job.dir,"prefix-closed");
        }
        private void join()throws IOException{
            boolean interrupt=false;
            for(;;){try{worker.join();break;}catch(InterruptedException e){interrupt=true;}}
            if(interrupt){Thread.currentThread().interrupt();throw new IOException("interrupted waiting for writer close");}
        }
        private void abort()throws IOException{
            stopping=true;
            Socket socket=activeSocket;
            try{if(socket!=null)socket.close();}finally{join();}
        }
        public synchronized long pause()throws IOException{
            if(!hasReceivedPrefix()){
                abort();throw new IOException("No live original prefix available for Pause",error);
            }
            pauseRequested=true;stopping=true;join();
            if(error!=null)throw new IOException("original writer failed",error);
            long verified=inspect(generation);
            OwnedFixtureChunks.need(verified==received && verified>0 && verified<SPEC.total,"wrong reopened prefix");
            return verified;
        }
        @Override public synchronized void close()throws IOException{
            abort();
        }
    }
    private static HttpURLConnection request()throws IOException{
        HttpURLConnection c=(HttpURLConnection)new URL(URL).openConnection(Proxy.NO_PROXY);
        c.setRequestMethod("GET");c.setUseCaches(false);c.setInstanceFollowRedirects(false);
        c.setConnectTimeout(5000);c.setReadTimeout(4000);
        c.setRequestProperty("Accept-Encoding","identity");c.setRequestProperty("Connection","close");return c;
    }
    void resume(UUID generation,long ceiling)throws IOException{
        requireSupported(android.os.Build.VERSION.SDK_INT);
        try(var job=admission.open(generation,SPEC)){
            OwnedFixtureChunks.admit(job,ceiling,true);
            var receipt=OwnedFixtureChunks.closed(job,generation,SPEC,false);
            HttpURLConnection c=request();
            try{
                c.setRequestProperty("Range","bytes="+receipt.count+"-"+(SPEC.total-1));
                c.setRequestProperty("If-Match",receipt.tag);
                OwnedFixtureHeaders.suffix(c,receipt.count,receipt.tag); // before body or SQLite writes
                try(SQLiteDatabase db=OwnedFixtureChunks.connectExisting(job.dir.resolve(OwnedFixtureChunks.NAME))){
                    db.beginTransaction();
                    try{
                        var locked=OwnedFixtureChunks.verify(db,generation,SPEC,false);
                        OwnedFixtureChunks.need(locked.stream.equals(receipt.stream) && locked.tag.equals(receipt.tag) &&
                            locked.count==receipt.count,"changed checkpoint");
                        long pos=receipt.count;int rows=0;byte[] buf=new byte[OwnedFixtureChunks.CHUNK];
                        try(InputStream in=c.getInputStream()){
                            while(pos<SPEC.total){
                                int n=in.read(buf,0,(int)Math.min((long)buf.length,SPEC.total-pos));
                                OwnedFixtureChunks.need(n>0 && ++rows<=OwnedFixtureChunks.MAX_ROWS,"short suffix");
                                OwnedFixtureChunks.put(db,SPEC.identity(generation),receipt.stream,"R",pos,buf,n);pos+=n;
                            }
                            OwnedFixtureChunks.need(in.read()==-1,"extra suffix");
                        }
                        db.execSQL("UPDATE receipt SET phase=2 WHERE k=1 AND phase=1");
                        OwnedFixtureChunks.sample(job.dir,"candidate-dirty");
                        OwnedFixtureChunks.verify(db,generation,SPEC,true);
                        db.setTransactionSuccessful();
                    }finally{db.endTransaction();}
                }catch(SQLiteException e){throw new IOException("SQLite resume transaction",e);}
            }finally{c.disconnect();}
            BoundModelJob.syncDir(job.dir);OwnedFixtureChunks.sample(job.dir,"candidate-closed");
            OwnedFixtureChunks.closed(job,generation,SPEC,true);
        }
    }
}
