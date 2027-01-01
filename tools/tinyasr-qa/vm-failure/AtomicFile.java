package android.util;
import java.io.*;
import java.nio.file.*;
// Host adapter for the four Android AtomicFile operations used by StudioStore.
// Per-file staging on a real filesystem; does not model Android crash recovery.
public final class AtomicFile {
  private final File base, stage;
  public AtomicFile(File f) { base=f; stage=new File(f.getPath()+".host-stage"); }
  public FileOutputStream startWrite() throws IOException { return new FileOutputStream(stage); }
  public void finishWrite(FileOutputStream out) throws IOException {
    out.close(); Files.move(stage.toPath(),base.toPath(),StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);
  }
  public void failWrite(FileOutputStream out) throws IOException { out.close(); Files.deleteIfExists(stage.toPath()); }
  public byte[] readFully() throws IOException { try(FileInputStream in=new FileInputStream(base)){return in.readAllBytes();} }
}
