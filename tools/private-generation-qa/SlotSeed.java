package com.studiosubtitle;

import java.io.IOException;
import java.nio.file.Path;

/** Issued by fresh TEST SETUP under its original admission, never by open, enrollment or
 * recovery. Binds the original legacy fixture to the original foundation's actual creation
 * receipt while that source is still known; later equal-byte replacements are not adopted. */
final class SlotSeed {
    static final String NAME="studio-slot-qa-origin";
    private static String record(Path receipt,Path creation,PrivateGenerations.StableStamp probe,SlotLineage.Legacy legacy)throws IOException{
        String a=probe.read(receipt),b=probe.read(creation);
        if(!PrivateGenerations.qualified(a)||!PrivateGenerations.qualified(b))throw new IOException("unqualified original seed");
        return "SLOT-ORIGIN-1\n"+a+"\n"+b+"\n"+SlotLineage.hash(SlotLineage.text(creation))+"\n"+legacy.read();
    }
    static void fresh(Path root,Path creation,PrivateGenerations.StableStamp probe,SlotLineage.Legacy legacy)throws IOException{
        Path p=root.resolve(NAME);SlotLineage.issue(p,()->record(p,creation,probe,legacy));verify(root,creation,probe,legacy);
    }
    static String verify(Path root,Path creation,PrivateGenerations.StableStamp probe,SlotLineage.Legacy legacy)throws IOException{
        Path p=root.resolve(NAME);String original=SlotLineage.text(p);
        if(!original.equals(record(p,creation,probe,legacy)))throw new IOException("different original legacy fixture or seed receipt");
        return SlotLineage.hash(original);
    }
}
