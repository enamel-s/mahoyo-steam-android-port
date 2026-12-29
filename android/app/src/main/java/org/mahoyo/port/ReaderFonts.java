package org.mahoyo.port;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Resources;
import android.graphics.Typeface;
import android.graphics.fonts.Font;
import android.graphics.fonts.FontFamily;
import android.net.Uri;
import android.os.Build;
import java.io.*;
import java.util.UUID;

/**
 * The reader's font choices for story text: one for the main text and one for Myanmar.
 *
 * <p>Imported fonts are copied into the app's private storage. The bundled Myanmar default is
 * optional: put {@code myanmar_regular.ttf} (or {@code .otf}) and, if available,
 * {@code myanmar_italic.ttf} in {@code res/font/}. They are looked up by name so the app still
 * builds without them. Characters a font lacks always come from the phone's own fonts.
 */
final class ReaderFonts {
    enum Slot {
        MAIN("main"),MYANMAR("myanmar");
        final String id;
        Slot(String id){this.id=id;}
        String choiceKey(){return "font_"+id;}
        String fileKey(){return "font_"+id+"_file";}
        String nameKey(){return "font_"+id+"_name";}
    }
    static final String DEFAULT="default",SANS="sans",IMPORTED="imported";
    /** The file is a font, but has no usable Myanmar letters. */
    static final class NoMyanmar extends IOException { NoMyanmar(){super("Font has no Myanmar letters");} }
    private static boolean loaded;

    static synchronized void load(Context context){if(!loaded)apply(context);}
    /** Load the saved choices; anything missing or unreadable falls back to the default font. */
    static synchronized void apply(Context context){
        loaded=true;
        Typeface main=null;String choice=choice(context,Slot.MAIN);
        if(choice.equals(IMPORTED))main=open(file(context,Slot.MAIN));
        else if(choice.equals(SANS))main=Typeface.create("sans-serif",Typeface.NORMAL);
        ScriptText.mainFont(main);
        Typeface myanmar=choice(context,Slot.MYANMAR).equals(IMPORTED)?open(file(context,Slot.MYANMAR)):null;
        if(myanmar!=null)ScriptText.fonts(myanmar,null);
        else ScriptText.fonts(bundled(context,"myanmar_regular"),bundled(context,"myanmar_italic"));
    }

    static String choice(Context context,Slot slot){
        String value=prefs(context).getString(slot.choiceKey(),DEFAULT);
        if(IMPORTED.equals(value))return file(context,slot)==null?DEFAULT:IMPORTED;
        return SANS.equals(value)&&slot==Slot.MAIN?SANS:DEFAULT;
    }
    static void choose(Context context,Slot slot,String choice){prefs(context).edit().putString(slot.choiceKey(),choice).apply();apply(context);}
    /** The imported font's original file name, or null when none is stored. */
    static String importedName(Context context,Slot slot){return file(context,slot)==null?null:prefs(context).getString(slot.nameKey(),slot.id);}

    /**
     * Copy, check and select a font. The previous font stays in use if anything fails.
     * Call off the main thread, then {@link #apply} on it.
     * @return false when a Myanmar font has the letters but no Unicode shaping rules.
     */
    static boolean importFont(Context context,Slot slot,Uri uri,String name)throws IOException{
        try(InputStream input=context.getContentResolver().openInputStream(uri)){
            if(input==null)throw new IOException("Cannot read the selected font");
            return importFont(context,slot,input,name);
        }
    }
    static boolean importFont(Context context,Slot slot,InputStream input,String name)throws IOException{
        File folder=folder(context);if(!folder.isDirectory()&&!folder.mkdirs())throw new IOException("Cannot create the font folder");
        // A new name per import: the old file may still be memory-mapped by a live Typeface.
        File next=new File(folder,slot.id+"-"+UUID.randomUUID()+".font");boolean kept=false;
        try{
            try(OutputStream output=new FileOutputStream(next)){
                byte[] buffer=new byte[1<<16];long size=0;int count;
                while((count=input.read(buffer))!=-1){size+=count;if(size>FontFile.MAX_BYTES)throw new IOException("Font file is too large");output.write(buffer,0,count);}
            }
            FontFile font=FontFile.read(next);
            if(slot==Slot.MYANMAR&&!font.hasMyanmar())throw new NoMyanmar();
            if(open(next)==null)throw new IOException("Android cannot open this font");
            if(!prefs(context).edit().putString(slot.fileKey(),next.getName()).putString(slot.nameKey(),name).putString(slot.choiceKey(),IMPORTED).commit())throw new IOException("Cannot save the font choice");
            kept=true;
            File[] old=folder.listFiles((dir,file)->file.startsWith(slot.id+"-")&&!file.equals(next.getName()));
            if(old!=null)for(File file:old)file.delete();
            return slot!=Slot.MYANMAR||font.shapesMyanmar();
        }finally{if(!kept)next.delete();}
    }

    private static File folder(Context context){return new File(context.getFilesDir(),"fonts");}
    private static File file(Context context,Slot slot){
        String name=prefs(context).getString(slot.fileKey(),null);if(name==null||!name.startsWith(slot.id+"-")||name.indexOf('/')>=0)return null;
        File file=new File(folder(context),name);return file.isFile()?file:null;
    }
    private static SharedPreferences prefs(Context context){return context.getSharedPreferences("display",Context.MODE_PRIVATE);}
    private static Typeface open(File file){
        if(file==null)return null;
        try{
            // Missing characters should come from the same serif fonts the default text uses.
            if(Build.VERSION.SDK_INT>=29)return new Typeface.CustomFallbackBuilder(new FontFamily.Builder(new Font.Builder(file).build()).build()).setSystemFallback("serif").build();
            return new Typeface.Builder(file).build();
        }catch(IOException|RuntimeException unreadable){return null;}
    }
    private static Typeface bundled(Context context,String name){
        Resources resources=context.getResources();int id=resources.getIdentifier(name,"font",context.getPackageName());
        if(id==0)return null;
        try{return resources.getFont(id);}catch(Resources.NotFoundException missing){return null;}
    }
    private ReaderFonts(){}
}
