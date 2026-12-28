import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.function.LongConsumer;

// Acquires the first real HTTP body. Cancellation closes the subscriber stream, not the network adapter.
// A single writer handles this private file; the caller holds the process lease for its whole lifetime.
final class LiveCapture implements AutoCloseable {
    final Path stage;
    final String tag, originalKey;
    private final InputStream body;
    private final FileChannel file;
    private final Thread writer;
    private volatile boolean closing;
    private volatile IOException failure;
    private long count;  // read after join

    private LiveCapture(Path stage, InputStream body, String tag, long limit, LongConsumer progress) throws IOException {
        this.stage = stage; this.body = body; this.tag = tag; this.originalKey = PrivateCheckpoint.key(stage);
        this.file = FileChannel.open(stage, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
        this.writer = new Thread(() -> writeBody(limit, progress), "owned-prefix-writer");
        writer.start();
    }
    static LiveCapture start(Path dir, PrivateCheckpoint.Asset asset, LongConsumer progress) throws IOException {
        PrivateCheckpoint.requireNew(dir, asset);
        HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER)
            .proxy(new ProxySelector() {
                @Override public List<Proxy> select(URI uri) { return List.of(Proxy.NO_PROXY); }
                @Override public void connectFailed(URI uri, SocketAddress addr, IOException error) {}
            }).build();
        HttpRequest get = HttpRequest.newBuilder(asset.source()).timeout(Duration.ofSeconds(8))
            .header("Accept-Encoding", "identity").GET().build();
        HttpResponse<InputStream> response;
        try { response = http.send(get, HttpResponse.BodyHandlers.ofInputStream()); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException(e); }
        var h = response.headers();
        InputStream body = response.body();
        boolean handedOff = false;
        try {
            var tags = h.allValues("ETag");
            var encoding = h.allValues("Content-Encoding");
            // Deliberately limited: only a single fixed-length, identity 200 can create this first receipt.
            PrivateCheckpoint.require(response.statusCode() == 200 && tags.size() == 1
                    && PrivateCheckpoint.strong(tags.get(0)) && tags.get(0).length() <= 512
                    && h.allValues("Content-Length").equals(List.of(Long.toString(asset.total())))
                    && h.allValues("Content-Range").isEmpty() && h.allValues("Transfer-Encoding").isEmpty()
                    && (encoding.isEmpty() || (encoding.size() == 1 && encoding.get(0).equalsIgnoreCase("identity")))
                    && h.allValues("Content-Type").stream().noneMatch(s -> s.toLowerCase(Locale.ROOT).startsWith("multipart/")),
                    "INITIAL_HEADERS");
            Path stage = Files.createFile(dir.resolve(UUID.randomUUID() + ".part"), PrivateCheckpoint.PRIVATE);
            var live = new LiveCapture(stage, body, tags.get(0), asset.total(), progress);
            handedOff = true;
            return live;
        } finally {
            if (!handedOff) body.close();
        }
    }
    private void writeBody(long limit, LongConsumer progress) {
        try (file; body) {
            byte[] buf = new byte[8192];
            while (!closing) {
                int n;
                try { n = body.read(buf); }
                catch (IOException e) { if (closing) break; throw e; }
                if (closing) break;   // queued transport bytes not yet written are not acknowledged
                PrivateCheckpoint.require(n > 0 && n <= limit-count, "INTERRUPTED");
                var block = ByteBuffer.wrap(buf, 0, n);
                while (block.hasRemaining()) file.write(block);
                count += n;
                progress.accept(count);
                if (count == limit) throw new PrivateCheckpoint.Refused("NOT_PARTIAL");
            }
            file.force(true);  // file data and its metadata before closing, then receipt/dir sync on owner thread
        } catch (IOException e) { failure = e; }
    }
    @Override public void close() throws IOException {
        closing = true;
        // Closing the JDK response InputStream unblocks the reader even when no further body arrives.
        // Always join before releasing the lease, including exceptional close paths.
        boolean interrupted = false;
        try { body.close(); }
        finally {
            for (;;) {
                try { writer.join(); break; }
                catch (InterruptedException e) { interrupted = true; }
            }
            if (interrupted) { Thread.currentThread().interrupt(); throw new IOException("join interrupted"); }
        }
    }
    PrivateCheckpoint.Receipt pause(Path dir, PrivateCheckpoint.Asset asset) throws IOException {
        close();
        if (failure != null) throw failure;
        var receipt = PrivateCheckpoint.paused(asset, stage, originalKey, count, tag);
        PrivateCheckpoint.publish(dir, receipt);
        return receipt;
    }
}
