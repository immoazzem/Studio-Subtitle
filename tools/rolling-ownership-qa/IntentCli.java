package com.studiosubtitle;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.READ;

/** Host-only, synthetic already-terminal original. No URL or install inputs. */
final class IntentCli {
    static final String JOB="a45e82cd-7402-4e1f-a7ae-5da33a307a25";
    static final class Terminal implements RollingBanks.Terminal {
        final Path original,db;
        final BankCli.Host domain;
        final String mode;
        final RollingBanks.Pin pin;
        int calls;
        Terminal(Path root,BankCli.Host domain,String mode,RollingBanks.Pin pin){
            original=root.resolve("original");db=root.resolve("terminal.sqlite");this.domain=domain;this.mode=mode;this.pin=pin;
        }
        @Override public String binding()throws IOException{
            // Independent trusted fixture authority. Pin actual stored source and original DB
            // under the same immutable physical identity checks used by the host fence.
            byte[] expected=BankCli.body(0);
            byte[] actual=Files.readAllBytes(original);
            RollingBanks.require(java.util.Arrays.equals(actual,expected),"terminal source bytes changed");
            String job=mode.equals("foreign-source")?"c19d24e1-9280-4583-b18a-da8ce2861e38":JOB;
            String identity="HOST-TERMINAL-1\n"+job+"\n"+domain.origin()+"\n"+domain.stable(original)+"\n"+domain.stable(db)+"\n"+
                expected.length+"\n"+RollingBanks.digest(expected)+"\n"+RollingBanks.digest(Files.readAllBytes(db))+"\n";
            return RollingBanks.digest(identity.getBytes(StandardCharsets.US_ASCII));
        }
        @Override public InputStream open()throws IOException{
            calls++;
            if(calls==1&&mode.equals("preverify"))BankCli.barrier();
            if(calls==2&&mode.equals("before"))BankCli.barrier();
            InputStream raw=Files.newInputStream(original,READ,NOFOLLOW_LINKS);
            if(mode.equals("wrong-bytes")){raw.close();return new ByteArrayInputStream(new byte[(int)pin.size]);}
            if(calls!=2||!(mode.equals("prefix")||mode.equals("full")))return raw;
            return new FilterInputStream(raw){
                int reads;
                @Override public int read(byte[] target,int off,int len)throws IOException{
                    if(mode.equals("prefix")&&reads++==1)BankCli.barrier();
                    return super.read(target,off,Math.min(len,4096));
                }
                @Override public int read()throws IOException{
                    if(mode.equals("full"))BankCli.barrier();
                    return super.read();
                }
            };
        }
    }
    public static void main(String[] a)throws Exception{
        Path root=Path.of(a[0]);String op=a[2],mode=a.length>4?a[4]:"";
        BankCli.Host host=new BankCli.Host(root,a[1],mode.equals("unsupported")?mode:op);
        RollingBanks.Evidence evidence=host;
        if(mode.startsWith("frozen-permit:")){
            String fixed=mode.substring("frozen-permit:".length());
            evidence=new RollingBanks.Evidence(){
                @Override public String origin()throws IOException{return host.origin();}
                @Override public String stable(Path p)throws IOException{return host.stable(p);}
                @Override public String change(Path p)throws IOException{
                    return p.equals(root.resolve(RollingBanks.DIRECTORY).resolve("permit"))?fixed:host.change(p);
                }
            };
        }
        RollingBanks banks=new RollingBanks(root,98333,evidence);
        byte[] expected=BankCli.body(0);
        RollingBanks.Pin pin=new RollingBanks.Pin(expected.length,RollingBanks.digest(expected));
        if(mode.equals("wrong-pin"))pin=new RollingBanks.Pin(expected.length,RollingBanks.digest(new byte[expected.length]));
        try{
            if(op.equals("pending")){System.out.println(banks.pending());return;}
            Terminal terminal=new Terminal(root,host,mode,pin);
            RollingBanks.Ticket t;
            if(op.equals("begin-terminal"))t=banks.advanceTerminal(a[3],pin,terminal);
            else if(op.equals("retry-terminal"))t=banks.retry(a[3],pin,terminal);
            else throw new IllegalArgumentException("unknown intent operation");
            if(mode.equals("published"))BankCli.barrier();
            System.out.println(t.key);
        }catch(IOException e){System.out.println("HOLD "+e.getMessage());System.exit(9);}
    }
}
