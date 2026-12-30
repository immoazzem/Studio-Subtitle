package com.studiosubtitle;

import android.os.Process;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.UUID;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Disposable fixture only. Caller cannot supply a path, pin, stream or terminal bytes.
 * Lock order is exact transfer-generation writer, then rolling-bank reader/writer.
 * The original marker/SQL are never removed or adopted; the diagnostic decision is separate. Ordinary product downloads do not use this. */
final class QaSqlTerminal implements Closeable, RollingBanks.Terminal, RollingBanks.Evidence {
    private final BoundModelJob locked;
    private final UUID generation;
    private final BoundModelJob.Spec spec;
    private final Path db,marker;
    private final String dbStable,dbChange,ownerStable,ownerChange;
    private final String witness,key;
    private boolean closed;
    private final boolean owns;
    private static void need(boolean ok,String why)throws IOException{RollingBanks.require(ok,why);}
    private static byte[] ascii(String s){return s.getBytes(StandardCharsets.US_ASCII);}
    private static final class Read {
        final byte[] data;final String witness;
        Read(byte[] data,String witness){this.data=data;this.witness=witness;}
    }
    QaSqlTerminal(Path root,UUID selected)throws IOException{
        this(root,selected,new ExclusiveTransferSlot(root).open(selected,OwnedFixtureWorker.SPEC),true);
    }
    /** Borrow only the exact already-held generation, under the caller's admission mutex.
     * Never reacquire admission or open a second writer descriptor over the same inode. */
    QaSqlTerminal(Path root,UUID selected,BoundModelJob job,boolean owns)throws IOException{
        generation=selected;spec=OwnedFixtureWorker.SPEC;
        this.locked=job;this.owns=owns;
        db=locked.dir.resolve(OwnedFixtureChunks.NAME);marker=root.resolve("studio-model-owner-v1");
        try{
            need(job.dir.equals(BoundModelJob.location(root,generation)) && job.spec==spec &&
                 spec.total==24607 && spec.name.equals("whisperseg-ja-asmr.onnx"),"wrong fixed generation or model");
            dbStable=QualifiedCreation.stable(db);dbChange=change(db);
            ownerStable=QualifiedCreation.stable(marker);ownerChange=change(marker);
            Read read=read();
            witness=read.witness;key=RollingBanks.digest(ascii(witness));
        }catch(IOException|RuntimeException|Error ex){try{close();}catch(IOException suppressed){ex.addSuppressed(suppressed);}throw ex;}
    }
    public String stable(Path path)throws IOException{ return QualifiedCreation.stable(path); }
    public String change(Path path)throws IOException{
        try{
            StructStat v=Os.lstat(path.toString());
            need(v.st_uid==Process.myUid() && OsConstants.S_ISREG(v.st_mode) && v.st_nlink==1,"not a private single-link regular file");
            return v.st_dev+" "+v.st_ino+" "+v.st_ctim.tv_sec+" "+v.st_ctim.tv_nsec;
        }catch(ErrnoException e){throw new IOException("fixture identity unavailable",e);}
    }
    private void check()throws IOException{
        need(!closed && dbStable.equals(stable(db)) && dbChange.equals(change(db)) &&
             ownerStable.equals(stable(marker)) && ownerChange.equals(change(marker)),"terminal or owner identity changed");
        byte[] expected=ascii("STUDIO_MODEL_OWNER 2\n"+spec.identity(generation)+"\n");
        try(InputStream in=Files.newInputStream(marker,NOFOLLOW_LINKS)){
            byte[] got=new byte[expected.length];int pos=0;
            while(pos<got.length){int n=in.read(got,pos,got.length-pos);need(n>0,"short owner");pos+=n;}
            need(in.read()==-1 && Arrays.equals(expected,got),"not the selected exact transfer owner");
        }
    }
    private Read read()throws IOException{
        check();
        ByteArrayOutputStream bytes=new ByteArrayOutputStream((int)spec.total);
        // Checked SQL rows are the sole source. copyTerminal validates their order, roles,
        // original-prefix digest and final pin with the receipt in the SAME transaction.
        OwnedFixtureChunks.Receipt r=OwnedFixtureChunks.copyTerminal(locked,generation,spec,bytes);
        byte[] payload=bytes.toByteArray();
        need(r.count==spec.total && r.original==8193 && r.original<r.count && payload.length==spec.total &&
             BoundModelJob.digest(payload).equals(spec.pin) && r.originalSum.equals(BoundModelJob.digest(Arrays.copyOf(payload,(int)r.original))) &&
             OwnedFixtureHeaders.TAG.equals(r.tag),"source is not the qualified resumed HTTP terminal");
        String origin="QA-HTTP-SQL-NATIVE-1\n"+spec.identity(generation)+"\n"+r.stream+"\n"+r.tag+"\n"+
             r.original+"\n"+r.originalSum+"\n"+dbStable+"\n"+dbChange+"\n"+ownerStable+"\n"+ownerChange+"\n";
        check();return new Read(payload,origin);
    }
    public String binding()throws IOException{check();return key;}
    public String origin()throws IOException{return binding();}
    String witness()throws IOException{check();return witness;}
    public InputStream open()throws IOException{
        Read r=read();
        need(witness.equals(r.witness),"same content is not same HTTP terminal");
        return new ByteArrayInputStream(r.data);
    }
    public void close()throws IOException{if(!closed){if(owns)locked.close();closed=true;}}
}
