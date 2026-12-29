package com.studiosubtitle;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import static java.nio.file.StandardOpenOption.*;

/** QA-only evidence, never a transaction input. The action may not adopt or rewrite an existing
 * witness. I/O failure is fail-open for instrumentation only: absent evidence grants no claim.
 * The journal is outside the measured store and all its mutex/SQLite/body inodes. */
final class RepeatTrace implements Closeable {
    static final RepeatTrace NONE=new RepeatTrace(null);
    private final FileChannel ch;
    private int lines,bytes;private boolean closed;
    private RepeatTrace(FileChannel c){ch=c;}
    static RepeatTrace open(Path dir,long pid,int step){
        if(step!=1&&step!=6)return NONE;
        try{
            RepeatTrace t=new RepeatTrace(FileChannel.open(dir.resolve("qa-repeat-publish-"+step),
                CREATE_NEW,WRITE,LinkOption.NOFOLLOW_LINKS));
            t.line("RUN "+pid+" "+step+" "+(step==1?2:3),true);return t;
        }catch(IOException|RuntimeException e){return NONE;}
    }
    private synchronized void line(String s,boolean flush){
        if(ch==null||closed||lines>=360||s.length()>320||bytes+s.length()+1>49152)return;
        try{
            ByteBuffer b=StandardCharsets.US_ASCII.encode(s+"\n");int n=b.remaining();
            while(b.hasRemaining())if(ch.write(b)<=0)throw new IOException("trace flush stalled");
            if(flush)ch.force(true);lines++;bytes+=n;
        }catch(IOException|RuntimeException e){close();}
    }
    public synchronized void close(){
        if(ch!=null&&!closed){closed=true;try{ch.close();}catch(IOException ignored){}}
    }
    void phase(String s){if(ch!=null&&s.matches("[A-Z][A-Z0-9_]{0,47}"))line("PHASE "+s,true);}
    void cap(String kind,long quota,long free,long retained,long need,long unit){
        line("CAP "+kind+" "+quota+" "+free+" "+retained+" "+need+" "+unit,true);
    }
    static boolean eligible(String path){
        String id="[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}";
        String root="(?:store|legacy|external\\.owner|terminal\\.proof|studio-(?:private-(?:generations-v1|legacy-v1|settled-"+id+")|model-(?:admission-v1\\.lock|job-"+id+")|(?:repeat-qa-v1|quote-sample)-[23]))";
        String entry="(?:g-"+id+"\\.bin|writer\\.lock|readers\\.lock|base\\.(?:owner|creation)|active|operation|settled|retire\\.(?:ready|intent|issuance)|retired|(?:pointer|bootstrap)\\.next|legacy\\.(?:bin|receipt)|chunks\\.sqlite)";
        return path.matches(root+"(?:/"+entry+")?");
    }
    void item(String kind,Path root,Path p,RepeatFixture.Item a){
        if(ch==null||kind==null)return;
        String k=root.relativize(p).toString();
        if(!eligible(k)){phase("UNREPORTED_PATH");return;}
        line("ITEM "+kind+" "+k+" "+a.dev+" "+a.ino+" "+a.bytes+" "+a.alloc,false);
    }
    static String reason(Throwable t){
        String m=t.getMessage();
        if(m==null)return "NO_MESSAGE";
        switch(m){
        case "unqualified repeat allocation":return "UNQUALIFIED_ALLOCATION";
        case "capacity changed":return "CAPACITY_CHANGED";
        case "capacity hold before registration":return "CAPACITY_BEFORE";
        case "never adopt an existing or out-of-order stage":return "EXISTING_STAGE";
        case "prior registered retirement not finished":return "PARENT_NOT_RETIRED";
        case "unqualified creation identity":return "UNQUALIFIED_IDENTITY";
        case "not an eligible QA object":return "INELIGIBLE_PATH";
        case "qualified creation probe failed":return "NATIVE_PROBE_FAILED";
        case "not an exact QA path":return "NONEXACT_PATH";
        case "retained source identity changed":return "SOURCE_IDENTITY";
        case "cannot measure allocated space":return "ALLOCATION_UNAVAILABLE";
        case "missing qualified original creation identity":return "QUALIFIED_ORIGIN_MISSING";
        case "live generation reader; old bytes kept":return "READER_BUSY";
        default:return "OTHER";
        }
    }
    void failed(Throwable t){
        if(ch==null)return;
        line("OUTCOME REFUSED "+reason(t),true);
        for(int d=0;d<3&&t!=null;d++,t=t.getCause()){
            String k=t.getClass().getSimpleName();line("ERROR "+d+" "+(k.matches("[A-Za-z][A-Za-z0-9_]{0,62}")?k:"Other")+" "+reason(t),true);
            int f=0;
            for(StackTraceElement e:t.getStackTrace()){
                String c=e.getClassName().replace("com.studiosubtitle.",""),m=e.getMethodName();
                if(e.getClassName().startsWith("com.studiosubtitle.")&&c.matches("[A-Za-z0-9_$]{1,80}")&&m.matches("[A-Za-z0-9_$<>-]{1,80}")){
                    line("FRAME "+d+" "+c+" "+m+" "+Math.max(0,e.getLineNumber()),false);
                    if(++f==4)break;
                }
            }
        }
        phase("UI_REFUSAL_RECORDED");
    }
}
