package com.studiosubtitle;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;

/** Fixed synthetic peer, strict independent returned validator. No redirects or arbitrary source. */
final class OwnedFixtureHeaders {
    static final String TAG="\"qa-version-A\"";
    static final long TOTAL=24607;
    private static final Pattern RANGE=Pattern.compile("bytes ([0-9]+)-([0-9]+)/([0-9]+)");
    private static final Pattern DECIMAL=Pattern.compile("[0-9]+");
    static void need(boolean valid,String reason)throws IOException{
        if(!valid)throw new IOException("Fixture response held: "+reason);
    }
    private static String single(Map<String,List<String>> fields,String name)throws IOException{
        String value=null;boolean found=false;
        for(var h:fields.entrySet()){
            if(!name.equalsIgnoreCase(h.getKey()))continue;
            need(!found && h.getValue()!=null && h.getValue().size()==1 && h.getValue().get(0)!=null,"duplicate or absent "+name);
            value=h.getValue().get(0);found=true;
        }
        return value;
    }
    private static void encoding(Map<String,List<String>> fields)throws IOException{
        String enc=single(fields,"Content-Encoding"),type=single(fields,"Content-Type");
        need(enc==null || "identity".equalsIgnoreCase(enc),"encoding");
        need(type==null || !type.toLowerCase(Locale.ROOT).startsWith("multipart/"),"multipart");
    }
    static String first(int status,Map<String,List<String>> fields)throws IOException{
        need(status==200,"first status");encoding(fields);
        String tag=single(fields,"ETag");
        need(TAG.equals(tag),"first validator");
        need(Long.toString(TOTAL).equals(single(fields,"Content-Length")) &&
            single(fields,"Content-Range")==null && single(fields,"Transfer-Encoding")==null,"first extent");
        return tag;
    }
    static String first(HttpURLConnection c)throws IOException{
        return first(c.getResponseCode(),c.getHeaderFields());
    }
    static void suffix(HttpURLConnection c,long offset,String tag)throws IOException{
        suffix(c.getResponseCode(), c.getHeaderFields(), offset, tag);
    }
    private static void suffix(int code,Map<String,List<String>> fields,long offset,String tag)throws IOException{
        need(offset>0 && offset<TOTAL && TAG.equals(tag),"receipt");
        need(code==206,"suffix status");
        need(tag.equals(single(fields,"ETag")),"returned validator");
        encoding(fields);
        String value=single(fields,"Content-Range");Matcher m=RANGE.matcher(value==null?"":value);
        try{
            need(m.matches() && Long.parseLong(m.group(1))==offset && Long.parseLong(m.group(2))==TOTAL-1 &&
                Long.parseLong(m.group(3))==TOTAL,"range");
            String len=single(fields,"Content-Length"),transfer=single(fields,"Transfer-Encoding");
            need(transfer==null || (len==null && "chunked".equalsIgnoreCase(transfer)),"transfer encoding");
            if(len!=null)need(DECIMAL.matcher(len).matches() && Long.parseLong(len)==TOTAL-offset,"suffix length");
        }catch(NumberFormatException e){throw new IOException("overflowing extent",e);}
    }
    // Read a bounded literal HTTP/1.x header without buffered body prefetch. Socket read
    // timeouts are recoverable for raw payload reads, unlike platform HTTP implementations.
    static String first(InputStream in)throws IOException{
        return accept(in,0,null);
    }
    static String accept(InputStream in,long start,String tag)throws IOException{
        int code=start==0?200:206;
        String status=line(in);need(status.matches("HTTP/1\\.[01] "+code+"(?: [ -~]*)?"),"status line");
        Map<String,List<String>> fields=new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        int bytes=status.length()+2;
        while(true){
            String l=line(in);bytes+=l.length()+2;need(bytes<=16384,"header budget");
            if(l.isEmpty())break;
            int colon=l.indexOf(':');need(colon>0,"header field");
            String name=l.substring(0,colon);need(name.matches("[A-Za-z0-9!#$%&'*+.^_`|~-]+"),"header name");
            String value=l.substring(colon+1).trim();
            fields.computeIfAbsent(name,k->new ArrayList<>()).add(value);
        }
        if(start==0){need(tag==null,"fresh validator");return first(200,fields);}
        suffix(code,fields,start,tag);
        // This deliberately tiny raw reader handles literal fixed-length bytes only.
        // Never interpret chunk framing, a redirect, or an unknown-length body as model data.
        need(single(fields,"Transfer-Encoding")==null && Long.toString(TOTAL-start).equals(single(fields,"Content-Length")),"fixed suffix extent");
        return tag;
    }
    private static String line(InputStream in)throws IOException{
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        while(out.size()<4096){
            int b=in.read();
            if(b=='\r'){
                need(in.read()=='\n',"header line ending");return out.toString(StandardCharsets.US_ASCII.name());
            }
            need(b=='\t' || (b>=32 && b<=126),"header character");
            out.write(b);
        }
        throw new IOException("Fixture header too long");
    }
}
