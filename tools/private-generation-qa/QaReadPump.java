package com.studiosubtitle;

import java.io.*;
import java.security.*;
import java.util.Objects;

/** Bounded split read over one already-verified borrowed stream. No path, seek or reopen. */
final class QaReadPump {
    static final int SIZE=24607, PREFIX=8193;
    private final InputStream source;
    private final String expected;
    private final MessageDigest full=digest();
    private int phase;
    QaReadPump(InputStream source,String expected){
        this.source=Objects.requireNonNull(source);
        if(expected==null||!expected.matches("[0-9a-f]{64}"))throw new IllegalArgumentException("missing exact fixture pin");
        this.expected=expected;
    }
    private static MessageDigest digest(){
        try{return MessageDigest.getInstance("SHA-256");}catch(NoSuchAlgorithmException e){throw new AssertionError(e);}
    }
    private static String hex(byte[] b){
        StringBuilder s=new StringBuilder(b.length*2);
        for(byte x:b){s.append(Character.forDigit((x&255)>>>4,16));s.append(Character.forDigit(x&15,16));}
        return s.toString();
    }
    private void consume(int n,MessageDigest additionally)throws IOException{
        byte[] buf=new byte[4096];
        while(n>0){int count=source.read(buf,0,Math.min(n,buf.length));
            if(count<=0||count>n)throw new IOException("short fixture");
            full.update(buf,0,count);if(additionally!=null)additionally.update(buf,0,count);n-=count;}
    }
    String begin()throws IOException{
        if(phase!=0)throw new IOException("prefix already consumed");
        phase=-1;MessageDigest head=digest();consume(PREFIX,head);phase=1;return hex(head.digest());
    }
    String finish()throws IOException{
        if(phase!=1)throw new IOException("no live prefix");
        phase=-1;consume(SIZE-PREFIX,null);
        if(source.read()!=-1)throw new IOException("extra fixture bytes");
        String result=hex(full.digest());
        if(!expected.equals(result))throw new IOException("consumed generation changed");
        phase=2;return result;
    }
}
