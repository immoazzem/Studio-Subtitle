package android.util;
import java.io.*;
import java.nio.file.*;
// Host adapter for the four Android AtomicFile operations used by StudioStore.
// Per-file staging on a real filesystem; does not model Android crash recovery.
public final class AtomicFile {
  private final File base, stage;
  public AtomicFile(File f) { base=f; stage=new File(f.getPath()+".host-stage"); }
  public FileOutputStream startWrite() throws IOException { String env=System.getenv("TRACK_GATE_ROOT");
    if (env!=null) {
      Path root=Path.of(env);
      if (Files.exists(root.resolve("armed")) && base.toPath().equals(root.resolve("files/studio/projects/subject.raw-ja.srt"))) {
        Path pid=Files.writeString(root.resolve("ack.tmp"),Long.toString(ProcessHandle.current().pid()));
        Files.move(pid,root.resolve("ack"),StandardCopyOption.ATOMIC_MOVE);
        // Block before opening the raw stage. No replacement bytes can be written here.
        try { Thread.sleep(110_000); } catch(InterruptedException ex){throw new IOException(ex);}
        throw new IOException("parent did not kill blocked process");
      }
    }
    return new FileOutputStream(stage); }
  public void finishWrite(FileOutputStream out) throws IOException {
    out.close(); Files.move(stage.toPath(),base.toPath(),StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);
  }
  public void failWrite(FileOutputStream out) throws IOException { out.close(); Files.deleteIfExists(stage.toPath()); }
  public byte[] readFully() throws IOException { try(FileInputStream in=new FileInputStream(base)){return in.readAllBytes();} }
}
