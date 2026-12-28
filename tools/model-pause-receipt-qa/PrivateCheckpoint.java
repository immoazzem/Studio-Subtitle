import java.io.*;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.channels.*;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.security.*;
import java.util.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.*;

// Linux host proof. One caller-owned, owner-only directory per asset. No APK code uses this.
final class PrivateCheckpoint {
    static final class Refused extends IOException {
        Refused(String reason) { super(reason); }
    }
    static final FileAttribute<?> PRIVATE = PosixFilePermissions.asFileAttribute(
        PosixFilePermissions.fromString("rw-------"));
    static final String STAGE = "[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}\\.part";
    static final String HASH = "[0-9a-f]{64}";
    static boolean strong(String tag) { return tag != null && tag.matches("\"[!#-~\\x80-\\xff]*\""); }
    static void require(boolean ok, String why) throws Refused { if (!ok) throw new Refused(why); }
    static MessageDigest sha() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
    static String hash(Path file) throws IOException {
        MessageDigest digest = sha();
        try (var in = Files.newInputStream(file, NOFOLLOW_LINKS)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) digest.update(buf, 0, n);
        }
        return HexFormat.of().formatHex(digest.digest());
    }
    static boolean privateMode(Path p) throws IOException {
        return Files.getPosixFilePermissions(p, NOFOLLOW_LINKS).stream()
            .noneMatch(v -> v.name().startsWith("GROUP_") || v.name().startsWith("OTHERS_"));
    }
    record Asset(URI source, long total, String pin) {
        static Asset parse(String url, String count, String pin) throws IOException {
            try {
                URI uri = URI.create(url);
                int port = uri.getPort();
                long total = Long.parseLong(count);
                // Exact permanent diagnostic identity. No proxy, redirects, credentials, DNS or signed URLs.
                require(port > 0 && port <= 65535 && url.equals("http://127.0.0.1:" + port + "/model")
                    && total > 1 && pin.matches(HASH), "CATALOG");
                return new Asset(uri, total, pin);
            } catch (IllegalArgumentException bad) { throw new Refused("CATALOG"); }
        }
    }
    enum Phase { PAUSED, VERIFIED }
    record Receipt(Phase phase, Asset asset, String name, String key, long offset, String tag, String prefix) {
        String status() { return phase + " " + offset; }
    }
    static String key(Path stage) throws IOException {
        var key = Files.readAttributes(stage, BasicFileAttributes.class, NOFOLLOW_LINKS).fileKey();
        require(key != null, "INVALID");  // no identity fallback on an unsupported file system
        return key.toString();
    }
    static Receipt paused(Asset asset, Path stage, String originalKey, long count, String tag) throws IOException {
        require(Files.isRegularFile(stage, NOFOLLOW_LINKS) && privateMode(stage)
                && originalKey.equals(key(stage)) && Files.size(stage) == count
                && count > 0 && count < asset.total && strong(tag), "INVALID");
        return new Receipt(Phase.PAUSED, asset, stage.getFileName().toString(), originalKey, count, tag, hash(stage));
    }

    static final class Lease implements AutoCloseable {
        final FileChannel channel;
        final FileLock lock;
        Lease(Path dir) throws IOException {
            require(Files.isDirectory(dir, NOFOLLOW_LINKS) && privateMode(dir), "PRIVATE_DIRECTORY");
            // Never truncate, replace or unlink this inode: a second lock file is a second writer.
            channel = FileChannel.open(dir.resolve("writer.lock"), Set.of(CREATE, WRITE, NOFOLLOW_LINKS), PRIVATE);
            try {
                try { lock = channel.tryLock(); }
                catch (OverlappingFileLockException busy) { throw new Refused("BUSY"); }
                require(lock != null, "BUSY");
            } catch (IOException | RuntimeException e) { channel.close(); throw e; }
        }
        @Override public void close() throws IOException { channel.close(); }
    }

    // Envelope checksum detects accidental damage; not an authenticity mechanism against the directory owner.
    // Bound before decoding. Persist a stage basename, never an arbitrary path from disk.
    private static byte[] encode(Receipt r) throws IOException {
        var buf = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(buf)) {
            out.writeInt(1); out.writeUTF(r.phase.name()); out.writeUTF(r.asset.source.toASCIIString());
            out.writeLong(r.asset.total); out.writeUTF(r.asset.pin); out.writeUTF(r.name); out.writeUTF(r.key);
            out.writeLong(r.offset); out.writeUTF(r.tag); out.writeUTF(r.prefix);
        }
        byte[] payload = buf.toByteArray();
        require(payload.length <= 4096-32, "INVALID");
        buf.write(sha().digest(payload));
        return buf.toByteArray();
    }
    private static Receipt decode(Path receipt, Asset expected) throws IOException {
        require(Files.isRegularFile(receipt, NOFOLLOW_LINKS) && privateMode(receipt), "INVALID");
        byte[] bytes;
        try (InputStream in = Files.newInputStream(receipt, NOFOLLOW_LINKS)) { bytes = in.readNBytes(4097); }
        require(bytes.length > 32 && bytes.length <= 4096, "INVALID");
        int len = bytes.length-32;
        var digest = sha();
        digest.update(bytes, 0, len);
        require(MessageDigest.isEqual(digest.digest(), Arrays.copyOfRange(bytes, len, bytes.length)), "INVALID");
        try (var in = new DataInputStream(new ByteArrayInputStream(bytes, 0, len))) {
            require(in.readInt() == 1, "INVALID");
            Phase phase = Phase.valueOf(in.readUTF());
            String source = in.readUTF();
            long total = in.readLong();
            String pin = in.readUTF(), name = in.readUTF(), key = in.readUTF();
            long offset = in.readLong();
            String tag = in.readUTF(), prefix = in.readUTF();
            require(in.available() == 0 && name.matches(STAGE) && !key.isEmpty() && strong(tag)
                    && prefix.matches(HASH)
                    && (phase == Phase.PAUSED ? offset > 0 && offset < total : offset == total && prefix.equals(pin)),
                    "INVALID");
            require(source.equals(expected.source.toASCIIString()) && total == expected.total && pin.equals(expected.pin),
                    "IDENTITY");
            return new Receipt(phase, expected, name, key, offset, tag, prefix);
        } catch (EOFException | UTFDataFormatException | IllegalArgumentException bad) { throw new Refused("INVALID"); }
    }
    static Receipt read(Path dir, Asset asset) throws IOException {
        Path file = dir.resolve("receipt");
        if (!Files.exists(file, NOFOLLOW_LINKS)) {
            try (var items = Files.list(dir)) {
                require(items.allMatch(p -> p.getFileName().toString().equals("writer.lock")), "INTERRUPTED");
            }
            throw new Refused("EMPTY");
        }
        Receipt r = decode(file, asset);
        Path stage = dir.resolve(r.name);
        require(Files.isRegularFile(stage, NOFOLLOW_LINKS) && privateMode(stage) && key(stage).equals(r.key)
                && Files.size(stage) == r.offset && hash(stage).equals(r.prefix), "INVALID");
        return r;
    }
    static void requireNew(Path dir, Asset asset) throws IOException {
        try { read(dir, asset); }
        catch (Refused r) { if ("EMPTY".equals(r.getMessage())) return; throw r; }
        throw new Refused("EXISTS");
    }
    static void publish(Path dir, Receipt receipt) throws IOException {
        Path tmp = Files.createTempFile(dir, "receipt-", ".tmp", PRIVATE);
        try {
            ByteBuffer data = ByteBuffer.wrap(encode(receipt));
            try (FileChannel out = FileChannel.open(tmp, WRITE, NOFOLLOW_LINKS)) {
                while (data.hasRemaining()) out.write(data);
                out.force(true);
            }
            Files.move(tmp, dir.resolve("receipt"), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            // Linux local filesystem only. No non-atomic fallback and no power-loss claim.
            try (FileChannel directory = FileChannel.open(dir, READ)) { directory.force(true); }
        } finally { Files.deleteIfExists(tmp); }
    }
    static Receipt resume(Path dir, Asset asset) throws IOException {
        Receipt r = read(dir, asset);
        require(r.phase == Phase.PAUSED, "ALREADY_COMPLETE");
        Path stage = dir.resolve(r.name);
        // Existing strict byte/range/pin gate. It preserves the old prefix and receipt on rejected responses.
        CheckpointGate.resume(asset.source, stage, r.offset, asset.total, r.tag, HexFormat.of().parseHex(asset.pin));
        try (FileChannel file = FileChannel.open(stage, WRITE, NOFOLLOW_LINKS)) { file.force(true); }
        Receipt done = new Receipt(Phase.VERIFIED, asset, r.name, key(stage), asset.total, r.tag, asset.pin);
        publish(dir, done);
        return done;
    }
}
