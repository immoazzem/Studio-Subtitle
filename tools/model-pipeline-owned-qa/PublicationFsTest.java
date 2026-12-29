package com.studiosubtitle;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

public final class PublicationFsTest {
    static final int N=24607;
    static final byte[] OLD=new byte[N], BODY=new byte[N];
    static final String PIN="6f9073902d18081233fe8745c5bb0ae12411ab08988e79dbdd74a4913ed49e1b";
    static final BoundModelJob.Spec SPEC=new BoundModelJob.Spec("qa-owned-original.bin","http://127.0.0.1:37372/model",N,PIN);
    static int checks;
    static void yes(boolean value,String reason){if(!value)throw new AssertionError(reason);checks++;}
    interface Bad{void run()throws Exception;}
    static void refuses(Bad b,String reason)throws Exception{try{b.run();throw new AssertionError("accepted "+reason);}catch(IOException expected){checks++;}}
    static Object inode(Path p)throws IOException{return Files.readAttributes(p,BasicFileAttributes.class).fileKey();}
    static class Fixture{
        final Path root,d,t,m,c,a,receipt;
        final ExclusiveTransferSlot gate;
        final UUID g;
        Fixture(Path base)throws Exception{
            root=Files.createTempDirectory(base,"case-");d=Files.createDirectory(root.resolve("studio-owned-publication-fixture-v1"));
            t=d.resolve("synthetic-slot.bin");Files.write(t,OLD,StandardOpenOption.CREATE_NEW);
            gate=new ExclusiveTransferSlot(root);g=gate.claim(SPEC,()->{});
            c=d.resolve("candidate-"+g+".part");a=d.resolve("candidate-"+g+".anchor");receipt=d.resolve("owner-settled-"+g);
            m=root.resolve("studio-model-owner-v1");
        }
        void publish(OwnedFixturePublication.Source writer,OwnedFixturePublication.Check before)throws Exception{
            try(BoundModelJob j=gate.open(g,SPEC)){OwnedFixturePublication.publish(j,g,writer,before);}
        }
        String state() throws IOException{return OwnedFixturePublication.state(root,g).name();}
        void settle()throws IOException{gate.withOwnedWriter(g,SPEC,j->OwnedFixturePublication.settle(j,g));}
        void keeper()throws Exception{yes(Arrays.equals(Files.readAllBytes(t),OLD),"old exact");yes(Files.exists(m),"owner held");}
    }
    static void write(OutputStream out)throws IOException{
        for(int p=0;p<N;p+=251)out.write(BODY,p,Math.min(251,N-p));
    }
    public static void main(String[] args)throws Exception{
        Arrays.fill(OLD,(byte)'O');for(int i=0;i<N;i++)BODY[i]=(byte)(73*i+17*(i/4)+i/32+91);
        yes(BoundModelJob.digest(BODY).equals(PIN),"independent new fixture pin");
        Path base=Path.of(args[0]);Fixture f=new Fixture(base);
        byte[] owner=Files.readAllBytes(f.m);Object oldInode=inode(f.t);
        yes(f.state().equals("CLEAN"),"known predecessor");
        refuses(f::settle,"early release");f.keeper();
        refuses(()->f.publish(PublicationFsTest::write,()->{throw new IOException("intentional pre-rename stop");}),"pre-rename stop");
        f.keeper();yes(f.state().equals("STAGED")&&Files.isSameFile(f.c,f.a),"closed staged anchor");
        for(int i=0;i<2;i++)yes(f.state().equals("STAGED")&&oldInode.equals(inode(f.t)),"cold does not rename");
        byte[] bad=BODY.clone();bad[N-1]^=1;Files.write(f.c,bad);
        refuses(f::state,"same-size damaged candidate");refuses(()->f.publish(PublicationFsTest::write,()->{}),"wrong candidate");f.keeper();
        Files.write(f.c,BODY);Object candidateInode=inode(f.c);
        Files.delete(f.c);Files.write(f.c,BODY);refuses(f::state,"different inode, even correct bytes");f.keeper();
        Files.delete(f.c);Files.createLink(f.c,f.a);
        refuses(()->f.publish(out->{throw new AssertionError("duplicate stream");},()->Files.write(f.c,bad)),"corruption right before rename");f.keeper();Files.write(f.c,BODY);
        f.publish(out->{throw new AssertionError("duplicate stream after recovery");},()->{});
        yes(f.state().equals("PUBLISHED")&&!Files.exists(f.c)&&Arrays.equals(Files.readAllBytes(f.t),BODY),"pinned replacement");yes(!oldInode.equals(inode(f.t))&&candidateInode.equals(inode(f.t))&&Files.isSameFile(f.a,f.t),"one rename");
        refuses(()->f.publish(PublicationFsTest::write,()->{}),"duplicate publish");
        yes(Files.exists(f.m)&&Arrays.equals(Files.readAllBytes(f.m),owner),"pending explicit settlement");
        Files.delete(f.t);Files.write(f.t,BODY);refuses(f::settle,"same bytes but substituted final inode");yes(Arrays.equals(Files.readAllBytes(f.m),owner),"release retained");
        Files.delete(f.t);Files.createLink(f.t,f.a);
        CountDownLatch verifying=new CountDownLatch(1),finish=new CountDownLatch(1),entered=new CountDownLatch(1);
        AtomicReference<Throwable> error=new AtomicReference<>();Thread first=new Thread(()->{try{f.gate.withOwnedWriter(f.g,SPEC,j->{verifying.countDown();try{if(!finish.await(5,TimeUnit.SECONDS))throw new IOException("timeout");}catch(InterruptedException e){throw new IOException(e);}OwnedFixturePublication.settle(j,f.g);});}catch(Throwable t){error.set(t);}});first.start();
        yes(verifying.await(3,TimeUnit.SECONDS),"real admission lock");Thread other=new Thread(()->{try{f.gate.legacy(entered::countDown);}catch(Throwable t){error.set(t);}});other.start();
        yes(!entered.await(150,TimeUnit.MILLISECONDS),"legacy stayed outside during settlement");finish.countDown();first.join(3000);other.join(3000);
        yes(error.get()==null&&!first.isAlive()&&!other.isAlive()&&entered.getCount()==0,"legacy may enter after explicit settle");
        yes(f.state().equals("SETTLED")&&!Files.exists(f.m)&&Arrays.equals(Files.readAllBytes(f.receipt),owner),"archived exact original marker");
        refuses(f::settle,"second settle");Files.write(f.receipt,"x".getBytes());refuses(f::state,"wrong archived owner");Files.write(f.receipt,owner);
        Files.write(f.t,bad);refuses(f::state,"same-length finalized damage");
        Fixture wrong=new Fixture(base);refuses(()->wrong.publish(out->out.write(bad),()->{}),"wrong complete source");wrong.keeper();
        Fixture shortOne=new Fixture(base);refuses(()->shortOne.publish(out->out.write(BODY,0,121),()->{}),"short source");shortOne.keeper();
        Fixture partial=new Fixture(base);Files.write(partial.c,BODY);refuses(partial::state,"unanchored orphan");partial.keeper();
        Fixture stale=new Fixture(base);Path stranger=stale.d.resolve("candidate-"+UUID.randomUUID()+".part");Files.write(stranger,BODY);
        refuses(stale::state,"foreign generation");stale.keeper();yes(Arrays.equals(Files.readAllBytes(stranger),BODY),"foreign preserved");
        Fixture link=new Fixture(base);Path unrelated=Files.createTempFile(base,"outside-","");Files.write(unrelated,OLD);Files.delete(link.t);Files.createSymbolicLink(link.t,unrelated);
        refuses(()->link.publish(PublicationFsTest::write,()->{}),"symlink predecessor");yes(Arrays.equals(Files.readAllBytes(unrelated),OLD),"unrelated target untouched");
        System.out.println("Publication filesystem checks: "+checks+" passed; same-sized predecessor, candidate/target/receipt identities, lock exclusion, explicit atomic transitions.");
    }
}
