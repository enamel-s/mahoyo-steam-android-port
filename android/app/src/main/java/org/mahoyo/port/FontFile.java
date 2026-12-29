package org.mahoyo.port;

import java.io.*;
import java.util.*;

/**
 * Minimal, bounds-checked TrueType/OpenType reader used to vet a font before the app adopts it.
 *
 * <p>Android silently substitutes another font for characters a file lacks, so drawing cannot tell
 * whether a chosen font really contains Myanmar. This reads the character map and the shaping
 * scripts from the file itself. Pure Java; collections (.ttc) use their first face, like Android.
 */
final class FontFile {
    static final long MAX_BYTES=64L*1024*1024;
    private final byte[] cmap;private final Set<String> scripts;
    private FontFile(byte[] cmap,Set<String> scripts){this.cmap=cmap;this.scripts=scripts;}

    static FontFile read(File file)throws IOException{
        try(RandomAccessFile in=new RandomAccessFile(file,"r")){
            long length=in.length();if(length<12||length>MAX_BYTES)throw new IOException("Not a supported font size");
            byte[] head=bytes(in,0,16<=length?16:12);long base=0;
            if(tag(head,0).equals("ttcf")){if(head.length<16)throw new IOException("Truncated font collection");base=u32(head,12);head=bytes(in,base,12);}
            String kind=tag(head,0);if(u32(head,0)!=0x00010000L&&!kind.equals("OTTO")&&!kind.equals("true"))throw new IOException("Not a TrueType or OpenType font");
            int tables=u16(head,4);if(tables==0||tables>512)throw new IOException("Invalid font table count");
            byte[] directory=bytes(in,base+12,tables*16),cmap=null,gsub=null;
            for(int i=0;i<tables;i++){
                String name=tag(directory,i*16);long start=u32(directory,i*16+8),size=u32(directory,i*16+12);
                if(start+size>length)throw new IOException("Truncated font file"); // Also catches interrupted downloads.
                if(!name.equals("cmap")&&!name.equals("GSUB"))continue;
                byte[] table=bytes(in,start,size);if(name.equals("cmap"))cmap=table;else gsub=table;
            }
            if(cmap==null)throw new IOException("Font has no character map");
            FontFile font=new FontFile(cmap,scripts(gsub));font.lookup(0x20); // Rejects a malformed character map now.
            return font;
        }catch(IndexOutOfBoundsException damaged){throw new IOException("Damaged font file",damaged);}
    }

    /** Whether the font itself (not a system fallback) has a glyph for this character. */
    boolean has(int codePoint){try{return lookup(codePoint);}catch(IndexOutOfBoundsException damaged){return false;}}
    private boolean lookup(int codePoint){
        int count=u16(cmap,2);
        for(int i=0;i<count;i++){
            int platform=u16(cmap,4+i*8),encoding=u16(cmap,6+i*8);
            if(platform!=0&&!(platform==3&&(encoding==1||encoding==10)))continue;
            int at=offset(u32(cmap,8+i*8)),format=u16(cmap,at);
            if(format==4&&format4(at,codePoint)||format==12&&format12(at,codePoint))return true;
        }
        return false;
    }
    /** The basic letters, vowel signs, medials and stacking sign Burmese needs. */
    boolean hasMyanmar(){
        for(int cp=0x1000;cp<=0x1021;cp++)if(!has(cp))return false;
        for(int cp:new int[]{0x102B,0x102C,0x102D,0x102F,0x1031,0x1032,0x1036,0x1037,0x1038,0x103A,0x103B,0x103C,0x103D,0x103E,0x104A,0x104B})if(!has(cp))return false;
        return true;
    }
    /**
     * Whether the font declares Unicode Myanmar shaping rules. Zawgyi fonts and incomplete Unicode
     * fonts do not, so vowels and stacked letters would be misplaced.
     */
    boolean shapesMyanmar(){return scripts.contains("mym2")||scripts.contains("mymr");}

    private boolean format4(int at,int cp){
        if(cp>0xFFFF)return false;
        int segments=u16(cmap,at+6)/2,ends=at+14,starts=ends+segments*2+2,deltas=starts+segments*2,ranges=deltas+segments*2;
        for(int i=0;i<segments;i++){
            if(cp>u16(cmap,ends+i*2))continue;
            int start=u16(cmap,starts+i*2);if(cp<start)return false;
            int delta=u16(cmap,deltas+i*2),range=u16(cmap,ranges+i*2);
            if(range==0)return((cp+delta)&0xFFFF)!=0;
            int glyph=u16(cmap,ranges+i*2+range+(cp-start)*2);return glyph!=0&&((glyph+delta)&0xFFFF)!=0;
        }
        return false;
    }
    private boolean format12(int at,int cp){
        long groups=u32(cmap,at+12);
        for(long i=0;i<groups;i++){
            int group=offset(at+16+i*12);long start=u32(cmap,group);if(cp<start)return false;
            if(cp<=u32(cmap,group+4))return u32(cmap,group+8)+cp-start!=0;
        }
        return false;
    }
    private static Set<String> scripts(byte[] gsub){
        Set<String> out=new HashSet<>();if(gsub==null||gsub.length<10)return out;
        int list=u16(gsub,4);if(list==0)return out;
        int count=u16(gsub,list);for(int i=0;i<count;i++)out.add(tag(gsub,list+2+i*6));
        return out;
    }

    private static byte[] bytes(RandomAccessFile in,long at,long size)throws IOException{
        if(at<0||size<0||at+size>in.length())throw new IOException("Truncated font file");
        byte[] out=new byte[(int)size];in.seek(at);in.readFully(out);return out;
    }
    private static int offset(long value){if(value>Integer.MAX_VALUE)throw new IndexOutOfBoundsException("Font offset");return(int)value;}
    private static int u16(byte[] data,int at){return(data[at]&255)<<8|data[at+1]&255;}
    private static long u32(byte[] data,int at){return(long)u16(data,at)<<16|u16(data,at+2);}
    private static String tag(byte[] data,int at){if(at<0||at+4>data.length)throw new IndexOutOfBoundsException("Font tag");return new String(data,at,4,java.nio.charset.StandardCharsets.ISO_8859_1);}
}
