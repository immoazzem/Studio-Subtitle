package com.studiosubtitle;

import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.*;

/** Explicit fixture-only recovery. Never deletes, renames, appends to, or publishes the held
 * candidate. No path or network input. The source is the verified generation's own sealed DB. */
final class RetryFile {
    static final long NEED=ScaleChunks.NEED+(9L<<20);
    static final class Budget extends IOException {}
    static void copy(StudioModelAdmission co,UUID owner,long ceiling)throws IOException {
        copy(co,owner,ceiling,null);
    }
    static void copy(StudioModelAdmission co,UUID owner,long ceiling,ScaleFile.Observer observer)throws IOException {
        final var spec=ScaleSeed.SPEC;
        try(var job=co.open(owner,spec)){
            Set<String> want=new HashSet<>(Arrays.asList("writer.lock",ScaleChunks.NAME,ScaleFile.NAME));
            try(DirectoryStream<Path> all=Files.newDirectoryStream(job.dir)){
                for(Path p:all)ScaleChunks.need(want.remove(p.getFileName().toString()),"unexpected entry during explicit retry");
            }
            ScaleChunks.need(want.isEmpty(),"missing retry input");
            Path part=job.dir.resolve(ScaleFile.NAME),dbfile=job.dir.resolve(ScaleChunks.NAME),next=job.dir.resolve(InterruptedJourney.RETRY);
            try {
                StructStat d=Os.lstat(job.dir.toString()),p=Os.lstat(part.toString()),s=Os.lstat(dbfile.toString());
                ScaleChunks.need(OsConstants.S_ISREG(p.st_mode) && p.st_dev==d.st_dev && p.st_nlink==1 &&
                    (p.st_mode&077)==0 && p.st_size==ScaleSeed.PREFIX && p.st_blocks>0 && p.st_blocks<=(9L<<20)/512 &&
                    OsConstants.S_ISREG(s.st_mode) && s.st_dev==d.st_dev && s.st_nlink==1 && (s.st_mode&077)==0 &&
                    s.st_size>0 && s.st_size<=ScaleChunks.FILE_ALLOWANCE,"invalid private retry input");
            }catch(android.system.ErrnoException e){throw new IOException("retry input stat failed",e);}
            if(Math.min(ceiling,ScaleChunks.sample(job.dir,"retry-budget"))<NEED)throw new Budget();
            ScaleChunks.need(InterruptedJourney.PART.equals(BoundModelJob.hash(part)),"held candidate not exact forced prefix");
            try(SQLiteDatabase db=ScaleChunks.connectExisting(dbfile)){
                db.beginTransaction();
                try{
                    ScaleChunks.need("ok".equals(DatabaseUtils.stringForQuery(db,"PRAGMA integrity_check",null)),"unhealthy retry DB");
                    var verified=ScaleChunks.verify(db,owner,spec,true);
                    ScaleChunks.need(verified.count==ScaleSeed.PREFIX,"wrong retry checkpoint");
                    try(FileChannel out=FileChannel.open(next,EnumSet.of(CREATE_NEW,WRITE),
                           PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))){
                        BoundModelJob.syncDir(job.dir);
                        final long[] written={0L};
                        ScaleChunks.verifyInto(db,owner,spec,true,chunk->{
                            ByteBuffer buf=ByteBuffer.wrap(chunk);
                            while(buf.hasRemaining())ScaleChunks.need(out.write(buf)>0,"stalled retry output");
                            written[0]=Math.addExact(written[0],chunk.length);
                            if(observer!=null && written[0]==(4L<<20)){
                                out.force(true);
                                observer.progress(written[0]);
                            }
                        });
                        ScaleChunks.need(out.size()==spec.total,"retry candidate length");out.force(true);
                    }
                    db.setTransactionSuccessful();
                }finally{db.endTransaction();}
            }
            BoundModelJob.syncDir(job.dir);
            ScaleChunks.need(Files.isRegularFile(next,NOFOLLOW_LINKS) && Files.size(next)==spec.total &&
                spec.pin.equals(BoundModelJob.hash(next)) && InterruptedJourney.PART.equals(BoundModelJob.hash(part)),"retry readback");
        }
    }
}
