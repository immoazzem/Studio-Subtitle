package com.studiosubtitle;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.UUID;

/** Fixed debug fixture; no arbitrary origin, path, auto request, retry, or automatic owner release. */
final class OwnedFixtureWorker {
    static final String URL="http://127.0.0.1:37372/model";
    static final BoundModelJob.Spec SPEC=new BoundModelJob.Spec("qa-owned-original.bin",URL,OwnedFixtureHeaders.TOTAL,
        "6f9073902d18081233fe8745c5bb0ae12411ab08988e79dbdd74a4913ed49e1b");
    private final StudioModelAdmission admission;
    private final java.nio.file.Path root;
    private final String processName;
    OwnedFixtureWorker(Context context){
        Context c=context.getApplicationContext();root=c.getNoBackupFilesDir().toPath();processName=c.getApplicationInfo().processName;admission=new StudioModelAdmission(c,new StudioStore(c).getModels());
    }
    static void requireSupported(int runtimeApi)throws IOException {
        if(runtimeApi < android.os.Build.VERSION_CODES.TIRAMISU)
            throw new IOException("Local QA transfer requires Android 13 or later");
    }
    UUID claim()throws IOException{
        requireSupported(android.os.Build.VERSION.SDK_INT);
        return admission.acquireOwned(SPEC);
    }
    long inspect(UUID generation)throws IOException{
        requireSupported(android.os.Build.VERSION.SDK_INT);
        try(var job=admission.open(generation,SPEC)){return OwnedFixtureChunks.inspect(job,generation,SPEC);}
    }
    private void primaryProcess()throws IOException{
        OwnedFixtureChunks.need(processName.equals(android.app.Application.getProcessName()),"unexpected fixture process");
    }
    boolean canStartClean()throws IOException{primaryProcess();return OwnedFixturePublication.fresh(root);}
    static final class Saved{
        final long count;
        final OwnedFixturePublication.State publication;
        Saved(long count,OwnedFixturePublication.State publication){this.count=count;this.publication=publication;}
    }
    Saved cold(UUID g)throws IOException{
        primaryProcess();requireSupported(android.os.Build.VERSION.SDK_INT);
        if(ExclusiveTransferSlot.attributes(root.resolve("studio-model-owner-v1"))==null){
            // A settled generation cannot use the now-vacant owner slot as authority.
            // Require the archived identity, full pinned target/anchor AND terminal SQLite
            // store under its original writer lease. No network, rename, or automatic release.
            try(BoundModelJob j=new BoundModelJob(root,g,SPEC)){
                OwnedFixtureChunks.need(OwnedFixturePublication.state(root,g)==OwnedFixturePublication.State.SETTLED,"missing settled evidence");
                OwnedFixtureChunks.closed(j,g,SPEC,true);
                return new Saved(SPEC.total,OwnedFixturePublication.State.SETTLED);
            }
        }
        try(BoundModelJob j=admission.open(g,SPEC)){
            long n=OwnedFixtureChunks.inspect(j,g,SPEC);
            var p=OwnedFixturePublication.state(root,g);
            OwnedFixtureChunks.need(p!=OwnedFixturePublication.State.SETTLED &&
                    (n==SPEC.total || p==OwnedFixturePublication.State.CLEAN),"publication inconsistent with held source");
            return new Saved(n,p);
        }
    }
    void publish(UUID g,OwnedFixturePublication.Trace trace,OwnedFixturePublication.Check barrier)throws IOException{
        trace.at(OwnedFixturePublication.Step.LEASE);
        requireSupported(android.os.Build.VERSION.SDK_INT);
        try(BoundModelJob j=admission.open(g,SPEC)){
            trace.at(OwnedFixturePublication.Step.REOPEN_SQL);OwnedFixtureChunks.closed(j,g,SPEC,true);
            OwnedFixturePublication.publish(j,g,out->OwnedFixtureChunks.copyTerminal(j,g,SPEC,out),barrier,trace);
            trace.at(OwnedFixturePublication.Step.LEASE_CLOSE);
        }
    }
    void settle(UUID g)throws IOException{
        primaryProcess();requireSupported(android.os.Build.VERSION.SDK_INT);
        new ExclusiveTransferSlot(root).withOwnedWriter(g,SPEC,j->{
            OwnedFixtureChunks.closed(j,g,SPEC,true);
            OwnedFixturePublication.settle(j,g);
        });
    }
    Capture start(UUID generation)throws IOException{return open(generation,0,Long.MAX_VALUE);}
    Capture resume(UUID generation,long previous,long ceiling)throws IOException{
        OwnedFixtureChunks.need(previous>0 && previous<SPEC.total,"not a partial checkpoint");
        return open(generation,previous,ceiling);
    }
    private Capture open(UUID generation,long previous,long ceiling)throws IOException{
        requireSupported(android.os.Build.VERSION.SDK_INT);
        BoundModelJob job=admission.open(generation,SPEC);
        try{
            boolean existing=previous!=0;
            OwnedFixtureChunks.admit(job,ceiling,existing);
            var receipt=existing?OwnedFixtureChunks.closed(job,generation,SPEC,false):null;
            OwnedFixtureChunks.need(receipt==null || receipt.count==previous,"changed checkpoint");
            return new Capture(job,generation,receipt);
        }catch(IOException|RuntimeException|Error e){job.close();throw e;}
    }

    final class Capture implements AutoCloseable {
        private final UUID generation;
        private final OwnedFixtureChunks.Receipt previous;
        private final long start;
        private final Thread thread;
        private volatile long received;
        private volatile boolean pauseRequested,cancelled;
        private volatile Throwable error;
        private volatile Socket activeSocket;
        Capture(BoundModelJob job,UUID g,OwnedFixtureChunks.Receipt old){
            generation=g;previous=old;start=old==null?0:old.count;received=start;
            thread=new Thread(()->{
                try(BoundModelJob lease=job){write(lease);}
                catch(Throwable fault){error=fault;}
            },"qa-owned-pipeline-leg");
            thread.start();
        }
        public boolean alive(){return thread.isAlive();}
        public boolean hasReceivedPrefix(){return received>start && alive() && !pauseRequested && !cancelled && error==null;}
        public long receivedPrefixDiagnostics(){return received;}
        private void write(BoundModelJob job)throws IOException{
            final boolean fresh=previous==null;
            String id=SPEC.identity(generation),stream=fresh?UUID.randomUUID().toString():previous.stream;
            long end;
            // Open the actual bounded peer and validate *before* opening the write transaction.
            try(Socket socket=new Socket(Proxy.NO_PROXY)){
                activeSocket=socket;
                OwnedFixtureChunks.need(!cancelled,"cancelled before GET");
                socket.connect(new InetSocketAddress("127.0.0.1",37372),5000);
                socket.setSoTimeout(5000);
                String conditional=fresh?"":"Range: bytes="+start+"-"+(SPEC.total-1)+"\r\nIf-Match: "+previous.tag+"\r\n";
                OutputStream out=socket.getOutputStream();
                out.write(("GET /model HTTP/1.1\r\nHost: 127.0.0.1:37372\r\nAccept-Encoding: identity\r\n"+conditional+"Connection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                out.flush();
                InputStream in=socket.getInputStream();
                String tag=OwnedFixtureHeaders.accept(in,start,fresh?null:previous.tag);
                socket.setSoTimeout(300);
                try(SQLiteDatabase db=fresh?OwnedFixtureChunks.create(job):OwnedFixtureChunks.connectExisting(job.dir.resolve(OwnedFixtureChunks.NAME))){
                    db.beginTransaction();
                    try{
                        MessageDigest rolling=BoundModelJob.sha();
                        if(fresh)OwnedFixtureChunks.schema(db);
                        else {
                            var locked=OwnedFixtureChunks.verify(db,generation,SPEC,false,rolling);
                            OwnedFixtureChunks.need(locked.count==start && locked.stream.equals(stream) && locked.tag.equals(tag),"changed locked receipt");
                            OwnedFixtureChunks.ensureCurrentForAppend(db);
                        }
                        end=OwnedFixtureBody.read(in,start,SPEC.total,new OwnedFixtureBody.Sink(){
                            int newRows;
                            public void put(long at,byte[] bytes,int count)throws IOException{
                                OwnedFixtureChunks.need(++newRows<=OwnedFixtureChunks.MAX_ROWS,"too many chunks");
                                OwnedFixtureChunks.put(db,id,stream,fresh?"P":"R",at,bytes,count);
                                rolling.update(bytes,0,count);received=at+count;
                            }
                            public boolean paused(){return pauseRequested;}
                            public boolean cancelled(){return cancelled;}
                        });
                        // End the actual peer before acknowledgement and before marking the SQL transaction successful.
                        socket.close();
                        boolean terminal=end==SPEC.total;
                        OwnedFixtureChunks.need(!cancelled && (terminal || (pauseRequested && end>start)),"incomplete leg");
                        String digest=BoundModelJob.hex(rolling.digest());
                        if(terminal)OwnedFixtureChunks.need(digest.equals(SPEC.pin),"wrong complete representation");
                        if(fresh){
                            db.execSQL("INSERT INTO receipt(k,identity,stream,tag,prefix,psum,phase,original,osum) VALUES(1,?,?,?,?,?,?,?,?)",
                                new Object[]{id,stream,tag,end,digest,terminal?2:1,end,digest});
                        } else {
                            db.execSQL("UPDATE receipt SET prefix=?,psum=?,phase=? WHERE k=1 AND phase=1 AND prefix=?",
                                new Object[]{end,digest,terminal?2:1,start});
                        }
                        var next=OwnedFixtureChunks.verify(db,generation,SPEC,terminal);
                        OwnedFixtureChunks.need(next.count==end && next.stream.equals(stream) && next.tag.equals(tag),"new receipt");
                        OwnedFixtureChunks.sample(job.dir,"leg-dirty");
                        db.setTransactionSuccessful();
                    }finally{db.endTransaction();}
                }catch(SQLiteException e){throw new IOException("fixture transaction",e);}
            }finally{activeSocket=null;}
            BoundModelJob.syncDir(job.dir);OwnedFixtureChunks.sample(job.dir,"leg-closed");
            var reopened=OwnedFixtureChunks.closed(job,generation,SPEC,end==SPEC.total);
            OwnedFixtureChunks.need(reopened.count==end && reopened.stream.equals(stream),"closed receipt");
        }
        private void join()throws IOException{
            boolean interrupt=false;
            for(;;){try{thread.join();break;}catch(InterruptedException e){interrupt=true;}}
            if(interrupt){Thread.currentThread().interrupt();throw new IOException("interrupted waiting for writer",error);}
        }
        public long result()throws IOException{
            join();
            if(error!=null)throw new IOException("transfer leg failed",error);
            long verified=inspect(generation); // reacquire admission after worker released its handle
            OwnedFixtureChunks.need(verified==received && verified>start && verified<=SPEC.total,"wrong durable extent");
            return verified;
        }
        public synchronized long pause()throws IOException{
            // A final byte can race the button. A finished, pinned representation stays verified.
            if(alive()){
                OwnedFixtureChunks.need(received>start,"nothing new to pause");
                pauseRequested=true;
            }
            return result();
        }
        @Override public synchronized void close()throws IOException{
            cancelled=true;
            Socket socket=activeSocket;
            try{if(socket!=null)socket.close();}finally{join();}
        }
    }
}
