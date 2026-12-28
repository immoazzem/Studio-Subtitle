import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

// Host-only command surface: an explicit capture or resume may use HTTP. Opening/inspecting never does.
public final class PauseProbe {
    private static String inspect(Path dir, PrivateCheckpoint.Asset asset) throws IOException {
        try (var lease = new PrivateCheckpoint.Lease(dir)) { return PrivateCheckpoint.read(dir, asset).status(); }
    }
    private static void run(String[] args) throws IOException {
        PrivateCheckpoint.require(args.length == 5, "ARGUMENTS");
        String op = args[0];
        Path dir = Path.of(args[1]);
        var asset = PrivateCheckpoint.Asset.parse(args[2], args[3], args[4]);
        if (op.equals("inspect")) { System.out.println(inspect(dir, asset)); return; }
        if (op.equals("resume")) {
            PrivateCheckpoint.Receipt done;
            try (var lease = new PrivateCheckpoint.Lease(dir)) { done = PrivateCheckpoint.resume(dir, asset); }
            System.out.println(done.status());
            return;
        }
        PrivateCheckpoint.require(op.equals("capture"), "ARGUMENTS");
        var input = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.US_ASCII));
        PrivateCheckpoint.Receipt ack;
        try (var lease = new PrivateCheckpoint.Lease(dir);
             var live = LiveCapture.start(dir, asset, n -> System.out.println("STAGED " + n))) {
            PrivateCheckpoint.require("PAUSE".equals(input.readLine()), "NO_PAUSE_COMMAND");
            ack = live.pause(dir, asset);
        }
        // Acknowledge only after the writer ended and the on-disk receipt and directory were synced.
        System.out.println(ack.status());
        String cmd;
        while ((cmd = input.readLine()) != null) {
            if (cmd.equals("QUIT")) return;
            PrivateCheckpoint.require(cmd.equals("STATUS"), "ARGUMENTS");
            System.out.println(inspect(dir, asset));
        }
    }
    public static void main(String[] args) {
        try { run(args); }
        catch (PrivateCheckpoint.Refused | CheckpointGate.Refused e) {
            System.out.println("REFUSED " + e.getMessage()); System.exit(2);
        } catch (IOException e) { System.out.println("REFUSED CHECKPOINT_IO"); System.exit(2); }
    }
}
