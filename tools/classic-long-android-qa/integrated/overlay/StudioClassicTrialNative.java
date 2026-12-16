package com.studiosubtitle;
public final class StudioClassicTrialNative {
 public interface Control { void check(); }
 public native long open(String model,int fd,int n,Control ctl);
 public native byte[] decode(long id,long offset,int frames,Control ctl);
 public native byte[] text(long id,int[] tokens);
 public native boolean close(long id);
}
