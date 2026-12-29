package com.studiosubtitle;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
public final class HostProbe {
    public static void main(String[] args)throws Exception{
        Path root=Paths.get(args[1]);String url=args[2];
        var asset=PrivateCheckpoint.Asset.parse(url,"24607","6f9073902d18081233fe8745c5bb0ae12411ab08988e79dbdd74a4913ed49e1b");
        var spec=new BoundModelJob.Spec("qa-owned-original.bin",url,asset.total(),asset.pin());var slot=new ExclusiveTransferSlot(root);
        try {
            if(args[0].equals("capture")){
                UUID g=slot.claim(spec,()->{});System.out.println("OWNER "+g);System.out.flush();
                var job=slot.open(g,spec);CountDownLatch got=new CountDownLatch(1);
                try(var s=new BoundStream.Session(job,asset,n->{if(n==8193)got.countDown();})){
                    if(!got.await(10,TimeUnit.SECONDS))throw new AssertionError("no live prefix");
                    try{slot.release(g,spec);throw new AssertionError("live writer released");}
                    catch(IOException expected){if(!expected.getMessage().contains("writer busy"))throw expected;}
                    System.out.println("STAGED 8193");System.out.flush();
                    var input=new BufferedReader(new InputStreamReader(System.in));if(!"PAUSE".equals(input.readLine()))throw new AssertionError();
                    var r=s.pause();if(s.live.writerAlive() || s.live.writerOpen())throw new AssertionError("live writer");
                    System.out.println("PAUSED "+r.count);System.out.flush();input.readLine();
                }
            }else{
                UUID g=UUID.fromString(args[3]);
                switch(args[0]){
                    case "release":slot.release(g,spec);System.out.println("RELEASED");break;
                    case "legacy":slot.legacy(()->System.out.println("LEGACY"));break;
                    case "resume":try(var j=slot.open(g,spec)){BoundStream.resume(j,asset);System.out.println("VERIFIED 24607");}break;
                    case "inspect":try(var j=slot.open(g,spec)){System.out.println("PAUSED "+j.paused().count);}break;
                    default:throw new AssertionError("unknown command");
                }
            }
        }catch(IOException expected){System.out.println("REFUSED "+expected.getMessage());System.exit(2);}
    }
}
