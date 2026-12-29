import java.io.*;
import java.net.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import java.util.function.LongConsumer;

// QA-only replacement for the host java.net.http subscriber. Works with Android HttpURLConnection.
// Only the writer touches the response body and file channel. Pause is cooperative: a withheld
// read resolves at the finite read timeout; an uncommanded network timeout is an interruption.
final class LiveCapture implements AutoCloseable {
    final Path stage;
    private final HttpURLConnection http;
    private final InputStream body;
    private final FileChannel file;
    private final Thread writer;
    private final String tag, originalKey;
    private volatile boolean closing;
    private volatile IOException failure;
    private long count; // read after join

    private static List<String> headers(HttpURLConnection c, String name) {
        List<String> found = new ArrayList<>();
        for (var h:c.getHeaderFields().entrySet())
            if (name.equalsIgnoreCase(h.getKey())) found.addAll(h.getValue());
        return found;
    }
    static LiveCapture start(Path dir, PrivateCheckpoint.Asset asset, LongConsumer progress) throws IOException {
        PrivateCheckpoint.requireNew(dir, asset);
        return start(dir,asset,null,progress);
    }
    static LiveCapture start(Path dir, PrivateCheckpoint.Asset asset, Path ownedStage, LongConsumer progress) throws IOException {
        if(ownedStage!=null) PrivateCheckpoint.require(ownedStage.getParent().equals(dir) && Files.isRegularFile(ownedStage,LinkOption.NOFOLLOW_LINKS) && Files.size(ownedStage)==0,"NONEMPTY_STAGE");
        // Asset.parse restricts scheme, address, canonical path and port to this local fixture.
        HttpURLConnection c = (HttpURLConnection)asset.source().toURL().openConnection(Proxy.NO_PROXY);
        c.setRequestMethod("GET"); c.setUseCaches(false); c.setInstanceFollowRedirects(false);
        c.setConnectTimeout(5000); c.setReadTimeout(4000);
        c.setRequestProperty("Accept-Encoding","identity"); c.setRequestProperty("Connection","close");
        InputStream in = null;
        boolean handedOff = false;
        try {
            int status=c.getResponseCode();
            var tags=headers(c,"ETag"); var encoding=headers(c,"Content-Encoding");
            var types=headers(c,"Content-Type");
            PrivateCheckpoint.require(status==200 && tags.size()==1
                && PrivateCheckpoint.strong(tags.get(0)) && tags.get(0).length()<=512
                && headers(c,"Content-Length").equals(Collections.singletonList(Long.toString(asset.total())))
                && headers(c,"Content-Range").isEmpty() && headers(c,"Transfer-Encoding").isEmpty()
                && (encoding.isEmpty() || (encoding.size()==1 && "identity".equalsIgnoreCase(encoding.get(0))))
                && types.size()<=1 && (types.isEmpty() || !types.get(0).toLowerCase(Locale.ROOT).startsWith("multipart/")),
                "INITIAL_HEADERS");
            in=c.getInputStream();
            Path stage=ownedStage!=null ? ownedStage : Files.createFile(dir.resolve(UUID.randomUUID()+".part"),PrivateCheckpoint.PRIVATE);
            var live=new LiveCapture(stage,c,in,tags.get(0),asset.total(),progress);
            handedOff=true;
            return live;
        } finally {
            if(!handedOff) { try { if(in!=null) in.close(); } finally { c.disconnect(); } }
        }
    }
    private LiveCapture(Path s, HttpURLConnection c, InputStream in, String tag, long total, LongConsumer progress)
            throws IOException {
        this.stage=s; this.http=c; this.body=in; this.tag=tag; this.originalKey=PrivateCheckpoint.key(s);
        this.file=FileChannel.open(s,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS);
        writer=new Thread(()->write(total,progress),"owned-loopback-writer");
        try { writer.start(); } catch (RuntimeException | Error e) { file.close(); throw e; }
    }
    private void write(long total, LongConsumer progress) {
        try (FileChannel out=file; InputStream in=body) {
            byte[] bytes=new byte[8192];
            while(!closing) {
                final int n;
                try { n=in.read(bytes); }
                catch (SocketTimeoutException e) { if(closing) break; throw e; }
                PrivateCheckpoint.require(n>0 && n<=total-count,"INTERRUPTED");
                if(closing) break; // a queued block not written to disk is not part of the receipt
                var block=ByteBuffer.wrap(bytes,0,n);
                while(block.hasRemaining()) out.write(block);
                count+=n;
                progress.accept(count);
                PrivateCheckpoint.require(count<total,"NOT_PARTIAL");
            }
            out.force(true);
        } catch (IOException e) { failure=e; }
          catch (RuntimeException e) { failure=new IOException(e); }
          finally { try { http.disconnect(); } catch (RuntimeException e) { failure=new IOException(e); } }
    }
    boolean writerAlive() { return writer.isAlive(); }
    boolean writerOpen() { return file.isOpen(); }
    public void close() throws IOException {
        closing=true;
        boolean interrupted=false;
        for (;;) {
            try { writer.join(); break; } catch (InterruptedException e) { interrupted=true; }
        }
        if(interrupted) { Thread.currentThread().interrupt(); throw new IOException("join interrupted"); }
    }
    PrivateCheckpoint.Receipt stopped(PrivateCheckpoint.Asset asset) throws IOException {
        close();
        if(failure!=null) throw failure;
        PrivateCheckpoint.require(!writerAlive() && !writerOpen(),"WRITER_OPEN");
        return PrivateCheckpoint.paused(asset,stage,originalKey,count,tag);
    }
    PrivateCheckpoint.Receipt pause(Path dir, PrivateCheckpoint.Asset asset) throws IOException {
        var r=stopped(asset);
        PrivateCheckpoint.publish(dir,r);
        PrivateCheckpoint.require(r.equals(PrivateCheckpoint.read(dir,asset)),"ACK_READBACK");
        return r;
    }
}
