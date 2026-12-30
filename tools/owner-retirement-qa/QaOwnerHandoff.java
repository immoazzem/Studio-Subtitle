package com.studiosubtitle;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.UUID;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.READ;

/** Debug-only handoff. No marker pathname is renamed, released, replaced or reused.
 * Lock order: admission -> original nonblocking generation writer -> exclusive rolling bank.
 * Admission holds through the provider's actual PREPARING journal and enqueue callback.
 * Once parked for retirement the original owner can never start a new writer or model reader. */
final class QaOwnerHandoff {
    private QaOwnerHandoff(){}
    private interface Operation {
        void run(OwnerRetirement retirement,String key,String origin,String bankPermit)throws IOException;
    }
    private static void qualified(Path root,UUID g,BoundModelJob job,String selected,Operation op)throws IOException{
        try(QaSqlTerminal sql=new QaSqlTerminal(root,g,job,false)){
            RollingBanks banks=new RollingBanks(root,98333L,sql);
            RollingBanks.Pin pin=new RollingBanks.Pin(OwnedFixtureWorker.SPEC.total,OwnedFixtureWorker.SPEC.pin);
            // Caller-supplied key is rechecked. Automatic provider discovery instead starts
            // from the real current bank page and then revalidates its SQL-bound stage permit.
            String key=selected==null?banks.inspect().key:selected;
            String stage=banks.retirePermit(key,pin,sql);
            banks.withRetirement(key,pin,sql,stage,()->{
                String origin=sql.binding();
                op.run(new OwnerRetirement(root,sql),key,origin,stage);
            });
        }
    }
    static String prepare(Path root,UUID g,String key,ExclusiveTransferSlot.Step idle)throws IOException{
        RollingBanks.require(key!=null,"explicit selected bank required");
        String[] out={null};
        new ExclusiveTransferSlot(root).qaRetirement(g,j->qualified(root,g,j,key,(r,k,origin,stage)->{
            idle.run();out[0]=r.prepare(g,k,origin,stage);
        }));
        RollingBanks.require(out[0]!=null,"retirement offer unavailable");
        return out[0];
    }
    static void commit(Path root,UUID g,String key,String offer,ExclusiveTransferSlot.Step idle)throws IOException{
        RollingBanks.require(key!=null,"explicit selected bank required");
        new ExclusiveTransferSlot(root).qaRetirement(g,j->qualified(root,g,j,key,(r,k,origin,stage)->{
            idle.run();r.commit(g,k,origin,stage,offer);
        }));
    }
    static void verify(Path root,UUID g,String key,String offer)throws IOException{
        RollingBanks.require(key!=null,"explicit selected bank required");
        new ExclusiveTransferSlot(root).qaRetirement(g,j->qualified(root,g,j,key,
            (r,k,origin,stage)->r.committed(g,k,origin,stage,offer)));
    }
    // The canonical marker is a locator only. Full exact value, original SQL receipt and
    // independent physical enrollment are requalified before any callback is admitted.
    private static UUID locator(Path root)throws IOException{
        Path marker=root.resolve("studio-model-owner-v1");
        var a=ExclusiveTransferSlot.attributes(marker);
        RollingBanks.require(a!=null&&a.isRegularFile()&&a.size()>=55&&a.size()<=768,"original owner unavailable");
        byte[] data=new byte[(int)a.size()];
        try(DataInputStream in=new DataInputStream(Files.newInputStream(marker,READ,NOFOLLOW_LINKS))){
            in.readFully(data);RollingBanks.require(in.read()==-1,"owner changed while locating");
        }
        String[] rows=new String(data,StandardCharsets.US_ASCII).split("\n",-1);
        RollingBanks.require(rows.length==7&&rows[0].equals("STUDIO_MODEL_OWNER 2")&&rows[6].isEmpty(),"not original owner");
        try{
            UUID g=UUID.fromString(rows[1]);
            RollingBanks.require(g.toString().equals(rows[1])&&new String(data,StandardCharsets.US_ASCII).equals(
                "STUDIO_MODEL_OWNER 2\n"+OwnedFixtureWorker.SPEC.identity(g)+"\n"),"wrong canonical marker");
            return g;
        }catch(IllegalArgumentException e){throw new IOException("invalid original generation",e);}
    }
    /** Called only with the permanent admission mutex already held; never reacquire it. */
    static void admit(Path root,ExclusiveTransferSlot.Step idle,ExclusiveTransferSlot.Step enqueue)throws IOException{
        boolean[] entered={false};
        try{
            UUID g=locator(root);
            // Refuse without a second writer descriptor when the real ORT or app writer is active.
            try(BoundModelJob job=new BoundModelJob(root,g,OwnedFixtureWorker.SPEC)){
                qualified(root,g,job,null,(r,key,origin,stage)->{
                    String offered=r.offered(g,key,origin,stage);
                    r.committed(g,key,origin,stage,offered);
                    idle.run();
                    entered[0]=true;enqueue.run();
                });
            }
        }catch(IOException|RuntimeException e){
            // Only pre-admission refusals have no downstream work to reconcile. A genuine
            // provider/journal failure after the callback begins must keep normal semantics.
            if(entered[0])throw e;
            ExclusiveTransferSlot.Held held=new ExclusiveTransferSlot.Held("Model download slot held: no qualified completed handoff to an idle provider.");
            held.initCause(e);throw held;
        }
    }
}
