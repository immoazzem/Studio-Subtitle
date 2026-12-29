package com.studiosubtitle;

import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;
import android.system.ErrnoException;
import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.file.Path;

/** Ordinary API-35 app-UID descriptor identity; never follows a legacy source/receipt symlink. */
final class LegacyAndroid implements LegacyInput.Platform {
    private static LegacyInput.Stamp stamp(StructStat st)throws IOException{
        if(!OsConstants.S_ISREG(st.st_mode)||st.st_nlink!=1)throw new IOException("nonregular or multiply linked fixture");
        return new LegacyInput.Stamp(st.st_dev,st.st_ino,st.st_size);
    }
    public LegacyInput.Stamp stat(Path path)throws IOException{
        try{return stamp(Os.lstat(path.toString()));}
        catch(ErrnoException e){throw new IOException("legacy lstat failed",e);}
    }
    public LegacyInput.Handle open(Path path)throws IOException{
        final FileDescriptor descriptor;
        try{
            descriptor=Os.open(path.toString(),OsConstants.O_RDONLY|OsConstants.O_NOFOLLOW|
                OsConstants.O_CLOEXEC|OsConstants.O_NONBLOCK,0);
        }catch(ErrnoException e){throw new IOException("legacy descriptor open failed",e);}
        try{
            stamp(Os.fstat(descriptor));
            FileInputStream stream=new FileInputStream(descriptor);
            FileChannel channel=stream.getChannel();
            return new LegacyInput.Handle(){
                public FileChannel channel(){return channel;}
                public LegacyInput.Stamp stat()throws IOException{
                    try{return stamp(Os.fstat(descriptor));}
                    catch(ErrnoException e){throw new IOException("legacy fstat failed",e);}
                }
                public void close()throws IOException{
                    // A FileInputStream created from an external descriptor need not own it.
                    try{stream.close();}
                    finally{if(descriptor.valid())try{Os.close(descriptor);}catch(ErrnoException e){throw new IOException(e);}}
                }
            };
        }catch(IOException|ErrnoException|RuntimeException e){
            if(descriptor.valid())try{Os.close(descriptor);}catch(ErrnoException close){e.addSuppressed(close);}
            throw new IOException("legacy descriptor unavailable",e);
        }
    }
}
