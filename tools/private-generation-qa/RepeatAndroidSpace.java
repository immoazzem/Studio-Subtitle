package com.studiosubtitle;
import android.os.Process;
import android.os.StatFs;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;
import java.io.IOException;
import java.nio.file.Path;

/** Measure actual allocated sectors, not logical length, and available space for this UID. */
final class RepeatAndroidSpace implements RepeatFixture.Space {
    public RepeatFixture.Item item(Path path)throws IOException{
        try{
            StructStat s=Os.lstat(path.toString());boolean dir=OsConstants.S_ISDIR(s.st_mode);
            if(s.st_uid!=Process.myUid()||(!dir&&(!OsConstants.S_ISREG(s.st_mode)||s.st_nlink!=1))||s.st_blocks<0)
                throw new IOException("unqualified accounting inventory");
            return new RepeatFixture.Item(s.st_dev,s.st_ino,s.st_size,Math.multiplyExact(s.st_blocks,512L),dir);
        }catch(ErrnoException e){throw new IOException("cannot measure allocated space",e);}
    }
    public long unit(Path root){return new StatFs(root.toString()).getBlockSizeLong();}
    public long free(Path root){return new StatFs(root.toString()).getAvailableBytes();}
}
