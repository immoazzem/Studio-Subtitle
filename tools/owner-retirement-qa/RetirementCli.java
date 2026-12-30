package com.studiosubtitle;

import java.io.*;
import java.nio.file.*;
import java.util.UUID;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Host-only, fixed neutral source and real independent file identities. */
final class RetirementCli {
    static final UUID JOB=UUID.fromString("a45e82cd-7402-4e1f-a7ae-5da33a307a25");
    static final UUID OTHER=UUID.fromString("a45e82cd-7402-4e1f-a7ae-5da33a307a26");
    static final String WRONG="0".repeat(64);

    public static void main(String[] args)throws Exception {
        Path root=Path.of(args[0]);
        String op=args[2], key=args[3], mode=args.length>4?args[4]:"";
        String offer=args.length>5?args[5]:"";
        RollingBanks.Evidence evidence=new BankCli.Host(root,args[1],"fresh");
        RollingBanks bank=new RollingBanks(root,98333,evidence);
        byte[] body=BankCli.body(0);
        RollingBanks.Pin pin=new RollingBanks.Pin(body.length,mode.equals("wrong-pin")?WRONG:RollingBanks.digest(body));
        RollingBanks.Terminal source=new RollingBanks.Terminal(){
            public String binding()throws IOException{
                if(mode.equals("foreign-source"))return "1".repeat(64);
                return evidence.origin();
            }
            public InputStream open()throws IOException{
                if(mode.equals("wrong-bytes"))return new ByteArrayInputStream(new byte[body.length]);
                return Files.newInputStream(root.resolve("original"),NOFOLLOW_LINKS);
            }
        };
        try {
            if(op.equals("advance-terminal")) {
                System.out.println(bank.advanceTerminal(key,pin,source).key);return;
            }
            String ticket=bank.retirePermit(key,pin,source);
            if(op.equals("permit")){System.out.println(ticket);return;}
            if(op.equals("wrong-bank-permit")) {
                bank.withRetirement(key,pin,source,WRONG,()->{throw new AssertionError("unqualified callback");});return;
            }
            UUID job=mode.equals("foreign-job")?OTHER:JOB;
            String origin=mode.equals("wrong-origin")?"1".repeat(64):source.binding();
            OwnerRetirement r=new OwnerRetirement(root,evidence);
            bank.withRetirement(key,pin,source,ticket,()->{
                String bankPermit=mode.equals("wrong-bank-permit")?"1".repeat(64):ticket;
                switch(op){
                    case "prepare":case "prepare-hold":
                        String prepared=r.prepare(job,key,origin,bankPermit);
                        System.out.println(prepared);System.out.flush();
                        if(op.endsWith("hold"))BankCli.barrier();break;
                    case "offered":
                        System.out.println(r.offered(job,key,origin,bankPermit));break;
                    case "commit":case "commit-hold":
                        r.commit(job,key,origin,bankPermit,offer);
                        System.out.println("COMMITTED");System.out.flush();
                        if(op.endsWith("hold"))BankCli.barrier();break;
                    case "committed":
                        r.committed(job,key,origin,bankPermit,offer);
                        System.out.println("COMMITTED");break;
                    default:throw new IllegalArgumentException(op);
                }
            });
        }catch(IOException refused){System.out.println("HOLD "+refused.getMessage());System.exit(9);}
    }
}
