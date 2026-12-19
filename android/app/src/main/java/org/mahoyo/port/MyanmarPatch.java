package org.mahoyo.port;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.*;
import org.json.JSONObject;

/**
 * Imports a Myanmar patch ZIP into the active vanilla installation.
 *
 * <p>ZIP layout (folders are ignored; only these leaf names are used as output paths):
 * <ul>
 * <li>{@code manifest.json}: {"schema":1,"language":"my","version":"…"} and optionally
 *     {"englishSha256":"…"}, the SHA-256 of the English table the translation was built from.</li>
 * <li>{@code script_text_my.ctd}: UTF-8 Unicode Burmese, one row per message, exactly as many rows
 *     as the installed {@code script_text_en.ctd}.</li>
 * <li>{@code images/<logical name>.png}, e.g. {@code images/title_titlelogo_en.cbg.png}: optional
 *     replacements, each exactly the original image's size.</li>
 * </ul>
 * Nothing is written outside {@code text/my}, {@code images/my} and two {@code meta} files. A ZIP
 * that fails validation leaves the previous overlay untouched; a failure while installing leaves
 * no overlay at all (never a half-active one).
 */
final class MyanmarPatch {
    interface Progress { void update(long done,long total)throws IOException; }
    static final class Result {
        final int rows,images;final String version;
        Result(int rows,int images,String version){this.rows=rows;this.images=images;this.version=version;}
    }
    static final String TABLE="script_text_my.ctd",MANIFEST="meta/myanmar-patch.json",INDEX="meta/language-assets.tsv";
    private static final long MAX_TEXT=64L*1024*1024,MAX_IMAGE=32L*1024*1024,MAX_TOTAL=4L*1024*1024*1024;
    private static final int MAX_ENTRIES=20000;

    static boolean installed(File root){return new File(root,"text/my/"+TABLE).isFile()&&new File(root,MANIFEST).isFile();}

    static Result apply(File root,InputStream input,Progress progress)throws Exception{
        root=root.getCanonicalFile();
        if(new File(root,"meta/game-edition.txt").isFile())throw new IOException("The Myanmar patch needs the standard (non-Korean) installation");
        File english=new File(root,"text/script_text_en.ctd");
        if(!english.isFile())throw new IOException("English text table missing from the installation");
        Map<String,int[]> dimensions=dimensions(new File(root,"meta/image-dimensions.tsv"));
        File staging=new File(root,".myanmar-staging-"+UUID.randomUUID());
        try{
            if(!new File(staging,"images").mkdirs())throw new IOException("Cannot create Myanmar staging directory");
            JSONObject manifest=null;byte[] table=null;Map<String,File> images=new TreeMap<>();
            long total=0;int count=0;byte[] buffer=new byte[1<<16];
            try(ZipInputStream zip=new ZipInputStream(new BufferedInputStream(input,1<<16),StandardCharsets.UTF_8)){
                ZipEntry entry;
                while((entry=zip.getNextEntry())!=null){
                    if(++count>MAX_ENTRIES)throw new IOException("Myanmar patch ZIP has too many entries");
                    if(entry.isDirectory())continue;
                    String path=entry.getName().replace('\\','/'),leaf=path.substring(path.lastIndexOf('/')+1),lower=leaf.toLowerCase(Locale.ROOT);
                    String folder=path.substring(0,Math.max(0,path.lastIndexOf('/'))).toLowerCase(Locale.ROOT);
                    if(lower.equals("manifest.json")){manifest=new JSONObject(new String(read(zip,64*1024,buffer),StandardCharsets.UTF_8));}
                    else if(lower.equals(TABLE)){if(table!=null)throw new IOException("Duplicate "+TABLE);table=read(zip,MAX_TEXT,buffer);total+=table.length;}
                    else if((folder.equals("images")||folder.endsWith("/images"))&&lower.endsWith(".png")){
                        String name=lower.substring(0,lower.length()-4);
                        if(!name.matches("[a-z0-9_]+\\.(mzp|cbg)"))throw new IOException("Unsupported image name: "+leaf);
                        if(images.containsKey(name))throw new IOException("Duplicate image: "+leaf);
                        int[] original=dimensions.get(name);if(original==null)throw new IOException("Not an original game image: "+name);
                        File out=new File(staging,"images/"+name+".png");long size=copy(zip,out,MAX_IMAGE,buffer);total+=size;
                        int[] actual=pngSize(out);
                        if(actual[0]!=original[0]||actual[1]!=original[1])throw new IOException(name+" must be "+original[0]+"x"+original[1]+", not "+actual[0]+"x"+actual[1]);
                        images.put(name,out);
                    }
                    if(total>MAX_TOTAL)throw new IOException("Myanmar patch ZIP is too large");
                    if(progress!=null)progress.update(count,0);
                }
            }
            if(manifest==null)throw new IOException("manifest.json missing from the Myanmar patch ZIP");
            if(manifest.optInt("schema")!=1||!"my".equals(manifest.optString("language")))throw new IOException("Not a Myanmar patch manifest");
            if(table==null)throw new IOException(TABLE+" missing from the Myanmar patch ZIP");
            String text=validateTable(table);byte[] englishBytes=Files.readAllBytes(english.toPath());
            int rows=rows(text),expected=rows(new String(englishBytes,StandardCharsets.UTF_8));
            if(rows!=expected)throw new IOException("Myanmar table has "+rows+" rows; the installed game needs exactly "+expected);
            String built=manifest.optString("englishSha256","");
            if(!built.isEmpty()&&!built.equalsIgnoreCase(sha(englishBytes)))throw new IOException("This Myanmar patch was made for a different English text version");
            Files.write(new File(staging,TABLE).toPath(),text.getBytes(StandardCharsets.UTF_8));
            install(root,staging,images.keySet(),manifest.put("rows",rows).put("images",images.size()));
            return new Result(rows,images.size(),manifest.optString("version",""));
        }finally{delete(staging);}
    }

    /** Strict UTF-8, Unicode (not Zawgyi) Burmese; returns text without a byte-order mark. */
    static String validateTable(byte[] bytes)throws IOException{
        String text;
        try{text=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();}
        catch(CharacterCodingException invalid){throw new IOException("Myanmar table is not valid UTF-8");}
        if(text.startsWith("\uFEFF"))text=text.substring(1);
        if(!ScriptText.hasMyanmar(text))throw new IOException("Myanmar table contains no Myanmar text");
        if(zawgyi(text))throw new IOException("Myanmar table looks Zawgyi-encoded; convert it to Unicode first");
        return text;
    }
    /** Zawgyi stores the E vowel (U+1031) before its consonant; Unicode never starts a syllable with it. */
    static boolean zawgyi(String text){
        int vowels=0,leading=0;
        for(int i=0;i<text.length();i++){
            if(text.charAt(i)!='\u1031')continue;vowels++;
            int previous=i==0?' ':text.charAt(i-1);
            if(!ScriptText.myanmarBlock(previous)||previous=='\u104A'||previous=='\u104B')leading++;
        }
        return leading>=5&&leading*50>vowels; // More than 2% misplaced E vowels.
    }
    /** Same row count as the native loader (std::getline). */
    static int rows(String text){if(text.isEmpty())return 0;int n=0;for(int i=0;i<text.length();i++)if(text.charAt(i)=='\n')n++;return text.charAt(text.length()-1)=='\n'?n:n+1;}

    private static void install(File root,File staging,Set<String> images,JSONObject manifest)throws IOException{
        File text=new File(root,"text/my"),art=new File(root,"images/my"),index=new File(root,INDEX),marker=new File(root,MANIFEST);
        // Uninstall the previous overlay first: the index and marker go before their files.
        Files.deleteIfExists(marker.toPath());Files.deleteIfExists(index.toPath());delete(text);delete(art);
        if(!text.mkdirs()&&!text.isDirectory())throw new IOException("Cannot create Myanmar text directory");
        Files.move(new File(staging,TABLE).toPath(),new File(text,TABLE).toPath(),StandardCopyOption.ATOMIC_MOVE);
        if(!images.isEmpty()){
            // Original art stays inside the HFA archives, so images/ may not exist yet.
            File parent=art.getParentFile();if(!parent.isDirectory()&&!parent.mkdirs())throw new IOException("Cannot create Myanmar image directory");
            Files.move(new File(staging,"images").toPath(),art.toPath(),StandardCopyOption.ATOMIC_MOVE);
        }
        StringBuilder rows=new StringBuilder("WOHLANGASSETS1\nmy\t"+TABLE+"\ttext/my/"+TABLE+"\t0\t0\n");
        for(String name:images)rows.append("my\t").append(name).append("\timages/my/").append(name).append(".png\t0\t0\n");
        atomic(index,rows.toString().getBytes(StandardCharsets.UTF_8));
        atomic(marker,manifest.toString().getBytes(StandardCharsets.UTF_8));
    }
    /** Remove the overlay (marker and index first, so a partial removal is never half-active). */
    static void remove(File root)throws IOException{
        Files.deleteIfExists(new File(root,MANIFEST).toPath());Files.deleteIfExists(new File(root,INDEX).toPath());
        delete(new File(root,"text/my"));delete(new File(root,"images/my"));
    }
    /** Logical image name to its Myanmar replacement, from the installed overlay index. */
    static Map<String,File> images(File root)throws IOException{
        Map<String,File> out=new HashMap<>();File index=new File(root,INDEX);
        if(!index.isFile()||!installed(root))return out;
        List<String> lines=Files.readAllLines(index.toPath(),StandardCharsets.UTF_8);
        for(String line:lines.subList(Math.min(1,lines.size()),lines.size())){
            String[] row=line.split("\t");
            if(row.length==5&&row[0].equals("my")&&row[1].matches("[a-z0-9_]+\\.(mzp|cbg)")&&row[2].equals("images/my/"+row[1]+".png"))out.put(row[1],new File(root,row[2]));
        }
        return out;
    }

    private static Map<String,int[]> dimensions(File file)throws IOException{
        Map<String,int[]> out=new HashMap<>();if(!file.isFile())throw new IOException("Original image sizes missing from the installation");
        List<String> lines=Files.readAllLines(file.toPath(),StandardCharsets.UTF_8);
        if(lines.isEmpty()||!lines.get(0).equals("WOH_IMAGE_DIMENSIONS1"))throw new IOException("Invalid original image sizes");
        for(String line:lines.subList(1,lines.size())){String[] row=line.trim().split("\\s+");if(row.length==3)out.put(row[0],new int[]{Integer.parseInt(row[1]),Integer.parseInt(row[2])});}
        return out;
    }
    static int[] pngSize(File file)throws IOException{
        byte[] head=new byte[24];
        try(InputStream in=new FileInputStream(file)){int at=0,n;while(at<head.length&&(n=in.read(head,at,head.length-at))>0)at+=n;if(at<head.length)throw new IOException(file.getName()+" is not a PNG");}
        byte[] signature={(byte)0x89,'P','N','G','\r','\n',0x1a,'\n'};
        for(int i=0;i<8;i++)if(head[i]!=signature[i])throw new IOException(file.getName()+" is not a PNG");
        if(head[12]!='I'||head[13]!='H'||head[14]!='D'||head[15]!='R')throw new IOException(file.getName()+" has no PNG header");
        ByteBuffer size=ByteBuffer.wrap(head,16,8);return new int[]{size.getInt(),size.getInt()};
    }
    private static byte[] read(InputStream in,long cap,byte[] buffer)throws IOException{
        ByteArrayOutputStream out=new ByteArrayOutputStream();int n;
        while((n=in.read(buffer))!=-1){if(out.size()+(long)n>cap)throw new IOException("Myanmar patch entry is too large");out.write(buffer,0,n);}
        return out.toByteArray();
    }
    private static long copy(InputStream in,File file,long cap,byte[] buffer)throws IOException{
        long size=0;int n;
        try(OutputStream out=new FileOutputStream(file)){while((n=in.read(buffer))!=-1){size+=n;if(size>cap)throw new IOException("Myanmar image is too large: "+file.getName());out.write(buffer,0,n);}}
        return size;
    }
    private static void atomic(File file,byte[] bytes)throws IOException{
        File parent=file.getParentFile();if(!parent.isDirectory()&&!parent.mkdirs())throw new IOException("Cannot create "+parent);
        File temp=new File(parent,file.getName()+".tmp");Files.write(temp.toPath(),bytes);
        Files.move(temp.toPath(),file.toPath(),StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);
    }
    static String sha(byte[] bytes)throws Exception{StringBuilder out=new StringBuilder();for(byte b:MessageDigest.getInstance("SHA-256").digest(bytes))out.append(String.format(Locale.ROOT,"%02x",b&255));return out.toString();}
    private static void delete(File file)throws IOException{
        if(!file.exists())return;
        File[] children=file.listFiles();if(children!=null)for(File child:children)if(!Files.isSymbolicLink(child.toPath()))delete(child);else Files.delete(child.toPath());
        Files.deleteIfExists(file.toPath());
    }
    private MyanmarPatch(){}
}
