package com.studiosubtitle.creationqa;
import android.app.Activity;
import android.app.Instrumentation;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.Process;
import android.system.Os;
import android.system.OsConstants;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.Arrays;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Standalone offline self-instrumentation. Only its own synthetic files. */
public final class WitnessRun extends Instrumentation {
    private Bundle args;
    private static native long[] snapshot(int fd);
    private static native int compare(long[] a,long[] b,int independentlyContinuous);
    private static final String ATTR="user.studio.qa.dataset";
    private static byte[] body(){byte[] b=new byte[512];for(int i=0;i<b.length;i++)b[i]=(byte)(11*i+3);return b;}
    static void check(boolean yes,String why){if(!yes)throw new IllegalStateException(why);}
    static String hex(byte[] v){StringBuilder b=new StringBuilder();for(byte x:v)b.append(String.format(java.util.Locale.ROOT,"%02x",x&255));return b.toString();}
    static byte[] unhex(String h){check(h!=null&&h.matches("[0-9a-f]{64}"),"fixture label format");byte[] b=new byte[32];for(int i=0;i<32;i++)b[i]=(byte)Integer.parseInt(h.substring(i*2,i*2+2),16);return b;}
    static long[] previous(String text){String[] v=text.split(",",-1);check(v.length==14,"previous field count");long[] a=new long[v.length];for(int i=0;i<a.length;i++)a[i]=Long.parseLong(v[i]);return a;}
    static void syncDir(Path d)throws Exception{FileDescriptor f=Os.open(d.toString(),OsConstants.O_DIRECTORY|OsConstants.O_RDONLY|OsConstants.O_CLOEXEC,0);try{Os.fsync(f);}finally{Os.close(f);}}
    static void make(Path path, byte[] label)throws Exception{
        Files.createFile(path); // exclusive; never opens an unknown file as our initial state
        try(FileOutputStream os=new FileOutputStream(path.toFile())){os.write(body());os.flush();Os.setxattr(path.toString(),ATTR,label,1);os.getFD().sync();}
        syncDir(path.getParent());
    }
    static final class Read {
        long[] row; String hash,label;
        JSONObject json()throws Exception{return new JSONObject().put("row",new JSONArray(row)).put("body",hash).put("label",label);}
    }
    static Read read(Path p)throws Exception{
        Read r=new Read();
        FileDescriptor fd=Os.open(p.toString(),OsConstants.O_NOFOLLOW|OsConstants.O_CLOEXEC|OsConstants.O_NONBLOCK|OsConstants.O_RDONLY,0);
        try(ParcelFileDescriptor parcel=ParcelFileDescriptor.dup(fd)){
            r.row=snapshot(parcel.getFd()); check(r.row.length==14 && r.row[0]==0 && r.row[3]==1 && r.row[5]==Process.myUid(),"real private regular file");
            byte[] b=new byte[513];int count=0,n;
            while(count<b.length && (n=Os.read(fd,b,count,b.length-count))>0)count+=n;
            check(count==512&&Arrays.equals(Arrays.copyOf(b,count),body()),"exact synthetic bytes");
            r.hash=hex(MessageDigest.getInstance("SHA-256").digest(Arrays.copyOf(b,count)));
            r.label=hex(Os.getxattr(p.toString(),ATTR)); // descriptive label only; not an authority
            check(Arrays.equals(r.row,snapshot(parcel.getFd())),"stable descriptor probes");
        }finally{Os.close(fd);}
        return r;
    }
    @Override public void onCreate(Bundle b){super.onCreate(b);args=b;start();}
    @Override public void onStart(){
        Bundle result=new Bundle();
        try{
            System.loadLibrary("creationprobe");
            String phase=args.getString("phase"), label=args.getString("qaLabel");
            byte[] tag=unhex(label);
            Path d=getTargetContext().getFilesDir().toPath().resolve("synthetic-witness"), a=d.resolve("staged.bin"),p=d.resolve("current.bin");
            check(Process.myUid()>=10000 && "com.studiosubtitle.creationqa".equals(getTargetContext().getPackageName()),"must be own ordinary fixture application UID");
            JSONObject j=new JSONObject().put("phase",phase).put("pid",Process.myPid()).put("uid",Process.myUid());
            if("create".equals(phase)){
                Files.createDirectory(d);make(a,tag);Read first=read(a);
                check(!Files.exists(p,NOFOLLOW_LINKS),"fresh target");Files.move(a,p,StandardCopyOption.ATOMIC_MOVE);syncDir(d);
                Read after=read(p);check(!Files.exists(a,NOFOLLOW_LINKS)&&Arrays.equals(first.row,after.row)&&first.label.equals(label)&&after.label.equals(label),"renamed original");
                j.put("before",first.json()).put("current",after.json()).put("known",compare(first.row,after.row,1)).put("unknown",compare(first.row,after.row,0));
            }else{
                check(Files.isDirectory(d,NOFOLLOW_LINKS)&&!Files.exists(a,NOFOLLOW_LINKS),"only published fixture allowed");
                long[] old=previous(args.getString("baseline"));Read pre=read(p);
                check(Arrays.equals(pre.row,old) && pre.label.equals(label),"unchanged observed original");
                if("reopen".equals(phase)){j.put("current",pre.json()).put("known",compare(old,pre.row,1)).put("unknown",compare(old,pre.row,0));}
                else if("refresh".equals(phase)){
                    // Ordinary refresh from our own fixture archive. Never loops for a
                    // particular inode, touches any app model, or uses a publication receipt.
                    Files.delete(p);make(p,unhex(pre.label));Read next=read(p);
                    check(next.hash.equals(pre.hash)&&next.label.equals(pre.label),"sample body and descriptive tag restored");
                    int verdict=compare(old,next.row,0);check(verdict==0||verdict==2,"never adopts replacement");
                    j.put("before",pre.json()).put("current",next.json()).put("unknown",verdict);
                }else throw new IllegalArgumentException("unknown phase");
            }
            result.putString("witness",j.toString());finish(Activity.RESULT_OK,result);
        }catch(Throwable t){result.putString("error",android.util.Log.getStackTraceString(t));finish(Activity.RESULT_CANCELED,result);}
    }
}
