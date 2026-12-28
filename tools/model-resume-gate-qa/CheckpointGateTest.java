import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.*;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;

// Standalone JDK 17+ test entry point; nothing here is packaged in the APK.
public final class CheckpointGateTest {
    static final int OFFSET = 8193, TOTAL = 24607;
    static final String TAG = "\"qa-version-A\"";
    static final String HASH = "6f9073902d18081233fe8745c5bb0ae12411ab08988e79dbdd74a4913ed49e1b";
    static final byte[] ORIGINAL = new byte[TOTAL];
    static { for (int i=0; i<TOTAL; i++) ORIGINAL[i] = (byte)(73*i + 17*(i/4) + i/32 + 91); }

    enum Reply {
        MATCH, MATCH_CHUNKED, STALE, STALE_HEADERS_ONLY, WEAK, MISSING_TAG, TWO_TAGS,
        BAD_RANGE, BAD_START, BAD_END, BAD_TOTAL, TWO_RANGES, RANGE_OVERFLOW,
        FULL_200, UNSATISFIED_416, PRECONDITION_412, REDIRECT, GZIP, MULTIPART,
        DECLARED_SHORT, SHORT_STREAM, EXTRA_STREAM, WRONG_BYTES
    }
    record Request(String method, String path, List<String> range, List<String> condition, List<String> encoding) {}
    static final Request EXPECTED = new Request("GET", "/model", List.of("bytes=8193-24606"), List.of(TAG), List.of("identity"));

    // The origin returns its current ETag even when it deliberately ignores a stale If-Match.
    static final class Origin implements AutoCloseable {
        final HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        final List<Request> requests = new CopyOnWriteArrayList<>();
        final CountDownLatch clientReturned = new CountDownLatch(1);
        Origin(Reply reply) throws IOException {
            server.createContext("/", x -> serve(x, reply));
            server.start();
        }
        URI uri() { return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/model"); }
        void serve(HttpExchange x, Reply reply) throws IOException {
            try (x) {
                Headers in = x.getRequestHeaders(), h = x.getResponseHeaders();
                requests.add(new Request(x.getRequestMethod(), x.getRequestURI().getPath(),
                    in.getOrDefault("Range", List.of()), in.getOrDefault("If-Match", List.of()),
                    in.getOrDefault("Accept-Encoding", List.of())));
                byte[] body = Arrays.copyOfRange(ORIGINAL, OFFSET, TOTAL);
                String range = "bytes 8193-24606/24607";
                int status = 206;
                boolean chunked = false;
                h.set("ETag", TAG);
                switch (reply) {
                    case MATCH -> h.set("Content-Encoding", "identity");
                    case MATCH_CHUNKED -> chunked = true; // no Content-Encoding or Content-Length
                    case STALE, STALE_HEADERS_ONLY -> h.set("ETag", "\"qa-version-B\"");
                    case WEAK -> h.set("ETag", "W/" + TAG);
                    case MISSING_TAG -> h.remove("ETag");
                    case TWO_TAGS -> h.add("ETag", "\"qa-version-B\"");
                    case BAD_RANGE -> range = "bytes 8193-24606/*";
                    case BAD_START -> range = "bytes 8192-24606/24607";
                    case BAD_END -> range = "bytes 8193-24605/24607";
                    case BAD_TOTAL -> range = "bytes 8193-24606/24608";
                    case TWO_RANGES -> h.add("Content-Range", "bytes 0-3/24607");
                    case RANGE_OVERFLOW -> range = "bytes 8193-24606/9223372036854775808";
                    case FULL_200 -> { status = 200; range = null; body = ORIGINAL; }
                    case UNSATISFIED_416 -> { status = 416; range = "bytes */24607"; }
                    case PRECONDITION_412 -> { status = 412; range = null; }
                    case REDIRECT -> { status = 302; h.set("Location", "/not-approved"); }
                    case GZIP -> h.set("Content-Encoding", "gzip");
                    case MULTIPART -> h.set("Content-Type", "multipart/byteranges; boundary=qa");
                    case DECLARED_SHORT -> body = Arrays.copyOf(body, body.length-1);
                    case SHORT_STREAM -> { body = Arrays.copyOf(body, body.length-1); chunked = true; }
                    case EXTRA_STREAM -> { body = Arrays.copyOf(body, body.length+1); chunked = true; }
                    case WRONG_BYTES -> body[body.length-1] ^= 1;
                }
                if (range != null) h.add("Content-Range", range);
                x.sendResponseHeaders(status, chunked ? 0 : body.length);
                if (reply == Reply.STALE_HEADERS_ONLY) {
                    // The client must reject the headers while the response has supplied no body bytes.
                    try { clientReturned.await(10, TimeUnit.SECONDS); }
                    catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                    return;
                }
                x.getResponseBody().write(body);
            }
        }
        public void close() { clientReturned.countDown(); server.stop(0); }
    }

    static void attempt(Reply reply, String savedTag, int savedBytes, CheckpointGate.Reason expected, boolean wire) throws Exception {
        Path dir = Files.createTempDirectory("studio-gate-");
        Path prefix = dir.resolve("checkpoint.part");
        byte[] saved = Arrays.copyOf(ORIGINAL, savedBytes);
        try (Origin origin = new Origin(reply)) {
            Files.write(prefix, saved);
            Files.setLastModifiedTime(prefix, FileTime.fromMillis(1600000000000L));
            BasicFileAttributes before = Files.readAttributes(prefix, BasicFileAttributes.class);
            CheckpointGate.Reason refused = null;
            try { CheckpointGate.resume(origin.uri(), prefix, OFFSET, TOTAL, savedTag, HexFormat.of().parseHex(HASH)); }
            catch (CheckpointGate.Refused r) { refused = r.reason; }
            finally { origin.clientReturned.countDown(); }
            check(refused == expected, "expected " + expected + ", got " + refused + "; staged bytes=" + Files.size(prefix));
            check(origin.requests.equals(wire ? List.of(EXPECTED) : List.of()), "unexpected wire requests: " + origin.requests);
            if (expected == null) {
                byte[] result = Files.readAllBytes(prefix); // tiny fixture only; client uses a fixed buffer
                check(Arrays.equals(ORIGINAL, result), "resumed bytes differ from original");
                check(HASH.equals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(result))), "final SHA differs");
            } else {
                check(Arrays.equals(saved, Files.readAllBytes(prefix)), "checkpoint contents changed on rejection");
                BasicFileAttributes after = Files.readAttributes(prefix, BasicFileAttributes.class);
                check(Objects.equals(before.fileKey(), after.fileKey()) && before.lastModifiedTime().equals(after.lastModifiedTime()),
                      "checkpoint was replaced or rewritten on rejection");
            }
            try (var names = Files.list(dir)) { check(names.toList().equals(List.of(prefix)), "unowned candidate remains"); }
            if (reply == Reply.MATCH && wire) {
                System.out.printf("Verified %s: %d -> %d bytes; SHA-256 %s%n", origin.requests.get(0).range(), before.size(), Files.size(prefix), HASH);
            } else if (reply == Reply.STALE || reply == Reply.STALE_HEADERS_ONLY) {
                System.out.printf("%s: %s; acknowledged %d -> %d bytes, inode/mtime unchanged%n", reply, refused, before.size(), Files.size(prefix));
            }
        } finally {
            try (var files = Files.list(dir)) { for (Path item : files.toList()) Files.delete(item); }
            Files.delete(dir);
        }
    }

    interface Case { void run() throws Exception; }
    static int total, failed;
    static void check(boolean value, String message) { if (!value) throw new AssertionError(message); }
    static void test(String name, Case c) {
        total++;
        try { c.run(); System.out.println("PASS " + name); }
        catch (Exception | AssertionError e) { failed++; System.out.println("FAIL " + name + ": " + e); }
    }
    static void reply(Reply r, CheckpointGate.Reason expected) {
        test(r.name(), () -> attempt(r, TAG, OFFSET, expected, true));
    }
    public static void main(String[] args) {
        reply(Reply.MATCH, null);
        reply(Reply.MATCH_CHUNKED, null);
        for (Reply r : List.of(Reply.STALE, Reply.STALE_HEADERS_ONLY, Reply.WEAK, Reply.MISSING_TAG, Reply.TWO_TAGS))
            reply(r, CheckpointGate.Reason.VALIDATOR);
        for (Reply r : List.of(Reply.BAD_RANGE, Reply.BAD_START, Reply.BAD_END, Reply.BAD_TOTAL, Reply.TWO_RANGES, Reply.RANGE_OVERFLOW))
            reply(r, CheckpointGate.Reason.RANGE);
        for (Reply r : List.of(Reply.FULL_200, Reply.UNSATISFIED_416, Reply.PRECONDITION_412, Reply.REDIRECT))
            reply(r, CheckpointGate.Reason.STATUS);
        reply(Reply.GZIP, CheckpointGate.Reason.ENCODING);
        reply(Reply.MULTIPART, CheckpointGate.Reason.RANGE);
        reply(Reply.DECLARED_SHORT, CheckpointGate.Reason.LENGTH);
        reply(Reply.SHORT_STREAM, CheckpointGate.Reason.LENGTH);
        reply(Reply.EXTRA_STREAM, CheckpointGate.Reason.LENGTH);
        reply(Reply.WRONG_BYTES, CheckpointGate.Reason.PIN);
        test("weak saved validator sends no GET", () -> attempt(Reply.MATCH, "W/"+TAG, OFFSET, CheckpointGate.Reason.CHECKPOINT, false));
        test("missing saved validator sends no GET", () -> attempt(Reply.MATCH, null, OFFSET, CheckpointGate.Reason.CHECKPOINT, false));
        test("stage shorter than acknowledged sends no GET", () -> attempt(Reply.MATCH, TAG, OFFSET-1, CheckpointGate.Reason.CHECKPOINT, false));
        test("stage longer than acknowledged sends no GET", () -> attempt(Reply.MATCH, TAG, OFFSET+1, CheckpointGate.Reason.CHECKPOINT, false));
        test("64-bit range above signed Int", () -> check(CheckpointGate.rangeMatches("bytes 2147483648-3094623690/3094623691", 2147483648L, 3094623691L), "valid high offset rejected"));
        test("last valid signed Long total", () -> check(CheckpointGate.rangeMatches("bytes 9223372036854775806-9223372036854775806/9223372036854775807", Long.MAX_VALUE-1, Long.MAX_VALUE), "valid last byte rejected"));
        System.out.println((total-failed) + "/" + total + " passed; " + failed + " failed");
        if (failed != 0) throw new AssertionError("checkpoint suite failed");
    }
}
