package com.studiosubtitle;

import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteDatabaseCorruptException;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;
import java.io.IOException;
import java.nio.file.Path;
import java.util.UUID;

/** Real Android adapter only in the detached debug fixture, never the product source tree. */
final class DiscardPlatform {
    static QaDiscard.Id inspect(Path p,boolean directory)throws IOException{
        try{
            StructStat x=Os.lstat(p.toString());
            QaDiscard.need((directory?OsConstants.S_ISDIR(x.st_mode):OsConstants.S_ISREG(x.st_mode)) &&
                (x.st_mode&077)==0 && x.st_uid==Os.getuid() && (directory || x.st_nlink==1) &&
                x.st_dev>0 && x.st_ino>0 && x.st_size>=0,"unexpected private inode, link count, owner or mode");
            return new QaDiscard.Id(x.st_dev,x.st_ino,x.st_size);
        }catch(ErrnoException e){throw new IOException("cannot confirm private fixture entry",e);}
    }
    static void verifySealed(Path p,UUID g)throws IOException {
        // Read-only, no recovery/sidecar creation. Corruption must not call Android's normal
        // database-error handler, which is allowed to remove a DB.
        var opts=new SQLiteDatabase.OpenParams.Builder().setOpenFlags(SQLiteDatabase.OPEN_READONLY |
            SQLiteDatabase.NO_LOCALIZED_COLLATORS)
            .setErrorHandler(db->{throw new SQLiteDatabaseCorruptException("fixture held; no deletion");}).build();
        try(SQLiteDatabase db=SQLiteDatabase.openDatabase(p.toFile(),opts)){
            QaDiscard.need(db.isReadOnly() && "ok".equals(DatabaseUtils.stringForQuery(db,"PRAGMA integrity_check",null)),
                "sealed source not healthy");
            var r=ScaleChunks.verify(db,g,QaDiscard.SPEC,true);
            QaDiscard.need(r.count==(8L<<20) && "\"large-A\"".equals(r.tag),"wrong sealed fixture");
        }catch(RuntimeException e){throw new IOException("unverified fixture DB remains held",e);}
    }
}
