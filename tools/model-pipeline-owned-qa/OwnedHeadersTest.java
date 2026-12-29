package com.studiosubtitle;

import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.*;
import java.util.concurrent.*;
import java.security.*;
import java.util.Arrays;

/** Real loopback JVM HTTP guard; Android transaction/lease behavior is separately instrumented. */
public final class OwnedHeadersTest {
    static final byte[] BODY=new byte[24607];
    static { for(int i=0;i<BODY.length;i++) BODY[i]=(byte)(73*i+17*(i/4)+i/32+91); }
    static final String TAG="\"qa-version-A\"";
    static int checks;
    interface Try {void run()throws Exception;}
    static void reject(Try test)throws Exception {
        try{test.run();}catch(IOException expected){checks++;return;}
        throw new AssertionError("invalid response accepted");
    }
    static void ok(boolean b){if(!b)throw new AssertionError();checks++;}
    static InputStream raw(String header){
        return new ByteArrayInputStream((header+"\r\n").getBytes(java.nio.charset.StandardCharsets.US_ASCII));
    }
    static void rawChecks()throws Exception{
        String first="HTTP/1.1 200 OK\r\nContent-Length: 24607\r\nETag: "+TAG+"\r\n";
        ok(TAG.equals(OwnedFixtureHeaders.first(raw(first))));
        reject(()->OwnedFixtureHeaders.first(raw(first+"etag: "+TAG+"\r\n")));
        reject(()->OwnedFixtureHeaders.first(raw(first.replace(TAG,"\"wrong\""))));
        reject(()->OwnedFixtureHeaders.first(raw(first+"Transfer-Encoding: chunked\r\n")));
        reject(()->OwnedFixtureHeaders.first(raw(first+"Content-Range: bytes 0-24606/24607\r\n")));
        reject(()->OwnedFixtureHeaders.first(raw(first.replace("HTTP/1.1 200 OK","HTTP/1.1 302 Redirect"))));
        ByteArrayInputStream in=new ByteArrayInputStream((first+"\r\nZ").getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        ok(TAG.equals(OwnedFixtureHeaders.first(in))&&in.read()=='Z'); // no body prefetch
    }
    static HttpURLConnection dial(int port,String path)throws Exception {
        HttpURLConnection c=(HttpURLConnection)new URL("http://127.0.0.1:"+port+path).openConnection(Proxy.NO_PROXY);
        c.setReadTimeout(4000);c.setRequestProperty("Accept-Encoding","identity");
        return c;
    }
    public static void main(String[] args)throws Exception {
        rawChecks();
        HttpServer s=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        ExecutorService pool=Executors.newCachedThreadPool();s.setExecutor(pool);
        CountDownLatch flushed=new CountDownLatch(1),release=new CountDownLatch(1);
        s.createContext("/",x->{
            try(x){
                String mode=x.getRequestURI().getPath();
                boolean first=mode.startsWith("/first");
                x.getResponseHeaders().add("ETag", mode.endsWith("stale")?"\"stale\"":TAG);
                if(mode.endsWith("dup"))x.getResponseHeaders().add("ETag",TAG);
                if(!first)x.getResponseHeaders().add("Content-Range",mode.endsWith("range")?"bytes 8194-24606/24607":"bytes 8193-24606/24607");
                if(mode.endsWith("encoded"))x.getResponseHeaders().add("Content-Encoding","gzip");
                if(mode.endsWith("multipart"))x.getResponseHeaders().add("Content-Type","multipart/byteranges");
                x.sendResponseHeaders(first?200:206,first?24607:16414);
                if(first){x.getResponseBody().write(BODY,0,8193);x.getResponseBody().flush();flushed.countDown();try{release.await(20,TimeUnit.SECONDS);}catch(InterruptedException ignored){}}
                else x.getResponseBody().write(BODY,8193,16414);
            }catch(IOException ignored){}
        });
        s.start();int port=s.getAddress().getPort();
        try {
            HttpURLConnection first=dial(port,"/first");
            try{
                ok(TAG.equals(OwnedFixtureHeaders.first(first)));
                byte[] got=first.getInputStream().readNBytes(8193);
                ok(flushed.await(1,TimeUnit.SECONDS)&&Arrays.equals(got,Arrays.copyOf(BODY,8193)));
                // Hold beyond the original read timeout, then close, with no further socket read.
                Thread.sleep(4200);ok(!Arrays.equals(got,BODY));
            }finally{first.disconnect();}
            for(String path:new String[]{"/first-stale","/first-dup","/first-encoded","/first-multipart"}){
                HttpURLConnection c=dial(port,path);try{reject(()->OwnedFixtureHeaders.first(c));}finally{c.disconnect();}
            }
            HttpURLConnection suffix=dial(port,"/suffix");
            try{OwnedFixtureHeaders.suffix(suffix,8193,TAG);ok(Arrays.equals(suffix.getInputStream().readAllBytes(),Arrays.copyOfRange(BODY,8193,BODY.length)));}finally{suffix.disconnect();}
            for(String path:new String[]{"/suffix-stale","/suffix-dup","/suffix-range","/suffix-encoded","/suffix-multipart"}){
                HttpURLConnection c=dial(port,path);try{reject(()->OwnedFixtureHeaders.suffix(c,8193,TAG));}finally{c.disconnect();}
            }
        }finally{release.countDown();s.stop(0);pool.shutdownNow();}
        System.out.println("Owned fixture HTTP header guard: "+checks+" checks");
    }
}
