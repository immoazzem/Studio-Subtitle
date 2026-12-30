package com.studiosubtitle;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Linux host-only reproduction of the real generation writer's same-process contention.
 * The roles below are explicit fixture threads, not claims about Android's actual thread. */
final class ClaimantOrderHost {
    private static final UUID WRONG=UUID.fromString("baddad00-0000-4000-8000-000000000001");
    private static final byte[] BODY={1,2,3,4,5,6,7};
    private static final BoundModelJob.Spec SPEC=new BoundModelJob.Spec("qa-host.bin","neutral-host-fixture",BODY.length,BoundModelJob.digest(BODY));
    private static final BufferedReader CONTROL=new BufferedReader(new InputStreamReader(System.in));
    @SuppressWarnings("deprecation") private static long tid(){return Thread.currentThread().getId();}
    private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
    private static void boundary(String name,long id,UUID job)throws IOException {
        System.out.println(name+" "+id+" "+job);
        System.out.flush();
        check(name.equals(CONTROL.readLine()),"missing or wrong explicit host acknowledgment at "+name);
    }
    private static void terminal(BoundModelJob job)throws IOException {
        BoundModelJob.State verified=job.terminal();
        check(verified.complete() && verified.count==3 && verified.prefixHash.equals(
            BoundModelJob.digest(Arrays.copyOf(BODY,3))),"wrong checked terminal receipt");
    }
    private static void verify(ExclusiveTransferSlot slot,UUID generation)throws IOException {
        try(BoundModelJob job=slot.open(generation,SPEC)){terminal(job);}
    }
    private static void mustBeBusy(ExclusiveTransferSlot slot,UUID generation)throws IOException {
        try {verify(slot,generation);}
        catch(IOException e) {
            check("Model transfer held: writer busy".equals(e.getMessage()),"wrong refusal: "+e);
            return;
        }
        throw new AssertionError("original terminal check admitted while held");
    }
    private static final class Claim {
        final Thread thread;
        final CountDownLatch release=new CountDownLatch(1);
        final CompletableFuture<Long> acquired=new CompletableFuture<>();
        final CompletableFuture<Void> closed=new CompletableFuture<>();
        Claim(String role,ExclusiveTransferSlot slot,UUID generation){
            thread=new Thread(()->{
                try {
                    try(BoundModelJob job=slot.open(generation,SPEC)){
                        terminal(job);
                        acquired.complete(tid());
                        check(release.await(15,TimeUnit.SECONDS),"missing "+role+" release");
                    }
                    closed.complete(null);
                }catch(Throwable t){
                    acquired.completeExceptionally(t);closed.completeExceptionally(t);
                }
            },role);
            thread.setDaemon(true);
            thread.start();
        }
        long ready()throws Exception{return acquired.get(15,TimeUnit.SECONDS);}
        void finish()throws Exception {
            release.countDown();closed.get(15,TimeUnit.SECONDS);
            thread.join(15_000);check(!thread.isAlive(),"claimant did not exit");
        }
    }
    public static void main(String[] args)throws Exception {
        check(args.length==2 && List.of("contention","unreleased-native").contains(args[1]),"mode");
        Path root=Path.of(args[0]);
        ExclusiveTransferSlot slot=new ExclusiveTransferSlot(root);
        // Real generation marker and lock, real verified receipt and anchored bytes.
        UUID g=slot.claim(SPEC,()->{});
        try(BoundModelJob job=slot.open(g,SPEC)){
            Files.write(job.newPrefix(),Arrays.copyOf(BODY,3));job.pause(3,"\"neutral\"");
            Files.write(job.newCandidate(),BODY);job.verified();terminal(job);
        }
        check(!WRONG.equals(g),"invalid negative generation");
        Claim nativeClaim=new Claim("native-source",slot,g);
        long nativeId=nativeClaim.ready();
        check(nativeId!=tid(),"native claimant running on verifier thread");
        boundary("NATIVE_HELD",nativeId,g);
        mustBeBusy(slot,g);
        boundary("NATIVE_REFUSED",tid(),g);
        if(args[1].equals("unreleased-native")){
            Claim bad=new Claim("readiness-before-native-close",slot,g);
            try{bad.ready();throw new AssertionError("readiness admitted before native close");}
            catch(ExecutionException e){
                check(e.getCause() instanceof IOException &&
                    "Model transfer held: writer busy".equals(e.getCause().getMessage()),"wrong readiness refusal");
            }
            bad.thread.join(15_000);check(!bad.thread.isAlive(),"refused readiness still live");
            mustBeBusy(slot,g);
            boundary("NATIVE_STILL_HELD",nativeId,g);
            nativeClaim.finish();
            boundary("NEGATIVE_RELEASED",nativeId,g);
            return; // never claims corrected terminal success or retries.
        }
        nativeClaim.finish();
        boundary("NATIVE_RELEASED",nativeId,g);
        Claim readyClaim=new Claim("readiness-refresh",slot,g);
        long readyId=readyClaim.ready();
        check(readyId!=nativeId && readyId!=tid(),"role threads not distinct");
        boundary("READINESS_HELD",readyId,g);
        try{verify(slot,WRONG);throw new AssertionError("wrong generation admitted");}
        catch(ExclusiveTransferSlot.Held expected){/* no writer fd opened for wrong UUID */}
        mustBeBusy(slot,g);
        boundary("ORIGINAL_RED",tid(),g);
        readyClaim.finish();
        boundary("READINESS_RELEASED",readyId,g);
        verify(slot,g); // one post-readiness fresh attempt; no busy retry or bypass.
        boundary("CORRECTED_GREEN",tid(),g);
    }
}
