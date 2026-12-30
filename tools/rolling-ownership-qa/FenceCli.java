package com.studiosubtitle;

import java.io.*;
import java.nio.file.*;

/** Additional host-only process and local-instance fence controls. */
final class FenceCli {
    public static void main(String[] a)throws Exception{
        Path root=Path.of(a[0]);String op=a[2],ticket=a[3];
        RollingBanks store=new RollingBanks(root,98333,new BankCli.Host(root,a[1],op));
        byte[] body=BankCli.body(Integer.parseInt(a[4]));
        RollingBanks.Pin pin=new RollingBanks.Pin(body.length,RollingBanks.digest(body));
        RollingBanks.Source source=()->new ByteArrayInputStream(body);
        try {
            if(op.equals("race")) {
                BankCli.barrier();
                System.out.println(store.advance(ticket,pin,source).key);
            } else if(op.equals("local-reader")) {
                RollingBanks other=new RollingBanks(root,98333,new BankCli.Host(root,a[1],op));
                try(RollingBanks.Reader r=store.open()) {
                    if(!r.ticket.key.equals(ticket))throw new IOException("unexpected initial ticket");
                    try {
                        other.advance(ticket,pin,source);
                        throw new AssertionError("second instance published while local reader held");
                    } catch(IOException expected) {
                        if(!expected.getMessage().contains("busy"))throw expected;
                    }
                    try {
                        other.inspect();
                        throw new AssertionError("second local reader unexpectedly acquired fence");
                    } catch(IOException expected) {
                        if(!expected.getMessage().contains("busy"))throw expected;
                    }
                    BankCli.barrier();
                    System.out.println(r.ticket.epoch+" "+RollingBanks.digest(r.bytes.readAllBytes()));
                }
            } else throw new IllegalArgumentException("unknown qualification operation");
        }catch(IOException e){System.out.println("HOLD "+e.getMessage());System.exit(9);}
    }
}
