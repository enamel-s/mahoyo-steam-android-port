package org.mahoyo.port;

import java.util.Arrays;
import java.util.Locale;

/** Platform-independent edition, preference and primary-system-locale policy. */
final class LanguagePolicy {
    static final String AUTO="auto";
    static String[] choices(boolean korean){return choices(korean,false);}
    static String[] labels(boolean korean){return labels(korean,false);}
    // Myanmar ("my") is offered only on the vanilla edition once its patch is imported.
    static String[] choices(boolean korean,boolean myanmar){return korean?new String[]{AUTO,"ko","ja","zh-Hans","zh-Hant"}:myanmar?new String[]{AUTO,"ja","en","zh-Hans","zh-Hant","my"}:new String[]{AUTO,"ja","en","zh-Hans","zh-Hant"};}
    static String[] labels(boolean korean,boolean myanmar){return korean?new String[]{"Auto","한","日","简","繁"}:myanmar?new String[]{"Auto","日","En","简","繁","မြန်မာ"}:new String[]{"Auto","日","En","简","繁"};}
    static boolean koreanPackage(String packageName){
        if("org.mahoyo.port.kr".equals(packageName))return true;
        if("org.mahoyo.port".equals(packageName)||"org.mahoyo.port.unofficial".equals(packageName))return false;
        throw new IllegalArgumentException("Unknown game edition: "+packageName);
    }
    static String preference(boolean korean,String requested){return preference(korean,false,requested);}
    static String preference(boolean korean,boolean myanmar,String requested){return Arrays.asList(choices(korean,myanmar)).contains(requested)?requested:AUTO;}
    static String resolve(boolean korean,String requested,Locale primary){return resolve(korean,false,requested,primary);}
    static String resolve(boolean korean,boolean myanmar,String requested,Locale primary){
        String selected=preference(korean,myanmar,requested);
        if(!AUTO.equals(selected))return selected;
        String language=primary==null?"":primary.getLanguage();
        if("zh".equals(language)){
            String script=primary.getScript(),region=primary.getCountry();
            selected="Hant".equalsIgnoreCase(script)?"zh-Hant":"Hans".equalsIgnoreCase(script)?"zh-Hans":
                "TW".equalsIgnoreCase(region)||"HK".equalsIgnoreCase(region)||"MO".equalsIgnoreCase(region)?"zh-Hant":"zh-Hans";
        }else selected=language;
        return !AUTO.equals(selected)&&Arrays.asList(choices(korean,myanmar)).contains(selected)?selected:korean?"ko":"en";
    }
    static int slot(String language){switch(language){case "ja":return 0;case "en":case "ko":case "my":return 1;case "zh-Hans":return 2;case "zh-Hant":return 3;default:throw new IllegalArgumentException("Unsupported game language: "+language);}}
    static String suffix(String language){return new String[]{"ja","en","zc","zt"}[slot(language)];}
    private LanguagePolicy(){}
}
