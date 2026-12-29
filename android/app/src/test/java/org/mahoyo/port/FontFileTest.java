package org.mahoyo.port;

import static org.junit.Assert.*;
import java.io.*;
import java.nio.file.Files;
import java.util.*;
import org.junit.*;
import org.junit.rules.TemporaryFolder;

/** Synthetic fonts only: a table directory, a character map and optional shaping scripts. */
public class FontFileTest {
    @Rule public final TemporaryFolder temporary=new TemporaryFolder();
    private static final int[][] LATIN={{0x20,0x7E}},MYANMAR={{0x20,0x7E},{0x1000,0x109F}};

    private static byte[] join(Object... parts){
        try{ByteArrayOutputStream bytes=new ByteArrayOutputStream();DataOutputStream out=new DataOutputStream(bytes);
            for(Object part:parts){if(part instanceof Short)out.writeShort((Short)part);else if(part instanceof Integer)out.writeInt((Integer)part);else if(part instanceof String)out.writeBytes((String)part);else out.write((byte[])part);}
            return bytes.toByteArray();
        }catch(IOException impossible){throw new AssertionError(impossible);}
    }
    private static short s(int value){return(short)value;}
    private static byte[] format12(int[][] ranges){byte[] groups={};int glyph=1;for(int[] range:ranges){groups=join(groups,range[0],range[1],glyph);glyph+=range[1]-range[0]+1;}return join(s(12),s(0),16+groups.length,0,ranges.length,groups);}
    private static byte[] format4(int[][] ranges){
        byte[] ends={},starts={},deltas={},offsets={};int glyph=1,count=ranges.length+1;
        for(int[] range:ranges){ends=join(ends,s(range[1]));starts=join(starts,s(range[0]));deltas=join(deltas,s(glyph-range[0]));offsets=join(offsets,s(0));glyph+=range[1]-range[0]+1;}
        byte[] body=join(s(count*2),s(0),s(0),s(0),ends,s(0xFFFF),s(0),starts,s(0xFFFF),deltas,s(1),offsets,s(0));
        return join(s(4),s(body.length+6),s(0),body);
    }
    private static byte[] cmap(byte[] subtable,int encoding){return join(s(0),s(1),s(3),s(encoding),12,subtable);}
    private static byte[] gsub(String... scripts){byte[] list=join(s(scripts.length));for(String script:scripts)list=join(list,script,s(0));return join(s(1),s(0),s(10),s(0),s(0),list);}
    private static byte[] font(Object kind,int base,byte[] cmap,byte[] gsub){
        int tables=gsub==null?1:2,start=base+12+tables*16;
        byte[] head=join(kind,s(tables),s(0),s(0),s(0),"cmap",0,start,cmap.length);
        if(gsub!=null)head=join(head,"GSUB",0,start+cmap.length,gsub.length);
        return gsub==null?join(head,cmap):join(head,cmap,gsub);
    }
    private FontFile read(byte[] bytes)throws IOException{File file=temporary.newFile();Files.write(file.toPath(),bytes);return FontFile.read(file);}
    private void rejects(byte[] bytes)throws IOException{File file=temporary.newFile();Files.write(file.toPath(),bytes);assertThrows(IOException.class,()->FontFile.read(file));}

    @Test public void readsBothCharacterMapFormats()throws Exception{
        for(byte[] map:new byte[][]{cmap(format4(MYANMAR),1),cmap(format12(MYANMAR),10)}){
            FontFile font=read(font(0x00010000,0,map,gsub("latn","mym2")));
            assertTrue(font.has('A'));assertTrue(font.has(0x1000));assertTrue(font.has(0x109F));
            assertFalse(font.has(0x7F));assertFalse(font.has(0x10A0));assertFalse(font.has(0x1F600));
            assertTrue(font.hasMyanmar());assertTrue(font.shapesMyanmar());
        }
    }
    @Test public void latinFontHasNoMyanmar()throws Exception{FontFile font=read(font("OTTO",0,cmap(format4(LATIN),1),null));assertFalse(font.hasMyanmar());assertFalse(font.shapesMyanmar());}
    @Test public void partialMyanmarIsNotEnough()throws Exception{assertFalse(read(font(0x00010000,0,cmap(format4(new int[][]{{0x1000,0x1021}}),1),gsub("mym2"))).hasMyanmar());}
    @Test public void zawgyiStyleFontHasLettersButNoShaping()throws Exception{
        FontFile font=read(font(0x00010000,0,cmap(format4(MYANMAR),1),gsub("latn")));assertTrue(font.hasMyanmar());assertFalse(font.shapesMyanmar());
    }
    @Test public void rejectsTruncationInTablesItDoesNotRead()throws Exception{
        byte[] map=cmap(format4(MYANMAR),1);int start=12+2*16;
        rejects(join(0x00010000,s(2),s(0),s(0),s(0),"cmap",0,start,map.length,"glyf",0,start+map.length,5000,map,new byte[100]));
    }
    @Test public void collectionUsesItsFirstFace()throws Exception{
        byte[] header=join("ttcf",0x00010000,1,16);assertTrue(read(join(header,font(0x00010000,16,cmap(format12(MYANMAR),10),gsub("mym2")))).hasMyanmar());
    }
    @Test public void rejectsFilesThatAreNotFonts()throws Exception{
        rejects(new byte[0]);rejects("not a font at all, just text".getBytes("UTF-8"));rejects(join("wOF2",new byte[64]));rejects(join(0x00010000,s(0),new byte[20]));
    }
    @Test public void rejectsDamagedFonts()throws Exception{
        byte[] good=font(0x00010000,0,cmap(format4(MYANMAR),1),gsub("mym2"));
        for(int length=0;length<good.length;length++)rejects(Arrays.copyOf(good,length));
        // Arbitrary corruption must fail as an ordinary import error, never crash or hang.
        Random random=new Random(20);
        for(int round=0;round<3000;round++){
            byte[] damaged=good.clone();for(int i=0;i<4;i++)damaged[random.nextInt(damaged.length)]=(byte)random.nextInt(256);
            File file=new File(temporary.getRoot(),"damaged");Files.write(file.toPath(),damaged);
            try{FontFile font=FontFile.read(file);font.hasMyanmar();font.shapesMyanmar();}catch(IOException expected){}
        }
    }
}
