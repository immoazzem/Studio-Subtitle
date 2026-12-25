package com.studiosubtitle;

import java.io.*;
import java.nio.channels.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.function.ToLongFunction;

/** Debug-only preparation primitive for a reviewed ONNX graph set. The caller, never the
 * supplied directory, owns the pins. A locally generated inventory is NOT a trust anchor.
 * This has no model picker, production caller, download, or export capability. */
final class FidelityBundleStage {
    private FidelityBundleStage() {}
    static final class Asset {
        final String name, sha; final long bytes;
        Asset(String name,long bytes,String sha){this.name=name;this.bytes=bytes;this.sha=sha;}
    }
    interface Loaded<T>{T use(File root) throws Exception;}
    private static final long RESERVE=64L<<20, STRIDE=8L<<20;
    private static final LinkOption NOFOLLOW=LinkOption.NOFOLLOW_LINKS;
    private static void room(long remaining,long available)throws IOException{
        if(available<RESERVE || remaining>available-RESERVE)throw new IOException("Insufficient verified staging storage");
    }
    // Never recurse through arbitrary entries: this is our single app-private child.
    private static void removePending(Path pending)throws IOException{
        if(!Files.exists(pending,NOFOLLOW))return;
        if(!Files.isDirectory(pending,NOFOLLOW))throw new IOException("Invalid staging directory");
        try(DirectoryStream<Path> files=Files.newDirectoryStream(pending)){
            for(Path p:files){
                if(Files.isDirectory(p,NOFOLLOW))throw new IOException("Unexpected subdirectory in private stage");
                Files.delete(p);
            }
        }
        Files.delete(pending);
    }
    private static boolean digestMatches(byte[] bytes,String hex){
        for(int i=0;i<bytes.length;i++)if((bytes[i]&255)!=Integer.parseInt(hex.substring(2*i,2*i+2),16))return false;
        return true;
    }
    private static FileLock exclusive(FileChannel channel)throws IOException{
        try{
            FileLock l=channel.tryLock();
            if(l==null)throw new IOException("Model staging is already active");
            return l;
        }catch(OverlappingFileLockException e){throw new IOException("Model staging is already active",e);}
    }
    static <T> T withVerified(File source,File cache,List<Asset> allowed,Runnable cancel,
                            ToLongFunction<File> space,Loaded<T> load)throws Exception{
        final List<Asset> assets=new ArrayList<>(allowed);
        if(assets.isEmpty()||assets.size()>131||!Files.isDirectory(source.toPath(),NOFOLLOW)||
                !Files.isDirectory(cache.toPath(),NOFOLLOW))throw new IOException("Invalid local model directories");
        long total=0; Set<String> names=new HashSet<>();
        for(Asset a:assets){
            if(a==null||a.name==null||!a.name.matches("[A-Za-z0-9][A-Za-z0-9_.-]{0,74}\\.(onnx|data|bin)")||
                    !names.add(a.name)||a.sha==null||!a.sha.matches("[0-9a-f]{64}")||a.bytes<1||
                    a.bytes>Long.MAX_VALUE-total)throw new IllegalArgumentException("Invalid pinned artifact metadata");
            total+=a.bytes;
            Path p=source.toPath().resolve(a.name);
            if(!Files.isRegularFile(p,NOFOLLOW)||Files.size(p)!=a.bytes)throw new IOException("Missing or changed asset size");
        }
        cancel.run();
        Path root=cache.toPath().resolve("fidelity-external-stage-v1");
        Files.createDirectories(root);
        if(!Files.isDirectory(root,NOFOLLOW))throw new IOException("Invalid local stage root");
        Path pending=root.resolve("pending");
        try(FileChannel channel=FileChannel.open(root.resolve("stage.lock"),StandardOpenOption.CREATE,StandardOpenOption.WRITE,NOFOLLOW);
            FileLock ignored=exclusive(channel)){
            // OS releases the lock on process death; only a new exclusive owner can reap a partial set.
            removePending(pending);
            room(total,space.applyAsLong(root.toFile()));cancel.run();
            Files.createDirectory(pending);
            try{
                long left=total,stride=0;
                byte[] buf=new byte[65536];
                for(Asset a:assets){
                    cancel.run();room(left,space.applyAsLong(root.toFile()));
                    MessageDigest hash=MessageDigest.getInstance("SHA-256");
                    try(InputStream in=Files.newInputStream(source.toPath().resolve(a.name),NOFOLLOW);
                        OutputStream out=Files.newOutputStream(pending.resolve(a.name),StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE)){
                        long remaining=a.bytes;
                        while(remaining>0){
                            cancel.run();
                            if(stride>=STRIDE){room(left,space.applyAsLong(root.toFile()));stride=0;}
                            int n=in.read(buf,0,(int)Math.min(remaining,buf.length));
                            if(n<=0)throw new IOException("Truncated model asset");
                            out.write(buf,0,n);hash.update(buf,0,n);remaining-=n;left-=n;stride+=n;
                        }
                        if(in.read()!=-1)throw new IOException("Model asset grew during staging");
                    }
                    if(!digestMatches(hash.digest(),a.sha))throw new IOException("Pinned artifact digest mismatch");
                }
                cancel.run();room(0,space.applyAsLong(root.toFile()));
                // Keep each *named* sidecar accessible until all caller-owned runtime sessions have closed.
                return load.use(pending.toFile());
            }finally{removePending(pending);}
        }
    }
}
