package com.studiosubtitle;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.Arrays;
// Run ONLY against the immediately preceding production source. A pinned decoy cannot
// establish that the actual transfer reached a terminal state.
public class LegacyUnsupported {
    static byte[] hash(byte[] b){try{return MessageDigest.getInstance("SHA-256").digest(b);}catch(Exception e){throw new AssertionError(e);}}
    public static void main(String[] args) throws Exception {
        Path dir=Path.of(args[0]);
        var slot=new ExclusiveTransferSlot(dir);
        var g=slot.claim(()->{});
        Path decoy=dir.resolve("unrelated.bin");
        byte[] original={11,22,33};byte[] pin=MessageDigest.getInstance("SHA-256").digest(original);
        Files.write(decoy,original);
        slot.release(g,()-> {
            if(!Arrays.equals(pin,hash(Files.readAllBytes(decoy))))
                throw new java.io.IOException("fixture pin did not match");
        });
        if(!Files.exists(dir.resolve("studio-model-owner-v1"))) throw new AssertionError("unrelated pinned file released current generation without any transfer");
    }
}
