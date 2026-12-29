package com.studiosubtitle;
import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Host command adapter only. Each process executes exactly one explicitly requested operation. */
public final class GenerationHost {
    static final PrivateGenerations.Pin OLD = new PrivateGenerations.Pin(24607L,"ed3bab97db97d2cbb6d4df91b9e30980de213d3bf9ea893b177deeca69e20532");
    static final PrivateGenerations.Pin NEW = new PrivateGenerations.Pin(24607L,"6f9073902d18081233fe8745c5bb0ae12411ab08988e79dbdd74a4913ed49e1b");
    static void waitHere(String marker) throws IOException {
        System.out.println(marker+" "+ProcessHandle.current().pid());System.out.flush();
        // Test driver owns stdin; only an explicit byte releases the gate.
        if(System.in.read()!=110)throw new IOException("driver closed");
    }
    static class Input implements PrivateGenerations.Source {
        final Path file; final int rejectAt; int copies,rechecks;
        Input(Path file,int rejectAt){this.file=file;this.rejectAt=rejectAt;}
        public void recheck()throws IOException{
            if(++rechecks==rejectAt)throw new IOException("source withdrawn under lease");
        }
        public void copy(OutputStream out)throws IOException{
            ++copies;Files.copy(file,out);
        }
    }
    public static void main(String[] a)throws Exception{
        Path root=Paths.get(a[0]); String op=a[1],mode=a[3];UUID job=UUID.fromString(a[2]);
        long ceiling=Long.parseLong(a[4]);
        boolean traced=mode.contains("trace");
        PrivateGenerations store=new PrivateGenerations(root.resolve("store"),OLD,NEW,(PrivateGenerations.TraceSink)phase->{
            if(mode.equals("trace-throws"))throw new IllegalStateException("diagnostic sink deliberately unavailable");
            if(traced)System.err.println("STORE="+phase);
        });
        Input src=new Input(root.resolve(op.equals("base")?"legacy":"source"),
                            mode.equals("refuse")?2:-1);
        try{
            if(op.equals("base")){store.bootstrap(src,ceiling);System.out.println("BASE");}
            else if(op.equals("read"))System.out.println(store.inspect(job));
            else if(op.equals("settle"))System.out.println(store.settle(job));
            else if(op.equals("retire")){
                int[] checks={0};
                System.out.println(store.retire(job,()->{
                    int call=++checks[0];
                    // At fresh entry, deny-intent blocks check 1; deny-unlink blocks the
                    // second transition, etc. Cold continuation starts at its prior state.
                    boolean ready=Files.exists(root.resolve("store/retire.ready"));
                    boolean done=Files.exists(root.resolve("store/retired"));
                    Path old=root.resolve("store/g-"+Files.readAllLines(root.resolve("store/base.owner")).get(1).split(" ")[0]+".bin");
                    if((ready&&mode.equals("deny-intent"))||(!ready&&!done&&Files.exists(old)&&(mode.equals("deny-unlink")||mode.equals("deny-unlink-trace")))||
                        (!ready&&!done&&!Files.exists(old)&&mode.equals("deny-finalize")))throw new IOException("external authority withheld at boundary "+call);
                },state->{if(mode.equals(state.name())) waitHere(state.name());}));
            } else if(op.equals("publish")){
                PrivateGenerations.State state=store.publish(job,src,ceiling,()->{
                    if(mode.equals("stage"))waitHere("BEFORE_POINTER");
                });
                if(mode.equals("commit"))waitHere("AFTER_POINTER");
                System.out.println(state);
            }else throw new IllegalArgumentException("unknown operation");
            System.out.println("CALLS "+src.copies+" "+src.rechecks);
        }catch(IOException expected){System.out.println("HOLD "+expected.getMessage());System.exit(9);}
    }
}
