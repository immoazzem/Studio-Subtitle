package com.studiosubtitle;
import java.io.File;
import java.util.List;
import java.util.function.ToLongFunction;
final class FidelityBundleStage {
    static final class Asset {
        final String name, sha; final long bytes;
        Asset(String name,long bytes,String sha){this.name=name;this.bytes=bytes;this.sha=sha;}
    }
    interface Loaded<T>{T use(File root) throws Exception;}
    static <T> T withVerified(File source,File cache,List<Asset> assets,Runnable cancel,ToLongFunction<File> space,Loaded<T> load)throws Exception {
        throw new IllegalStateException("Bundle staging is not implemented yet.");
    }
}
