package com.studiosubtitle;

import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** Plain-Java fixture checks. argv[0] is a fresh test directory; independent file read oracle. */
public final class ReadPumpCheck {
    static final byte[] NEW=new byte[24607], OLD=new byte[24607];
    static { Arrays.fill(OLD,(byte)'O'); for(int i=0;i<NEW.length;i++)NEW[i]=(byte)((73*i+17*(i/4)+i/32+91)%256); }
    static String sha(byte[] b)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));}
    static void need(boolean b,String why){if(!b)throw new AssertionError(why);}
    static void refuses(Run r)throws Exception{try{r.run();}catch(IOException expected){return;}throw new AssertionError("expected read refusal");}
    interface Run {void run()throws Exception;}
    public static void main(String[] a)throws Exception{
        Path p=Path.of(a[0],"held");Files.write(p,OLD,StandardOpenOption.CREATE_NEW);
        String old=sha(OLD),fresh=sha(NEW);
        try(FileInputStream in=new FileInputStream(p.toFile())){
            QaReadPump pump=new QaReadPump(in,old);String h=pump.begin();
            need(h.equals(sha(Arrays.copyOf(OLD,8193)))&&in.getChannel().position()==8193,"wrong held prefix/offset");
            Path replacement=Path.of(a[0],"different");Files.write(replacement,NEW,StandardOpenOption.CREATE_NEW);
            Files.move(replacement,p,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            need(pump.finish().equals(old)&&in.getChannel().position()==24607,"tail reopened a replacement path");
            refuses(pump::finish);refuses(pump::begin);
        }
        for(byte[] b:new byte[][]{Arrays.copyOf(NEW,7),Arrays.copyOf(NEW,10000),Arrays.copyOf(NEW,NEW.length+1),OLD})
            refuses(()->{QaReadPump x=new QaReadPump(new ByteArrayInputStream(b),fresh);x.begin();x.finish();});
        try(FileInputStream in=new FileInputStream(p.toFile())){
            QaReadPump x=new QaReadPump(in,fresh);refuses(x::finish);
            need(x.begin().equals(sha(Arrays.copyOf(NEW,8193))),"wrong fresh head");
            need(x.finish().equals(fresh),"wrong fresh tail");
        }
        System.out.println("read cursor: actual renamed-path old handle, new reopen, 2 illegal repeats, 4 body refusals, pre-begin refusal");
    }
}
