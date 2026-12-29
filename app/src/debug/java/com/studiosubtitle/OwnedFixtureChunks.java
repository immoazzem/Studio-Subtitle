package com.studiosubtitle;

import android.database.Cursor;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteDatabaseCorruptException;
import android.database.sqlite.SQLiteException;
import android.os.StatFs;
import android.os.Build;
import android.system.Os;
import android.system.StructStat;
import android.util.Log;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.util.*;

/** Debug-only 24,607-byte, private fixture primitive, NOT a downloadable-model implementation.
 * There is no model-file/candidate path argument to verify or release. Only original bounded
 * chunks inside the closed generation's own SQLite store count. Same-UID deliberate forgery,
 * rollback of a whole same-generation store or power failure is outside this spike.
 */
final class OwnedFixtureChunks {
    static final String NAME="chunks.sqlite";
    static final int CHUNK=4096, FIXTURE=24607, MAX_ROWS=256;
    static final long FILE_ALLOWANCE=512*1024, NEED=(32L<<20)+2*FILE_ALLOWANCE;
    static final class Space extends IOException {final long need=NEED;Space(){super("tiny SQLite planning threshold");}}
    static final class Reject extends IOException {Reject(String m){super(m);}}
    static void need(boolean b,String why)throws IOException{if(!b)throw new Reject(why);}
    static class Receipt {
        final long count;final String tag,stream;
        Receipt(long n,String t,String id){count=n;tag=t;stream=id;}
    }
    static boolean strong(String s){return s!=null && s.length()<=512 && s.matches("\"[!#-~\\x80-\\xff]*\"");}
    private static void inventory(BoundModelJob j,boolean present)throws IOException {
        Set<String>want=new HashSet<>();want.add("writer.lock");if(present)want.add(NAME);
        try(DirectoryStream<Path> entries=Files.newDirectoryStream(j.dir)){
            for(Path f:entries)need(want.remove(f.getFileName().toString()),"unknown or unsettled entry");
        }
        need(want.isEmpty(),"missing store");
        if(present){
            var a=ExclusiveTransferSlot.attributes(j.dir.resolve(NAME));
            need(a!=null && a.isRegularFile() && a.size()>0 && a.size()<=FILE_ALLOWANCE,"invalid store file");
        }
    }
    static void admit(BoundModelJob j,long ceiling,boolean present)throws IOException {
        inventory(j,present);
        if(Math.min(sample(j.dir,"admission"),ceiling)<NEED)throw new Space();
    }
    // Report actual StatFs for the noBackup volume and measured st_size/st_blocks, including
    // while the rollback journal is open. A measurement or planning floor reserves no disk.
    static long sample(Path dir,String label)throws IOException {
        try {
            StatFs fs=new StatFs(dir.toString());long free=fs.getAvailableBytes(),block=fs.getBlockSizeLong();
            long dev=Os.lstat(dir.toString()).st_dev;need(block>0 && free>=0,"unknown capacity");
            StringBuilder s=new StringBuilder(label+" free="+free+" block="+block+" need="+NEED);
            for(String name:new String[]{NAME,NAME+"-journal",NAME+"-wal",NAME+"-shm"}){
                Path f=dir.resolve(name);var attrs=ExclusiveTransferSlot.attributes(f);long logical=0,alloc=0;
                if(attrs!=null){need(attrs.isRegularFile(),"unexpected SQLite sidecar");
                    StructStat st=Os.lstat(f.toString());need(st.st_dev==dev,"different volume");
                    logical=st.st_size;alloc=Math.multiplyExact(st.st_blocks,512L);
                    need(alloc>=0 && alloc<=FILE_ALLOWANCE && logical>=0 && logical<=FILE_ALLOWANCE,"fixture file budget");
                    need(!name.endsWith("-wal") && !name.endsWith("-shm"),"unexpected WAL");
                }
                s.append(" ").append(name).append("=").append(logical).append("/").append(alloc);
            }
            Log.i("OwnedFixtureQA","SPACE "+s);return free;
        }catch(android.system.ErrnoException|ArithmeticException e){throw new IOException("inconclusive file allocation",e);}
    }
    private static SQLiteDatabase connect(Path path,boolean fresh)throws IOException {
        // The named SQLite mode constants exist from API 33. A privately armed QA
        // fixture must hold on older systems, not choose a weaker database mode.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU)
            throw new Reject("local SQLite fixture requires Android 13 or later");
        var a=ExclusiveTransferSlot.attributes(path);need(a!=null && a.isRegularFile(),"missing or nonregular DB");
        int flags=SQLiteDatabase.OPEN_READWRITE|SQLiteDatabase.NO_LOCALIZED_COLLATORS;
        if(fresh)flags|=SQLiteDatabase.CREATE_IF_NECESSARY;
        var params=new SQLiteDatabase.OpenParams.Builder().setOpenFlags(flags)
            .setJournalMode(SQLiteDatabase.JOURNAL_MODE_DELETE).setSynchronousMode(SQLiteDatabase.SYNC_MODE_FULL)
            .setErrorHandler(db->{throw new SQLiteDatabaseCorruptException("damaged fixture kept, not deleted");}).build();
        SQLiteDatabase db=null;
        try{
            db=SQLiteDatabase.openDatabase(path.toFile(),params);
            need("delete".equalsIgnoreCase(DatabaseUtils.stringForQuery(db,"PRAGMA journal_mode",null)),"journal mode");
            need(DatabaseUtils.longForQuery(db,"PRAGMA synchronous",null)==2,"sync mode");
            long page=DatabaseUtils.longForQuery(db,"PRAGMA page_size",null);need(page>0 && FILE_ALLOWANCE/page>8,"page size");
            if(fresh)need(DatabaseUtils.longForQuery(db,"PRAGMA max_page_count="+FILE_ALLOWANCE/page,null)==FILE_ALLOWANCE/page,"page ceiling");
            return db;
        }catch(IOException|RuntimeException e){if(db!=null)db.close();throw new IOException("cannot open exact private SQLite DB",e);}
    }
    static SQLiteDatabase connectExisting(Path path)throws IOException{return connect(path,false);}
    static SQLiteDatabase create(BoundModelJob j)throws IOException {
        inventory(j,false);Path p=j.dir.resolve(NAME);
        Files.createFile(p,PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        return connect(p,true);
    }
    static void schema(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE receipt(k INTEGER PRIMARY KEY CHECK(k=1),identity TEXT NOT NULL,stream TEXT NOT NULL,tag TEXT NOT NULL,prefix INTEGER NOT NULL,psum TEXT NOT NULL,phase INTEGER NOT NULL CHECK(phase IN (1,2)),original INTEGER NOT NULL,osum TEXT NOT NULL)");
        db.execSQL("CREATE TABLE chunk(pos INTEGER PRIMARY KEY CHECK(pos>=0),kind TEXT NOT NULL CHECK(kind IN ('P','R')),stream TEXT NOT NULL,body BLOB NOT NULL CHECK(length(body) BETWEEN 1 AND 4096),proof TEXT NOT NULL)");
        db.execSQL("PRAGMA user_version=2");
    }
    // Caller has already verified the partial receipt under this same write transaction.
    // SQLite rolls these DDL changes and the receipt/row append back together on failure.
    // An inspection alone never migrates a stored generation.
    static void ensureCurrentForAppend(SQLiteDatabase db)throws IOException {
        need(db.inTransaction(),"schema upgrade without write transaction");
        int version=db.getVersion();
        need(version==1 || version==2,"unknown schema");
        if(version==2)return;
        need(DatabaseUtils.longForQuery(db,"SELECT count(*) FROM receipt WHERE k=1 AND phase=1",null)==1,
            "only verified partial receipt can migrate");
        db.execSQL("ALTER TABLE receipt ADD COLUMN original INTEGER NOT NULL DEFAULT 0");
        db.execSQL("ALTER TABLE receipt ADD COLUMN osum TEXT NOT NULL DEFAULT ''");
        db.execSQL("UPDATE receipt SET original=prefix,osum=psum");
        db.execSQL("PRAGMA user_version=2");
    }
    static String digest(String identity,String stream,String kind,long pos,byte[] body){
        MessageDigest h=BoundModelJob.sha();
        h.update((identity+"\n"+stream+"\n"+kind+"\n"+pos+"\n").getBytes(StandardCharsets.US_ASCII));h.update(body);
        return BoundModelJob.hex(h.digest());
    }
    static void put(SQLiteDatabase db,String id,String stream,String role,long pos,byte[] buf,int n)throws IOException {
        need(db.inTransaction() && n>0 && n<=CHUNK && pos>=0 && pos+n<=FIXTURE,"chunk bounds");
        byte[] data=Arrays.copyOf(buf,n);
        db.execSQL("INSERT INTO chunk(pos,kind,stream,body,proof) VALUES(?,?,?,?,?)",
            new Object[]{pos,role,stream,data,digest(id,stream,role,pos,data)});
    }
    static Receipt verify(SQLiteDatabase db,UUID g,BoundModelJob.Spec spec,boolean terminal)throws IOException{
        return verify(db,g,spec,terminal,null);
    }
    // A rolling digest receives the verified durable representation in byte order, only
    // after all checks have passed. The fixture size bounds this temporary buffer.
    static Receipt verify(SQLiteDatabase db,UUID g,BoundModelJob.Spec spec,boolean terminal,MessageDigest seed)throws IOException{
        return verify(db,g,spec,terminal,seed,null);
    }
    private static Receipt verify(SQLiteDatabase db,UUID g,BoundModelJob.Spec spec,boolean terminal,
                                  MessageDigest seed,OutputStream copy)throws IOException{
        int version=db.getVersion();
        need(spec.total==FIXTURE && (version==1 || version==2),"wrong schema or extent");
        String id=spec.identity(g),stream,tag,psum,osum;long prefix,original,count;
        String selected=version==1?"prefix,psum":"original,osum";
        try(Cursor c=db.rawQuery("SELECT k,identity,stream,tag,prefix,psum,phase,"+selected+
            ",typeof(prefix),typeof("+ (version==1?"prefix":"original") +"),typeof(phase) FROM receipt",null)){
            need(c.moveToFirst() && c.getLong(0)==1 && id.equals(c.getString(1)),"wrong generation or model");
            stream=c.getString(2);tag=c.getString(3);prefix=c.getLong(4);psum=c.getString(5);
            original=c.getLong(7);osum=c.getString(8);
            need(stream!=null && stream.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}") &&
                OwnedFixtureHeaders.TAG.equals(tag) && original>0 && original<=prefix &&
                prefix>0 && prefix<=spec.total && psum!=null && psum.matches("[0-9a-f]{64}") &&
                osum!=null && osum.matches("[0-9a-f]{64}") &&
                "integer".equals(c.getString(9)) && "integer".equals(c.getString(10)) &&
                "integer".equals(c.getString(11)) &&
                c.getLong(6)==(terminal?2:1) && !c.moveToNext(),"wrong receipt state");
        }
        // Legacy receipts always recorded the initial GET prefix, even on completion.
        // Current receipts record exactly the durable count at every checkpoint.
        need(version==1 ? prefix<spec.total : (terminal?prefix==spec.total:prefix<spec.total),
            "receipt extent does not match phase");
        count=terminal?spec.total:prefix;
        long pos=0;int rows=0;MessageDigest all=BoundModelJob.sha(),first=BoundModelJob.sha();
        ByteArrayOutputStream verified=seed==null?null:new ByteArrayOutputStream(FIXTURE);
        try(Cursor c=db.rawQuery("SELECT pos,kind,stream,length(body),CASE WHEN typeof(body)='blob' AND length(body) BETWEEN 1 AND 4096 THEN body END,proof FROM chunk ORDER BY pos",null)){
            while(c.moveToNext()){
                String kind=pos<original?"P":"R";int n=c.getInt(3);
                need(++rows<=MAX_ROWS && c.getLong(0)==pos && kind.equals(c.getString(1)) &&
                    stream.equals(c.getString(2)) && !c.isNull(4) && n>0 && n<=CHUNK &&
                    n<=(pos<original?original:count)-pos,"noncontiguous, substituted or oversized chunk");
                byte[] body=c.getBlob(4);need(body.length==n && digest(id,stream,kind,pos,body).equals(c.getString(5)),"chunk receipt");
                if(pos<original)first.update(body);
                all.update(body);
                if(copy!=null)copy.write(body); // one checked, bounded row at a time into an unpublished sibling
                if(verified!=null)verified.write(body,0,n);pos+=n;
            }
        }
        need(pos==count && BoundModelJob.hex(first.digest()).equals(osum),"original prefix");
        String whole=BoundModelJob.hex(all.digest());
        if(version==2)need(whole.equals(psum),"durable checkpoint digest");
        if(terminal)need(whole.equals(spec.pin),"whole pin");
        if(seed!=null)seed.update(verified.toByteArray());
        return new Receipt(count,tag,stream);
    }
    static void copyTerminal(BoundModelJob job,UUID g,BoundModelJob.Spec spec,OutputStream out)throws IOException {
        inventory(job,true);
        try(SQLiteDatabase db=connectExisting(job.dir.resolve(NAME))){
            db.beginTransaction();
            try{
                need("ok".equals(DatabaseUtils.stringForQuery(db,"PRAGMA quick_check",null)),"DB integrity");
                verify(db,g,spec,true,null,out);
                db.setTransactionSuccessful();
            }finally{db.endTransaction();}
        }catch(SQLiteException e){throw new IOException("unreadable terminal fixture",e);}
    }
    static Receipt closed(BoundModelJob job,UUID g,BoundModelJob.Spec s,boolean terminal)throws IOException {
        inventory(job,true);
        try(SQLiteDatabase db=connectExisting(job.dir.resolve(NAME))){
            need("ok".equals(DatabaseUtils.stringForQuery(db,"PRAGMA quick_check",null)),"DB integrity");
            return verify(db,g,s,terminal);
        }catch(SQLiteException e){throw new IOException("unreadable stored job",e);}
    }
    static long inspect(BoundModelJob job,UUID g,BoundModelJob.Spec s)throws IOException {
        inventory(job,true);
        try(SQLiteDatabase db=connectExisting(job.dir.resolve(NAME))){
            need("ok".equals(DatabaseUtils.stringForQuery(db,"PRAGMA quick_check",null)),"DB integrity");
            long phase=DatabaseUtils.longForQuery(db,"SELECT phase FROM receipt WHERE k=1",null);
            need(phase==1 || phase==2,"wrong receipt phase");
            Receipt receipt=verify(db,g,s,phase==2);
            return phase==2?s.total:receipt.count;
        }catch(SQLiteException e){throw new IOException("unreadable stored job",e);}
    }
}
