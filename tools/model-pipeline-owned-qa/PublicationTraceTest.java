package com.studiosubtitle;

import java.io.*;
import java.nio.file.*;
import java.lang.reflect.*;
import java.util.*;
import java.util.function.Consumer;

public final class PublicationTraceTest {
    static int checks;
    static void ok(boolean b,String message){if(!b)throw new AssertionError(message);checks++;}
    // The actual pre-diagnostic publisher still runs, producing an empty observation,
    // so the red control fails on missing evidence, not an absent compile-time symbol.
    static void observe(PublicationFsTest.Fixture f, OwnedFixturePublication.Source source,
                        List<String> events)throws Exception{
        try(BoundModelJob j=f.gate.open(f.g,PublicationFsTest.SPEC)){
            Class<?> t;
            try {t=Class.forName("com.studiosubtitle.OwnedFixturePublication$Trace");}
            catch(ClassNotFoundException old){OwnedFixturePublication.publish(j,f.g,source,()->{});return;}
            Object trace=t.getDeclaredConstructor(Consumer.class).newInstance((Consumer<String>)events::add);
            try{
                OwnedFixturePublication.class.getDeclaredMethod("publish",BoundModelJob.class,UUID.class,
                    OwnedFixturePublication.Source.class,OwnedFixturePublication.Check.class,t)
                    .invoke(null,j,f.g,source,(OwnedFixturePublication.Check)()->{},trace);
            }catch(InvocationTargetException w){Throwable e=w.getCause();if(e instanceof IOException)throw (IOException)e;throw w;}
        }
    }
    static String observed(Path base,int fault)throws Exception{
        PublicationFsTest.Fixture f=new PublicationFsTest.Fixture(base);
        byte[] originalMarker=Files.readAllBytes(f.m);
        Object old=PublicationFsTest.inode(f.t);
        List<String> events=new ArrayList<>();
        try{
            observe(f,out->{
                if(fault==1){out.write(4);throw new EOFException("PRIVATE_INPUT_NEVER_LOG");}
                PublicationFsTest.write(out);
                if(fault==2)Files.createFile(f.a); // real EEXIST at link, after successful readback
            },events);
            ok(fault==0,"failed fixture unexpectedly published");
        }catch(IOException e){ok(fault==1?e instanceof EOFException:fault==2&&e instanceof FileAlreadyExistsException,"wrong injected refusal: "+e.getClass());}
        ok(Arrays.equals(originalMarker,Files.readAllBytes(f.m)),"changed owner");
        if(fault!=0){
            ok(Arrays.equals(PublicationFsTest.OLD,Files.readAllBytes(f.t))&&old.equals(PublicationFsTest.inode(f.t)),"changed original");
            ok(Files.size(f.c)==(fault==1?1:PublicationFsTest.N),"candidate extent");
        }else ok(f.state().equals("PUBLISHED")&&Files.isSameFile(f.t,f.a),"incomplete control");
        String actual=String.join(" ",events);
        ok(!actual.contains("PRIVATE_INPUT")&&!actual.contains(base.toString()),"unbounded diagnostic");
        return actual;
    }
    public static void main(String[] args)throws Exception{
        Arrays.fill(PublicationFsTest.OLD,(byte)'O');for(int i=0;i<PublicationFsTest.N;i++)PublicationFsTest.BODY[i]=(byte)(73*i+17*(i/4)+i/32+91);
        Path base=Path.of(args[0]);String prefix="PHASE=CHECK_ID PHASE=OWNER_PIN PHASE=SLOT_STATE PHASE=OLD_PIN PHASE=CREATE PHASE=STREAM";
        String io=observed(base,1);
        ok(io.equals(prefix+" REFUSE=STREAM TYPE=EOFException ROOT=EOFException"),"missing/wrong real stream refusal: "+io);
        String link=observed(base,2);
        String beforeLink=prefix+" PHASE=FORCE PHASE=CLOSE_CANDIDATE PHASE=READBACK PHASE=LINK";
        ok(link.equals(beforeLink+" REFUSE=LINK TYPE=FileAlreadyExistsException ROOT=FileAlreadyExistsException"),"missing/wrong real link refusal: "+link);
        String good=observed(base,0);
        ok(good.equals(beforeLink+" PHASE=DIR_SYNC PHASE=STAGED_VERIFY PHASE=PRE_RENAME_WAIT PHASE=PRE_RENAME_VERIFY PHASE=RENAME PHASE=FINAL_SYNC PHASE=FINAL_VERIFY"),"missing/wrong successful sequence: "+good);
        System.out.println("Publication phase-trace checks: "+checks+" passed; actual STREAM/EOF, LINK/EEXIST, and successful atomic rename. No exception messages or paths.");
    }
}
