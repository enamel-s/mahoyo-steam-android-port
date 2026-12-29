package org.mahoyo.port;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;
import org.json.JSONObject;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.zip.*;

public class MyanmarPatchTest {
 @Rule public TemporaryFolder temp=new TemporaryFolder();
 private static final String WORD="\u1019\u103C\u1014\u103A\u1019\u102C";

 private File root(boolean korean)throws Exception{
  File root=temp.newFolder();write(new File(root,"text/script_text_en.ctd"),"one\ntwo\nthree\n".getBytes(StandardCharsets.UTF_8));
  write(new File(root,"meta/image-dimensions.tsv"),"WOH_IMAGE_DIMENSIONS1\ntitle_titlelogo_en.cbg\t640\t360\nimg0001.mzp\t20\t10\n".getBytes(StandardCharsets.UTF_8));
  if(korean)write(new File(root,"meta/game-edition.txt"),"WOHEDITION1\nkorean\n".getBytes(StandardCharsets.UTF_8));
  return root;
 }
 private static void write(File file,byte[] bytes)throws IOException{file.getParentFile().mkdirs();Files.write(file.toPath(),bytes);}
 private static byte[] png(int width,int height){ByteBuffer out=ByteBuffer.allocate(33);out.put(new byte[]{(byte)0x89,'P','N','G','\r','\n',0x1a,'\n',0,0,0,13,'I','H','D','R'});out.putInt(width).putInt(height);return out.array();}
 private static byte[] zip(Map<String,byte[]> entries)throws IOException{ByteArrayOutputStream buffer=new ByteArrayOutputStream();try(ZipOutputStream out=new ZipOutputStream(buffer)){for(Map.Entry<String,byte[]> e:entries.entrySet()){out.putNextEntry(new ZipEntry(e.getKey()));out.write(e.getValue());out.closeEntry();}}return buffer.toByteArray();}
 private static Map<String,byte[]> valid(){Map<String,byte[]> entries=new LinkedHashMap<>();
  entries.put("patch/manifest.json","{\"schema\":1,\"language\":\"my\",\"version\":\"0.1\"}".getBytes(StandardCharsets.UTF_8));
  entries.put("patch/script_text_my.ctd",("\ufeff"+WORD+"\n"+WORD+"\u200B\u1005\u102C\n\u1000\u103B\u1031\u1038\n").getBytes(StandardCharsets.UTF_8));
  entries.put("patch/images/title_titlelogo_en.cbg.png",png(640,360));return entries;}
 private static String failure(File root,Map<String,byte[]> entries){try{MyanmarPatch.apply(root,new ByteArrayInputStream(zip(entries)),(d,t)->{});return null;}catch(Exception e){return e.getMessage();}}

 @Test public void validPatchInstallsTextImagesAndIndex()throws Exception{
  File root=root(false);MyanmarPatch.Result result=MyanmarPatch.apply(root,new ByteArrayInputStream(zip(valid())),(d,t)->{});
  assertEquals(3,result.rows);assertEquals(1,result.images);assertEquals("0.1",result.version);assertTrue(MyanmarPatch.installed(root));
  String table=new String(Files.readAllBytes(new File(root,"text/my/script_text_my.ctd").toPath()),StandardCharsets.UTF_8);assertTrue("BOM stripped",table.startsWith(WORD));
  List<String> index=Files.readAllLines(new File(root,"meta/language-assets.tsv").toPath(),StandardCharsets.UTF_8);
  assertEquals(Arrays.asList("WOHLANGASSETS1","my\tscript_text_my.ctd\ttext/my/script_text_my.ctd\t0\t0","my\ttitle_titlelogo_en.cbg\timages/my/title_titlelogo_en.cbg.png\t0\t0"),index);
  assertEquals(new File(root,"images/my/title_titlelogo_en.cbg.png"),MyanmarPatch.images(root).get("title_titlelogo_en.cbg"));
  assertEquals(3,new JSONObject(new String(Files.readAllBytes(new File(root,MyanmarPatch.MANIFEST).toPath()),StandardCharsets.UTF_8)).getInt("rows"));
  for(File file:root.listFiles())assertFalse("staging removed",file.getName().startsWith(".myanmar-staging"));
 }
 @Test public void reimportReplacesPreviousOverlay()throws Exception{
  File root=root(false);MyanmarPatch.apply(root,new ByteArrayInputStream(zip(valid())),(d,t)->{});
  Map<String,byte[]> textOnly=valid();textOnly.remove("patch/images/title_titlelogo_en.cbg.png");MyanmarPatch.apply(root,new ByteArrayInputStream(zip(textOnly)),(d,t)->{});
  assertFalse(new File(root,"images/my").exists());assertTrue(MyanmarPatch.images(root).isEmpty());assertTrue(MyanmarPatch.installed(root));
  MyanmarPatch.remove(root);assertFalse(MyanmarPatch.installed(root));assertFalse(new File(root,"meta/language-assets.tsv").exists());
 }
 @Test public void rowCountMustMatchTheInstalledEnglishTable()throws Exception{
  Map<String,byte[]> entries=valid();entries.put("patch/script_text_my.ctd",(WORD+"\n"+WORD+"\n").getBytes(StandardCharsets.UTF_8));
  File root=root(false);String error=failure(root,entries);assertNotNull(error);assertTrue(error,error.contains("2 rows")&&error.contains("exactly 3"));assertFalse(MyanmarPatch.installed(root));
  entries.put("patch/script_text_my.ctd",(WORD+"\n"+WORD+"\n"+WORD).getBytes(StandardCharsets.UTF_8));assertNull("missing final newline is still 3 rows",failure(root(false),entries));
 }
 @Test public void rejectsZawgyiInvalidUtf8AndNonMyanmarText()throws Exception{
  Map<String,byte[]> entries=valid();
  entries.put("patch/script_text_my.ctd","\u1031\u1000\u102C \u1031\u1019 \u1031\u1014\u1038\n\u1031\u1000 \u1031\u1001\n\u1031\u1002\n".getBytes(StandardCharsets.UTF_8));
  String error=failure(root(false),entries);assertNotNull(error);assertTrue(error,error.contains("Zawgyi"));
  entries.put("patch/script_text_my.ctd",new byte[]{(byte)0xe1,(byte)0x80,'\n','\n','\n'});error=failure(root(false),entries);assertTrue(error,error.contains("UTF-8"));
  entries.put("patch/script_text_my.ctd","a\nb\nc\n".getBytes(StandardCharsets.UTF_8));error=failure(root(false),entries);assertTrue(error,error.contains("no Myanmar"));
  assertFalse(MyanmarPatch.zawgyi(WORD+" \u1000\u103B\u1031\u1038\u1007\u1030\u1038"));
 }
 @Test public void imagesMustBeKnownOriginalsOfTheSameSize()throws Exception{
  Map<String,byte[]> entries=valid();entries.put("patch/images/title_titlelogo_en.cbg.png",png(641,360));
  String error=failure(root(false),entries);assertTrue(error,error.contains("640x360"));
  entries=valid();entries.put("patch/images/unknown.mzp.png",png(1,1));error=failure(root(false),entries);assertTrue(error,error.contains("Not an original"));
  File root=root(false);entries=valid();entries.put("patch/images/../../evil.mzp.png",png(20,10));assertNull("entries outside an images folder are ignored",failure(root,entries));
  assertFalse(new File(root.getParentFile(),"evil.mzp.png").exists());assertFalse(new File(root,"images/my/evil.mzp.png").exists());
  entries=valid();entries.put("images/Bad-Name.png",png(1,1));error=failure(root(false),entries);assertTrue(error,error.contains("Unsupported image name"));
  entries=valid();entries.put("images/img0001.mzp.png","not a png at all, padded".getBytes(StandardCharsets.UTF_8));error=failure(root(false),entries);assertTrue(error,error.contains("not a PNG"));
 }
 @Test public void manifestEditionAndEnglishVersionAreChecked()throws Exception{
  Map<String,byte[]> entries=valid();entries.remove("patch/manifest.json");assertTrue(failure(root(false),entries).contains("manifest.json"));
  entries=valid();entries.put("patch/manifest.json","{\"schema\":1,\"language\":\"ko\"}".getBytes(StandardCharsets.UTF_8));assertTrue(failure(root(false),entries).contains("Not a Myanmar"));
  entries=valid();entries.put("patch/manifest.json","{\"schema\":1,\"language\":\"my\",\"englishSha256\":\"00\"}".getBytes(StandardCharsets.UTF_8));assertTrue(failure(root(false),entries).contains("different English"));
  File root=root(false);String sha=MyanmarPatch.sha(Files.readAllBytes(new File(root,"text/script_text_en.ctd").toPath()));
  entries.put("patch/manifest.json",("{\"schema\":1,\"language\":\"my\",\"englishSha256\":\""+sha+"\"}").getBytes(StandardCharsets.UTF_8));assertNull(failure(root,entries));
  File korean=root(true);assertTrue(failure(korean,valid()).contains("non-Korean"));assertFalse(MyanmarPatch.installed(korean));
 }
 @Test public void rowsMatchNativeGetline(){assertEquals(0,MyanmarPatch.rows(""));assertEquals(1,MyanmarPatch.rows("\n"));assertEquals(2,MyanmarPatch.rows("a\nb"));assertEquals(2,MyanmarPatch.rows("a\nb\n"));assertEquals(3,MyanmarPatch.rows("a\n\nb"));}
}
