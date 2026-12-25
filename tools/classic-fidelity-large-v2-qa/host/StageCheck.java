package com.studiosubtitle;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.CancellationException;
final class StageCheck {
    static void ok(boolean b,String message){if(!b)throw new AssertionError(message);}
    static final long R=64L<<20;
    static String hash(byte[] b)throws Exception{return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));}
    static final class Case implements AutoCloseable {
        final Path home=Files.createTempDirectory("fixture-"),src=Files.createDirectory(home.resolve("source")),cache=Files.createDirectory(home.resolve("cache"));
        final List<FidelityBundleStage.Asset> pins=new ArrayList<>();
        Case()throws Exception{put("encoder.onnx",new byte[]{4,6,9});put("weights.data",new byte[70_000]);}
        void put(String name,byte[] b)throws Exception{Files.write(src.resolve(name),b);pins.add(new FidelityBundleStage.Asset(name,b.length,hash(b)));}
        void noParts()throws Exception{try(var s=Files.walk(cache)){ok(s.noneMatch(p->p.getFileName().toString().equals("pending")),"stage remains");}}
        public void close()throws Exception{try(var s=Files.walk(home)){for(Path p:s.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    static void unchangedNamesBothVerified()throws Exception{try(Case c=new Case()){
        int v=FidelityBundleStage.withVerified(c.src.toFile(),c.cache.toFile(),c.pins,()->{},p->Long.MAX_VALUE,d->{
            Files.write(c.src.resolve("encoder.onnx"),new byte[]{8,8,8});
            ok(Arrays.equals(Files.readAllBytes(d.toPath().resolve("encoder.onnx")),new byte[]{4,6,9}),"source isolation");
            ok(Files.size(d.toPath().resolve("weights.data"))==70_000,"sidecar basename");
            ok(d.list().length==2,"only declared assets");return 42;});
        ok(v==42,"callback returned");c.noParts();
    }}
    static void failBeforeOpen(String kind)throws Exception{try(Case c=new Case()){
        boolean[] seen={false};int[] checks={0};long size=70_003;
        if(kind.equals("changed"))Files.write(c.src.resolve("weights.data"),new byte[]{1},StandardOpenOption.WRITE);
        if(kind.equals("short"))Files.write(c.src.resolve("weights.data"),new byte[]{3});
        if(kind.equals("duplicate"))c.pins.add(c.pins.get(1));
        boolean fail=false;
        try{FidelityBundleStage.withVerified(c.src.toFile(),c.cache.toFile(),c.pins,()->{if(kind.equals("cancel")&&++checks[0]>=5)throw new CancellationException();},
                d->kind.equals("total")?R+size-1:Long.MAX_VALUE,d->{seen[0]=true;return null;});}
        catch(IOException|IllegalArgumentException|CancellationException e){fail=true;}
        ok(fail&&!seen[0],"must reject "+kind+" without opening");c.noParts();
    }}
    static void recoverAbandoned()throws Exception{try(Case c=new Case()){
        Path pending=Files.createDirectories(c.cache.resolve("fidelity-external-stage-v1/pending"));
        Files.write(pending.resolve("old.data"),new byte[]{1});
        FidelityBundleStage.withVerified(c.src.toFile(),c.cache.toFile(),c.pins,()->{},p->Long.MAX_VALUE,d->{
            ok(!Files.exists(d.toPath().resolve("old.data")),"stale file leaked");return null;});c.noParts();
    }}
    static void noInterference()throws Exception{try(Case c=new Case()){
        FidelityBundleStage.withVerified(c.src.toFile(),c.cache.toFile(),c.pins,()->{},p->Long.MAX_VALUE,d->{
            boolean refused=false;
            try{FidelityBundleStage.withVerified(c.src.toFile(),c.cache.toFile(),c.pins,()->{},p->Long.MAX_VALUE,e->{throw new AssertionError("overlapping open");});}
            catch(IOException expected){refused=true;}
            ok(refused&&Files.exists(d.toPath().resolve("weights.data")),"live stage was removed");return null;});c.noParts();
    }}
    public static void main(String[] args)throws Exception{
        unchangedNamesBothVerified();for(String k:List.of("changed","short","duplicate","cancel","total"))failBeforeOpen(k);
        recoverAbandoned();noInterference();System.out.println("8/8 verified-bundle staging cases passed");
    }
}
