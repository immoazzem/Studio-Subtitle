package com.studiosubtitle;

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;

/** A selected-inode charge projection for two *fixed* synthetic transitions only.
 * Both full-width shape specimens are pre-existing test inputs, not publication output.
 * This class has no writer and its samples convey no ownership/creation authority. */
final class RepeatQuote {
    static final String SAMPLE="studio-quote-sample-";
    static final String OLD="g-aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa.bin";
    static final String NEW="g-bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb.bin";
    static final Set<String> META=set("base.creation","base.owner","active","operation","retire.ready","retire.issuance","pointer.next");
    static final Set<String> LOCK=set("readers.lock","writer.lock");
    static final String GEN="g-[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}\\.bin";
    static final long FLOOR=32L<<20, INNER_SPARE=64L<<10;
    private static Set<String> set(String... names){return Collections.unmodifiableSet(new HashSet<>(Arrays.asList(names)));}
    private static void need(boolean yes)throws IOException{if(!yes)throw new IOException("unqualified repeat allocation");}
    private static long rounded(long size,long unit){return Math.multiplyExact(Math.floorDiv(Math.addExact(size,unit-1),unit),unit);}
    static boolean same(RepeatFixture.Item a,RepeatFixture.Item b){
        return a!=null&&b!=null&&a.dev==b.dev&&a.ino==b.ino&&a.dir==b.dir&&a.bytes==b.bytes&&a.alloc==b.alloc;
    }
    static boolean same(Map<Path,RepeatFixture.Item> a,Map<Path,RepeatFixture.Item> b){
        if(!a.keySet().equals(b.keySet()))return false;
        for(Path p:a.keySet())if(!same(a.get(p),b.get(p)))return false;
        return true;
    }
    final long unit,extra,growth,freeRequired,retained,minimum;
    final Map<Path,RepeatFixture.Item> before;
    private RepeatQuote(long unit,long extra,long growth,long retained,Map<Path,RepeatFixture.Item> rows){
        this.before=Collections.unmodifiableMap(new HashMap<>(rows));this.unit=unit;this.extra=extra;this.growth=growth;this.retained=retained;
        this.minimum=Math.addExact(retained,Math.addExact(FLOOR,growth));
        // The inner PrivateGenerations final verification also requires 64 KiB usable above
        // the floor. That is a separate device-space check, not extra selected-inode quota.
        this.freeRequired=Math.addExact(Math.addExact(FLOOR,growth),INNER_SPARE);
    }
    static long shape(Map<Path,RepeatFixture.Item> rows,Path dir,long old,long next,long unit,boolean specimen)throws IOException{
        RepeatFixture.Item parent=rows.get(dir);need(parent!=null&&parent.dir&&parent.bytes==unit);
        Set<String> found=new HashSet<>();int oldCount=0,nextCount=0;long total=parent.alloc;
        for(Map.Entry<Path,RepeatFixture.Item> e:rows.entrySet())if(dir.equals(e.getKey().getParent())){
            String name=e.getKey().getFileName().toString();RepeatFixture.Item i=e.getValue();
            need(found.add(name)&&!i.dir&&i.dev==parent.dev);
            if(META.contains(name)){need(i.bytes>0&&i.bytes<=512&&(!specimen||i.bytes==512));}
            else if(LOCK.contains(name)){need(i.bytes==0);}
            else if((!specimen&&name.matches(GEN)||specimen&&name.equals(OLD))&&i.bytes==old){oldCount++;}
            else if((!specimen&&name.matches(GEN)||specimen&&name.equals(NEW))&&i.bytes==next){nextCount++;}
            else {throw new IOException("unqualified repeat allocation");}
            total=Math.addExact(total,i.alloc);
        }
        need(found.size()==11&&found.containsAll(META)&&found.containsAll(LOCK)&&oldCount==1&&nextCount==1);
        return total;
    }
    static RepeatQuote qualify(Map<Path,RepeatFixture.Item> rows,Path root,long unit,boolean extFamily,int n,long first,long second,long third)throws IOException{
        need(extFamily&&unit==4096&&(n==2||n==3));
        long a=shape(rows,root.resolve(SAMPLE+2),first,second,unit,true);
        long b=shape(rows,root.resolve(SAMPLE+3),second,third,unit,true);
        long surcharge=rows.get(root.resolve(SAMPLE+2).resolve("writer.lock")).alloc;
        // Only two *observed* profiles on the tested 0xEF53 / 4-KiB layout are supported.
        // No deduction from a filesystem name or from a lone empty file suffices.
        need(surcharge==0||surcharge==unit);
        long total=0;for(RepeatFixture.Item i:rows.values()){
            need(i.bytes>=0&&i.alloc>=0&&i.alloc==Math.addExact(rounded(i.bytes,unit),surcharge));
            total=Math.addExact(total,i.alloc);
        }
        return new RepeatQuote(unit,surcharge,n==2?a:b,total,rows);
    }
    long staged(Map<Path,RepeatFixture.Item> now,Path dst,long old,long next)throws IOException{
        need(now.size()==before.size()+12);
        for(Map.Entry<Path,RepeatFixture.Item> e:before.entrySet())need(same(e.getValue(),now.get(e.getKey())));
        for(Map.Entry<Path,RepeatFixture.Item> e:now.entrySet())if(!before.containsKey(e.getKey())){
            Path p=e.getKey();RepeatFixture.Item a=e.getValue();need(p.equals(dst)||dst.equals(p.getParent()));
            need(a.alloc==Math.addExact(rounded(a.bytes,unit),extra));
        }
        long increment=shape(now,dst,old,next,unit,false);need(increment==growth);
        return Math.addExact(retained,increment);
    }
}
