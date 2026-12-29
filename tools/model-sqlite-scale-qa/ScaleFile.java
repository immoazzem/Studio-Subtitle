package com.studiosubtitle;

import android.database.sqlite.SQLiteDatabase;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.EnumSet;
import java.util.UUID;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.*;

/** A QA-only private, disposable candidate. There is NO installation, replacement, atomic
 * publish or slot release operation. An already existing file, including an interrupted one,
 * is never adopted, overwritten, truncated, renamed or cleaned up. New attempt requires a
 * different explicitly provisioned empty fixture, not a silent production repair. */
final class ScaleFile {
    static final String NAME="qa-candidate.bin";
    interface Observer {void progress(long forcedAtKillBarrierOrWritten) throws IOException;}
    static void materialize(StudioModelAdmission co,UUID g,long ceiling,Observer observer)throws IOException {
        long start=ResourceMeter.tick();BoundModelJob.Spec spec=ScaleSeed.SPEC;
        try(var job=co.open(g,spec)){
            // Includes strictly closed inventory (no output, journal, WAL or unexpected entries).
            ScaleChunks.admit(job,ceiling,true);ResourceMeter.sample(job.dir,"before-copy");
            ScaleChunks.closed(job,g,spec,true); // verify the whole original before creating an output.
            ResourceMeter.elapsed("copy-preverify",start);
            Path dest=job.dir.resolve(NAME);long copyStart=ResourceMeter.tick();
            try(SQLiteDatabase db=ScaleChunks.connectExisting(job.dir.resolve(ScaleChunks.NAME))){
                // Same snapshot for generation/receipt/row proofs, streaming writes and pin.
                // No transaction mutation or durable "complete" marker is requested by a copy.
                db.beginTransaction();
                try{
                    try(var out=FileChannel.open(dest,EnumSet.of(CREATE_NEW,WRITE),
                            PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))){
                        BoundModelJob.syncDir(job.dir);
                        final long[] count={0L};
                        ScaleChunks.verifyInto(db,g,spec,true,bytes->{
                            ByteBuffer b=ByteBuffer.wrap(bytes);
                            while(b.hasRemaining())ScaleChunks.need(out.write(b)>0,"zero candidate write");
                            count[0]=Math.addExact(count[0],bytes.length);
                            if(count[0]%(8L<<20)==0){
                                if(observer!=null && count[0]==ScaleSeed.PREFIX)out.force(true);
                                ResourceMeter.sample(job.dir,"copy-at-"+count[0]);
                            }
                            if(observer!=null)observer.progress(count[0]);
                        });
                        ScaleChunks.need(count[0]==spec.total && out.size()==spec.total,"candidate extent");
                        out.force(true);
                    }
                    db.setTransactionSuccessful();
                }finally{db.endTransaction();}
            }
            BoundModelJob.syncDir(job.dir);ResourceMeter.sample(job.dir,"copied-closed");
            ResourceMeter.elapsed("copy-verify-rows-force-close",copyStart);
            long readStart=ResourceMeter.tick();
            ScaleChunks.need(Files.isRegularFile(dest,NOFOLLOW_LINKS) && Files.size(dest)==spec.total &&
                 spec.pin.equals(BoundModelJob.hash(dest)),"candidate readback");
            ResourceMeter.elapsed("copy-reopened-file-sha",readStart);
        }
        ResourceMeter.elapsed("materialize-total",start);
    }
}
