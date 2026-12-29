import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.regex.*;

// Host-only proof. The harness exclusively owns its private directory; no live Android row is touched.
final class CheckpointGate {
    enum Reason { CHECKPOINT, STATUS, VALIDATOR, RANGE, ENCODING, LENGTH, PIN }
    static final class Refused extends IOException {
        final Reason reason;
        Refused(Reason reason) { super(reason.name()); this.reason = reason; }
    }
    private static final Pattern STRONG = Pattern.compile("\"[!#-~\\x80-\\xff]*\"");
    private static final Pattern RANGE = Pattern.compile("bytes ([0-9]+)-([0-9]+)/([0-9]+)");
    private static final Pattern DECIMAL = Pattern.compile("[0-9]+");

    static boolean rangeMatches(String value, long offset, long total) {
        if (value == null || offset < 0 || offset >= total) return false;
        Matcher m = RANGE.matcher(value);
        if (!m.matches()) return false;
        try {
            return Long.parseLong(m.group(1)) == offset && Long.parseLong(m.group(2)) == total-1
                && Long.parseLong(m.group(3)) == total;
        } catch (NumberFormatException overflow) { return false; }
    }
    private static String single(HttpURLConnection c, String name, Reason reason) throws Refused {
        String value = null;
        for (var h : c.getHeaderFields().entrySet()) {
            if (!name.equalsIgnoreCase(h.getKey())) continue;
            if (value != null || h.getValue().size() != 1) throw new Refused(reason);
            value = h.getValue().get(0);
        }
        return value;
    }
    private static void checkHeaders(HttpURLConnection c, long offset, long total, String savedTag) throws IOException {
        if (c.getResponseCode() != 206) throw new Refused(Reason.STATUS);
        if (!savedTag.equals(single(c, "ETag", Reason.VALIDATOR))) throw new Refused(Reason.VALIDATOR);
        String encoding = single(c, "Content-Encoding", Reason.ENCODING);
        if (encoding != null && !"identity".equalsIgnoreCase(encoding)) throw new Refused(Reason.ENCODING);
        String type = single(c, "Content-Type", Reason.RANGE);
        if (type != null && type.toLowerCase(Locale.ROOT).startsWith("multipart/")) throw new Refused(Reason.RANGE);
        if (!rangeMatches(single(c, "Content-Range", Reason.RANGE), offset, total)) throw new Refused(Reason.RANGE);
        String length = single(c, "Content-Length", Reason.LENGTH);
        String transfer = single(c, "Transfer-Encoding", Reason.LENGTH);
        if (transfer != null && (length != null || !"chunked".equalsIgnoreCase(transfer))) throw new Refused(Reason.LENGTH);
        if (length != null) {
            try {
                if (!DECIMAL.matcher(length).matches() || Long.parseLong(length) != total-offset) throw new Refused(Reason.LENGTH);
            } catch (NumberFormatException overflow) { throw new Refused(Reason.LENGTH); }
        }
    }
    private static void copyExactly(InputStream in, OutputStream out, long left, byte[] buffer, Reason reason) throws IOException {
        while (left > 0) {
            int n = in.read(buffer, 0, (int)Math.min(left, buffer.length));
            if (n <= 0) throw new Refused(reason);
            out.write(buffer, 0, n);
            left -= n;
        }
        if (in.read() != -1) throw new Refused(reason);
    }
    static void resume(URI source, Path stage, long offset, long total, String savedTag, byte[] pin) throws IOException {
        resumeInto(source,stage,offset,total,savedTag,pin,null);
    }
    static void resumeInto(URI source,Path stage,long offset,long total,String savedTag,byte[] pin,Path ownedCandidate) throws IOException {
        if(ownedCandidate!=null && (!stage.getParent().equals(ownedCandidate.getParent()) || !Files.isRegularFile(ownedCandidate,LinkOption.NOFOLLOW_LINKS) || Files.isSameFile(stage,ownedCandidate) || Files.size(ownedCandidate)!=0)) throw new Refused(Reason.CHECKPOINT);
        // Only a fixed, literal loopback host. This diagnostic will not contact a model origin or follow redirects.
        if (!"http".equals(source.getScheme()) || !"127.0.0.1".equals(source.getHost())
                || source.getPort() <= 0 || source.getUserInfo() != null) throw new Refused(Reason.CHECKPOINT);
        if (offset <= 0 || offset >= total || savedTag == null || !STRONG.matcher(savedTag).matches()
                || pin == null || pin.length != 32 || !Files.isRegularFile(stage, LinkOption.NOFOLLOW_LINKS)
                || Files.size(stage) != offset) throw new Refused(Reason.CHECKPOINT);
        HttpURLConnection c = (HttpURLConnection) source.toURL().openConnection(Proxy.NO_PROXY);
        try {
            c.setInstanceFollowRedirects(false);
            c.setUseCaches(false);
            c.setConnectTimeout(3000);
            c.setReadTimeout(3000);
            c.setRequestProperty("Range", "bytes=" + offset + "-" + (total-1));
            c.setRequestProperty("If-Match", savedTag);
            c.setRequestProperty("Accept-Encoding", "identity");
            checkHeaders(c, offset, total, savedTag);

            // Do not write the acknowledged file on a late short/extra read, bad pin or I/O failure.
            // A private same-directory candidate duplicates the prefix on disk, not in RAM.
            Path candidate = ownedCandidate!=null ? ownedCandidate : Files.createTempFile(stage.toAbsolutePath().getParent(), "resume-", ".candidate");
            try {
                MessageDigest sha;
                try { sha = MessageDigest.getInstance("SHA-256"); }
                catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
                byte[] buffer = new byte[8192];
                try (OutputStream out = new DigestOutputStream(Files.newOutputStream(candidate,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS), sha)) {
                    try (InputStream prefix = Files.newInputStream(stage, LinkOption.NOFOLLOW_LINKS)) {
                        copyExactly(prefix, out, offset, buffer, Reason.CHECKPOINT);
                    }
                    try (InputStream body = c.getInputStream()) { copyExactly(body, out, total-offset, buffer, Reason.LENGTH); }
                }
                if (!MessageDigest.isEqual(sha.digest(), pin)) throw new Refused(Reason.PIN);
                if(ownedCandidate==null) Files.move(candidate, stage, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } finally { if(ownedCandidate==null)Files.deleteIfExists(candidate); }
        } finally { c.disconnect(); }
    }
}
