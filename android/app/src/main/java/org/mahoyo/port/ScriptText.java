package org.mahoyo.port;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Myanmar script support shared by dialogue, history and choices.
 *
 * <p>Text without Myanmar characters takes the exact pre-existing paths (one token per code
 * point, {@code Paint.measureText}, {@code Canvas.drawText}). Myanmar text is kept in whole
 * runs so HarfBuzz can shape syllables (pre-base vowels, medials, stacking), is wrapped only at
 * line-break opportunities, and reveals one syllable cluster at a time.
 *
 * <p>The reveal-unit rules here must stay identical to {@code RevealUnits} in
 * {@code runtime/text.cpp}: the native runtime counts visible units and this class draws them.
 */
final class ScriptText {
    // Myanmar combining marks (General_Category Mn/Mc, Unicode 15.1) plus variation selectors.
    // Keep identical to MyanmarMarks in runtime/text.cpp.
    private static final int[][] MARKS={{0x102B,0x103E},{0x1056,0x1059},{0x105E,0x1060},{0x1062,0x1064},{0x1067,0x106D},{0x1071,0x1074},{0x1082,0x108D},{0x108F,0x108F},{0x109A,0x109D},{0xA9E5,0xA9E5},{0xAA7B,0xAA7D},{0xFE00,0xFE0F}};
    static final int VIRAMA=0x1039,ASAT=0x103A,ZWSP=0x200B;
    static final Locale MYANMAR=Locale.forLanguageTag("my");

    /** Where Myanmar lines may wrap. Burmese has no spaces between words. */
    enum LineBreakPolicy {
        /** Zero-width spaces placed by translators, plus ICU's Burmese dictionary elsewhere. */
        ZWSP_DICTIONARY,
        /** ICU's Burmese dictionary only; translator zero-width spaces are ignored. */
        DICTIONARY,
        /** Any Myanmar syllable boundary (rule based), plus spaces and zero-width spaces. */
        SYLLABLE,
        /** Only zero-width spaces and ordinary spaces. */
        ZWSP_ONLY
    }
    private static volatile LineBreakPolicy policy=LineBreakPolicy.ZWSP_DICTIONARY;
    static LineBreakPolicy policy(){return policy;}
    static void policy(LineBreakPolicy value){if(value==null)throw new IllegalArgumentException("Line break policy");policy=value;}

    // ---- Character classes ----
    static boolean myanmarMark(int cp){for(int[] range:MARKS)if(cp>=range[0]&&cp<=range[1])return true;return false;}
    static boolean myanmarBlock(int cp){return (cp>=0x1000&&cp<=0x109F)||(cp>=0xA9E0&&cp<=0xA9FF)||(cp>=0xAA60&&cp<=0xAA7F);}
    static boolean myanmarLetter(int cp){return myanmarBlock(cp)&&!myanmarMark(cp);}
    static boolean hasMyanmar(CharSequence text){
        for(int i=0;i<text.length();i++){char ch=text.charAt(i);if((ch>=0x1000&&ch<=0x109F)||(ch>=0xA9E0&&ch<=0xA9FF)||(ch>=0xAA60&&ch<=0xAA7F))return true;}
        return false;
    }

    // ---- Reveal units (mirror of runtime RevealUnits) ----
    private static final class Units {
        private boolean started,joinNext;
        /** True when {@code cp} starts a new unit. */
        boolean feed(int cp){
            if(cp==ZWSP||cp==0xFEFF)return false;
            if(cp==0x200C||cp==0x200D||myanmarMark(cp)){if(cp==VIRAMA)joinNext=true;if(started)return false;started=true;return true;}
            if(joinNext&&myanmarLetter(cp)){joinNext=false;return false;}
            joinNext=false;started=true;return true;
        }
    }
    /** Reveal units in one token: code points, except Myanmar syllable clusters count once. */
    static int units(String text){
        Units units=new Units();int count=0;
        for(int i=0;i<text.length();){int cp=text.codePointAt(i);if(units.feed(cp))count++;i+=Character.charCount(cp);}
        return count;
    }
    /** The longest prefix showing exactly {@code count} units (whole clusters, never half-built). */
    static String prefix(String text,int count){
        if(count<=0)return "";
        Units units=new Units();int seen=0;
        for(int i=0;i<text.length();){int cp=text.codePointAt(i);if(units.feed(cp)&&++seen>count)return text.substring(0,i);i+=Character.charCount(cp);}
        return text;
    }
    /** Split at reveal-unit starts; leading zero-unit characters stay with the first cluster. */
    static List<String> clusters(String text){
        ArrayList<String> out=new ArrayList<>();Units units=new Units();int start=0;boolean any=false;
        for(int i=0;i<text.length();){int cp=text.codePointAt(i);if(units.feed(cp)){if(any){out.add(text.substring(start,i));start=i;}any=true;}i+=Character.charCount(cp);}
        if(start<text.length())out.add(text.substring(start));
        return out;
    }

    // ---- Line breaking ----
    /** Split a plain-text run containing Myanmar into unbreakable pieces; whitespace becomes its own piece. */
    static List<String> pieces(String run){return pieces(run,policy);}
    static List<String> pieces(String run,LineBreakPolicy rule){
        boolean[] breakBefore=new boolean[run.length()+1];
        switch(rule){
            case ZWSP_DICTIONARY:dictionary(run,breakBefore,false);break;
            case DICTIONARY:dictionary(run,breakBefore,true);break;
            case SYLLABLE:dictionary(run,breakBefore,false);syllables(run,breakBefore);break;
            case ZWSP_ONLY:spaces(run,breakBefore);break;
        }
        // Never split a syllable cluster, whatever the break source proposes.
        boolean[] clusterStart=new boolean[run.length()+1];Units units=new Units();
        for(int i=0;i<run.length();){int cp=run.codePointAt(i);clusterStart[i]=units.feed(cp);i+=Character.charCount(cp);}
        ArrayList<String> out=new ArrayList<>();int start=0;
        for(int i=1;i<=run.length();i++){
            if(i<run.length()&&!(breakBefore[i]&&clusterStart[i]))continue;
            splitTrailingSpace(run.substring(start,i),out);start=i;
        }
        return out;
    }
    private static void dictionary(String run,boolean[] breakBefore,boolean ignoreZwsp){
        // On Android, java.text.BreakIterator is backed by ICU, which has a Burmese dictionary.
        StringBuilder text=new StringBuilder();int[] map=new int[run.length()+1];
        for(int i=0;i<run.length();i++){map[text.length()]=i;if(!(ignoreZwsp&&run.charAt(i)==ZWSP))text.append(run.charAt(i));}
        map[text.length()]=run.length();
        BreakIterator iterator=BreakIterator.getLineInstance(MYANMAR);iterator.setText(text.toString());
        for(int at=iterator.next();at!=BreakIterator.DONE;at=iterator.next())if(at>0&&at<text.length())breakBefore[map[at]]=true;
        if(!ignoreZwsp)spaces(run,breakBefore);
    }
    private static void spaces(String run,boolean[] breakBefore){
        for(int i=0;i+1<run.length();i++){char ch=run.charAt(i);if(ch==ZWSP||Character.isWhitespace(ch)||Character.isSpaceChar(ch))breakBefore[i+1]=true;}
    }
    /** Break before every Myanmar syllable start (consonant not stacked, not killed by asat). */
    private static void syllables(String run,boolean[] breakBefore){
        for(int i=1;i<run.length();i++){
            int cp=run.codePointAt(i);if(!myanmarLetter(cp)||cp==0x104A||cp==0x104B)continue;
            int previous=run.codePointBefore(i);if(previous==VIRAMA||!myanmarBlock(previous))continue;
            int after=i+Character.charCount(cp);
            if(after<run.length()&&run.codePointAt(after)==ASAT)continue; // Final consonant (incl. kinzi) joins the syllable before it.
            breakBefore[i]=true;
        }
    }
    private static void splitTrailingSpace(String piece,List<String> out){
        int end=piece.length();
        while(end>0&&Character.isWhitespace(piece.charAt(end-1))&&piece.charAt(end-1)!='\n')end--;
        if(end>0)out.add(piece.substring(0,end));
        if(end<piece.length())out.add(piece.substring(end));
    }
    static boolean blank(String text){
        if(text.isEmpty())return false;
        for(int i=0;i<text.length();i++){char ch=text.charAt(i);if(!Character.isWhitespace(ch)&&!Character.isSpaceChar(ch)&&ch!=ZWSP)return false;}
        return true;
    }

    // ---- Fonts and drawing ----
    private static volatile Typeface mainRegular,mainItalic,myanmarRegular,myanmarItalic;
    private static volatile int fontRevision;
    // Created on first draw, so the text rules above stay usable without Android (importer tests).
    private static final class Serif {static final Typeface REGULAR=Typeface.create("serif",Typeface.NORMAL),ITALIC=Typeface.create("serif",Typeface.ITALIC);}
    /** Changes whenever a face changes; layout caches include it because glyph widths change too. */
    static int fontRevision(){return fontRevision;}
    /** Install the face for non-Myanmar story text; null means the system serif font. */
    static void mainFont(Typeface regular){mainRegular=regular;mainItalic=regular==null?null:Typeface.create(regular,Typeface.ITALIC);fontRevision++;}
    /** The story text face for everything except Myanmar runs. */
    static Typeface face(boolean italic){
        Typeface chosen=italic?mainItalic:mainRegular;if(chosen!=null)return chosen;
        return italic?Serif.ITALIC:Serif.REGULAR;
    }
    /** Install the Myanmar faces; null regular means the system serif fallback chain. */
    static void fonts(Typeface regular,Typeface italic){myanmarRegular=regular;myanmarItalic=italic;lineRatio=Float.NaN;fontRevision++;}
    static Typeface myanmarFace(boolean italic){
        Typeface regular=myanmarRegular;
        if(regular==null)return italic?Serif.ITALIC:Serif.REGULAR;
        if(!italic)return regular;
        Typeface slanted=myanmarItalic;
        // Without a dedicated italic file, Android synthesizes the slant (fake italic).
        return slanted!=null?slanted:Typeface.create(regular,Typeface.ITALIC);
    }
    private static boolean myanmarRun(int cp,boolean previous){
        if(myanmarBlock(cp)||cp==ZWSP||cp==0x200C||cp==0x200D||(cp>=0xFE00&&cp<=0xFE0F))return true;
        return previous&&(Character.isWhitespace(cp)||Character.isSpaceChar(cp));
    }
    /**
     * Whether a layout piece may extend the previous glyph's text so the whole line is shaped as one run.
     * Myanmar fonts position marks and stacks across syllable boundaries (GPOS), so separately drawn
     * pieces would differ from HarfBuzz's output for the same words; other scripts keep their glyphs.
     */
    static boolean continues(String previous,String piece,boolean soft){return hasMyanmar(previous)&&(soft||hasMyanmar(piece));}
    /** Advance of {@code piece} when shaped after {@code run} in the same text run. */
    static float advance(Paint paint,String run,String piece,boolean italic){return measure(paint,run+piece,italic)-measure(paint,run,italic);}
    /** Advance width, using the Myanmar face for Myanmar runs and the paint's face elsewhere. */
    static float measure(Paint paint,String text,boolean italic){
        if(!hasMyanmar(text))return paint.measureText(text);
        Typeface base=paint.getTypeface();float width=0;
        try{
            for(int start=0;start<text.length();){
                int end=runEnd(text,start);boolean myanmar=myanmarRun(text.codePointAt(start),false);
                paint.setTypeface(myanmar?myanmarFace(italic):base);width+=paint.measureText(text.substring(start,end));start=end;
            }
        }finally{paint.setTypeface(base);}
        return width;
    }
    /** Draw with per-script faces; non-Myanmar text is a single unchanged drawText call. */
    static void draw(Canvas canvas,String text,float x,float y,Paint paint,boolean italic){
        if(!hasMyanmar(text)){canvas.drawText(text,x,y,paint);return;}
        Typeface base=paint.getTypeface();
        try{
            for(int start=0;start<text.length();){
                int end=runEnd(text,start);boolean myanmar=myanmarRun(text.codePointAt(start),false);
                String run=text.substring(start,end);paint.setTypeface(myanmar?myanmarFace(italic):base);canvas.drawText(run,x,y,paint);x+=paint.measureText(run);start=end;
            }
        }finally{paint.setTypeface(base);}
    }
    private static int runEnd(String text,int start){
        boolean myanmar=myanmarRun(text.codePointAt(start),false);int i=start;
        while(i<text.length()){int cp=text.codePointAt(i);if(myanmarRun(cp,myanmar)!=myanmar)break;i+=Character.charCount(cp);}
        return i;
    }
    private static volatile float lineRatio=Float.NaN;
    /** Line advance: unchanged 1.65 em, or taller for Myanmar's stacked marks (from font metrics). */
    static float lineAdvance(float font,boolean myanmar){
        if(!myanmar)return font*1.65f;
        float ratio=lineRatio;
        if(Float.isNaN(ratio)){
            Paint probe=new Paint();probe.setTypeface(myanmarFace(false));probe.setTextSize(100);Paint.FontMetrics metrics=probe.getFontMetrics();
            float extent=(metrics.descent-metrics.ascent)/100f;ratio=Float.isFinite(extent)&&extent>0?Math.max(1.65f,Math.min(2.6f,extent*1.12f)):1.65f;lineRatio=ratio;
        }
        return font*ratio;
    }
    private ScriptText(){}
}
