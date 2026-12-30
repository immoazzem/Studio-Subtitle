package com.studiosubtitle;
import java.io.*;
import java.nio.channels.*;
import java.nio.file.*;
import java.util.*;
final class SlotHost {
    public static void main(String[] args)throws Exception{
        Path root=Path.of(args[0]);UUID job=UUID.fromString(args[1]);String op=args[2],mode=args[3];long cap=Long.parseLong(args[4]);
        List<Path> inputs=List.of(root.resolve("store"),root.resolve("legacy"),root.resolve("external.owner"),root.resolve("terminal.proof"),root.resolve(SlotSeed.NAME));
        RepeatFixture q=new RepeatFixture(root,job,HostAuthority.store(inputs.get(0),GenerationHost.OLD,GenerationHost.NEW,"",x->{}),GenerationHost.NEW,
            HostAuthority::change,p->{if(mode.equals("unqualified"))throw new IOException("unqualified identity");return HostAuthority.stable(p);},
            new LegacyHost.Linux(),new RepeatHost.Disk(){
                public long unit(Path p)throws IOException{return mode.equals("unsupported")?16384:super.unit(p);}
                public long free(Path p)throws IOException{return mode.equals("low")?1:super.free(p);}
            },inputs);
        SlotLineage.Legacy raw=()->{
            try(RepeatFixture.Handle h=q.new Handle(inputs.get(1),GenerationHost.OLD.size,GenerationHost.OLD.hex)){
                h.recheck();return h.witness+"\n"+h.digest+"\n";
            }
        };
        Path creation=inputs.get(0).resolve("base.creation");
        SlotLineage slot=new SlotLineage(q,()->SlotSeed.verify(root,creation,q.stable,raw));
        slot.boundary=state->{if(mode.equals(state))GenerationHost.waitHere(state);};
        PrivateGenerations.ReadLease<RepeatFixture.Handle> reader=null;
        try{
            try(FileChannel c=FileChannel.open(root.resolve("repeat-admission.lock"),StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS);FileLock lock=c.tryLock()){
                if(lock==null)throw new IOException("admission busy");
                switch(op){
                    case "seed-original":q.original.verifyBase();SlotSeed.fresh(root,creation,q.stable,raw);break;
                    case "quote":System.out.println("QUOTE "+slot.quote().min);break;
                    case "first":slot.enroll(cap);break;
                    case "third":slot.third(cap);break;
                    case "settle":slot.settle(cap);break;
                    case "retire":slot.retire(cap);break;
                    case "inspect":System.out.println(slot.inspect());break;
                    case "read":case "reader":reader=slot.open();break;
                    default:throw new IllegalArgumentException();
                }
            }
            if(reader!=null){
                if(op.equals("reader"))GenerationHost.waitHere("HOLDING_"+(reader.value().length==SlotLineage.B2?"2":"3"));
                reader.value().recheck();System.out.println(reader.value().digest);
            }
        }catch(IOException e){System.out.println("HOLD "+e.getMessage());System.exit(9);}
        finally{if(reader!=null)reader.close();}
    }
}
