package org.mahoyo.port;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Typeface;

/**
 * Loads the bundled Myanmar dialogue fonts.
 *
 * <p>Drop the project-owned font files into {@code res/font/} as {@code myanmar_regular.ttf}
 * (or {@code .otf}) and, optionally, {@code myanmar_italic.ttf}. They are looked up by name so
 * the app still builds without them; missing files fall back to the system Myanmar font, and a
 * missing italic is synthesized by Android from the regular face.
 */
final class MyanmarFonts {
    private static boolean loaded;
    static synchronized void load(Context context){
        if(loaded)return;loaded=true;
        Resources resources=context.getResources();
        ScriptText.fonts(font(context,resources,"myanmar_regular"),font(context,resources,"myanmar_italic"));
    }
    private static Typeface font(Context context,Resources resources,String name){
        int id=resources.getIdentifier(name,"font",context.getPackageName());
        if(id==0)return null;
        try{return resources.getFont(id);}catch(Resources.NotFoundException missing){return null;}
    }
    private MyanmarFonts(){}
}
