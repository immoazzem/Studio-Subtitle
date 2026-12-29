package com.studiosubtitle;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Executes the same bounded body reader used on Android, not a byte-counter simulation. */
public final class OwnedReadLegTest {
    static final int TOTAL=24607;
    static int passed=0;
    static final byte[] ORIGINAL=new byte[TOTAL];
    static {new Random(7165).nextBytes(ORIGINAL);}
    interface Case {void run()throws Exception;}
    static void test(String name,Case c)throws Exception{c.run();passed++;System.out.println("PASS "+name);}
    static void need(boolean x){if(!x)throw new AssertionError();}
    static ByteArrayInputStream raw(String s){return new ByteArrayInputStream(s.getBytes(StandardCharsets.US_ASCII));}
    static String headers(int status,long offset,String tag,String extra){
        return "HTTP/1.1 "+status+" response\r\nETag: "+tag+"\r\nContent-Length: "+(TOTAL-offset)+"\r\n"+
            (status==206?"Content-Range: bytes "+offset+"-"+(TOTAL-1)+"/"+TOTAL+"\r\n":"")+extra+"\r\n";
    }
    static void refused(Case c)throws Exception{try{c.run();}catch(IOException ok){return;}throw new AssertionError("expected explicit refusal");}
    static final class Sink implements OwnedFixtureBody.Sink {
        final ByteArrayOutputStream bytes=new ByteArrayOutputStream();final long base; final long pauseAt;
        volatile boolean pause,cancel;long pos;
        Sink(int start,long stop){base=pos=start;pauseAt=stop;}
        public void put(long at,byte[] buf,int n){
            need(at==pos && n>0 && n<=4096);bytes.write(buf,0,n);pos+=n;
            if(pos==pauseAt)pause=true;
        }
        public boolean paused(){return pause;}
        public boolean cancelled(){return cancel;}
    }
    static void exact(int at)throws Exception {
        Sink s=new Sink(at,-1);
        need(OwnedFixtureBody.read(new ByteArrayInputStream(ORIGINAL,at,TOTAL-at),at,TOTAL,s)==TOTAL);
        need(Arrays.equals(s.bytes.toByteArray(),Arrays.copyOfRange(ORIGINAL,at,TOTAL)));
    }
    static void heldLoopback(int start,int end)throws Exception{
        ExecutorService exec=Executors.newSingleThreadExecutor();
        try(ServerSocket server=new ServerSocket(0,1,InetAddress.getLoopbackAddress())){
            var peer=exec.submit(()->{try(Socket c=server.accept()){c.setSoTimeout(4000);c.getOutputStream().write(ORIGINAL,start,end-start);
                c.getOutputStream().flush();return c.getInputStream().read();}});
            try(Socket s=new Socket(server.getInetAddress(),server.getLocalPort())){
                s.setSoTimeout(25);
                // Ask for Pause only after the socket's held body has produced at least one *real* empty timeout.
                Sink sink=new Sink(start,-1);
                InputStream in=new FilterInputStream(s.getInputStream()){
                    @Override public int read(byte[] a,int off,int n)throws IOException {
                        try{return super.read(a,off,n);}catch(SocketTimeoutException timeout){
                            if(sink.pos==end)sink.pause=true;
                            throw timeout;
                        }
                    }
                };
                need(OwnedFixtureBody.read(in,start,TOTAL,sink)==end);
                need(Arrays.equals(sink.bytes.toByteArray(),Arrays.copyOfRange(ORIGINAL,start,end)));
            }
            need(peer.get(5,TimeUnit.SECONDS)==-1);
        }finally{exec.shutdownNow();}
    }
    public static void main(String[] ignored)throws Exception{
        final String tag=OwnedFixtureHeaders.TAG;
        test("uninterrupted original to EOF",()->exact(0));
        test("final explicit range to EOF",()->exact(13589));
        test("real socket Pause at original prefix; peer sees close",()->heldLoopback(0,5137));
        test("real socket Pause on validated-suffix body; peer sees close",()->heldLoopback(5137,13589));
        test("short body rejected, not an implicit Pause",()->refused(()->OwnedFixtureBody.read(
              new ByteArrayInputStream(ORIGINAL,13589,777),13589,TOTAL,new Sink(13589,-1))));
        test("extra byte rejected at terminal",()->refused(()->OwnedFixtureBody.read(
              new ByteArrayInputStream(new byte[TOTAL+1]),0,TOTAL,new Sink(0,-1))));
        test("cancel is never Pause",()->{Sink s=new Sink(0,-1);s.cancel=true;
             refused(()->OwnedFixtureBody.read(new ByteArrayInputStream(ORIGINAL),0,TOTAL,s));});
        test("Pause cannot acknowledge zero new bytes",()->{Sink s=new Sink(5137,-1);s.pause=true;
             refused(()->OwnedFixtureBody.read(new ByteArrayInputStream(ORIGINAL),5137,TOTAL,s));});
        test("short socket timeout with uncertain bytes fails closed",()->{
            InputStream in=new InputStream(){public int read()throws IOException{return -1;}
                public int read(byte[] a,int off,int n)throws IOException{SocketTimeoutException e=new SocketTimeoutException();e.bytesTransferred=1;throw e;}};
            refused(()->OwnedFixtureBody.read(in,5137,TOTAL,new Sink(5137,-1)));});
        test("bounded literal 200",()->need(tag.equals(OwnedFixtureHeaders.accept(raw(headers(200,0,tag,"")),0,null))));
        test("bounded literal 206",()->need(tag.equals(OwnedFixtureHeaders.accept(raw(headers(206,13589,tag,"")),13589,tag))));
        test("206 must return saved validator",()->refused(()->OwnedFixtureHeaders.accept(raw(headers(206,13589,"\"wrong\"","")),13589,tag)));
        test("206 must start at new committed offset",()->refused(()->OwnedFixtureHeaders.accept(raw(headers(206,5137,tag,"")),13589,tag)));
        test("bounded raw fixture rejects transfer-coded framing",()->refused(()->OwnedFixtureHeaders.accept(raw(headers(206,5137,tag,"Transfer-Encoding: chunked\r\n")),5137,tag)));
        test("bounded raw fixture requires exact length",()->refused(()->OwnedFixtureHeaders.accept(raw(headers(206,5137,tag,"").replace("Content-Length: 19470\r\n","")),5137,tag)));
        test("no original replay in answer to a conditional request",()->refused(()->OwnedFixtureHeaders.accept(raw(headers(200,0,tag,"")),5137,tag)));
        System.out.println("Owned raw-leg body/header checks: "+passed+" passed");
    }
}
