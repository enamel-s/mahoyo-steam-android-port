"""Myanmar text support checks without a device.

* ScriptText reveal units, prefixes and clusters on known Burmese words.
* Line-break pieces never split a syllable cluster and rejoin to the original run.
* The tokenizer keeps non-Myanmar text one token per code point (unchanged layout).
* Randomized parity: Android token units equal the native runtime's visibleLength.

Shaping itself (HarfBuzz) is a device/Robolectric check; this host JDK has no Burmese
dictionary, so dictionary breaks are only checked for cluster safety here.
"""
import importlib.util
import json
import os
import random
import shutil
import subprocess
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "android/app/src/main/java/org/mahoyo/port"
OUT = ROOT / "build/tests/android-myanmar-check"

TEST = r"""package org.mahoyo.port;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
public class MyanmarSelfTest {
static int checks;
static void check(boolean ok,String message){checks++;if(!ok)throw new AssertionError(message);}
static int tokenUnits(String text){int n=0;for(TextOverlay.NativeTextToken token:TextOverlay.NativeTextToken.parse(text))if(!token.newline)n+=ScriptText.units(token.base);return n;}
public static void main(String[] args)throws Exception{
    // Same expectations as tests/text_tests.cpp.
    check(ScriptText.units("\u1019\u103C\u1014\u103A\u1019\u102C")==3,"medial, asat and vowel signs join their consonant");
    check(ScriptText.units("\u1000\u103B\u1031\u1038\u1007\u1030\u1038")==2,"pre-base vowel E joins its consonant");
    check(ScriptText.units("\u1021\u1004\u103A\u1039\u1002\u101C\u102D\u1015\u103A")==4,"kinzi joins the stacked consonant");
    check(ScriptText.units("\u1019\u1014\u1039\u1010\u101C\u1031\u1038")==3,"virama stacking");
    check(ScriptText.units("\u1019\u103C\u1014\u103A\u200B\u1019\u102C")==3,"ZWSP takes no reveal time");
    check(ScriptText.units("\u103Aa")==2&&ScriptText.units("日本語😀")==4,"orphan marks; scalars outside Myanmar");
    String word="\u1019\u103C\u1014\u103A\u1019\u102C";
    check(ScriptText.prefix(word,1).equals("\u1019\u103C")&&ScriptText.prefix(word,2).equals("\u1019\u103C\u1014\u103A")&&ScriptText.prefix(word,9).equals(word)&&ScriptText.prefix(word,0).isEmpty(),"prefixes are whole clusters");
    check(ScriptText.clusters(word).equals(Arrays.asList("\u1019\u103C","\u1014\u103A","\u1019\u102C")),"clusters");
    check(TextOverlay.visiblePrefix("日本語",2).equals("日本")&&TextOverlay.visiblePrefix("a😀b",2).equals("a😀"),"non-Myanmar prefixes stay code-point based");
    // Line-break policies.
    String english="\u1021\u1004\u103A\u1039\u1002\u101C\u102D\u1015\u103A";
    check(ScriptText.pieces(english,ScriptText.LineBreakPolicy.SYLLABLE).equals(Arrays.asList("\u1021\u1004\u103A\u1039\u1002","\u101C\u102D\u1015\u103A")),"syllable breaks keep kinzi with its consonant");
    check(ScriptText.pieces(word,ScriptText.LineBreakPolicy.SYLLABLE).equals(Arrays.asList("\u1019\u103C\u1014\u103A","\u1019\u102C")),"final consonant with asat stays in its syllable");
    check(ScriptText.pieces(word+"\u200B\u1005\u102C",ScriptText.LineBreakPolicy.ZWSP_ONLY).equals(Arrays.asList(word+"\u200B","\u1005\u102C")),"ZWSP-only breaks after zero-width spaces");
    check(ScriptText.pieces("\u1000 \u1001",ScriptText.LineBreakPolicy.ZWSP_ONLY).equals(Arrays.asList("\u1000"," ","\u1001")),"spaces become separate soft pieces");
    String sample="\u1019\u103C\u1014\u103A\u1019\u102C\u1005\u102C \u1021\u1004\u103A\u1039\u1002\u101C\u102D\u1015\u103A\u200B\u1019\u1014\u1039\u1010\u101C\u1031\u1038\u104B ABC";
    for(ScriptText.LineBreakPolicy rule:ScriptText.LineBreakPolicy.values()){
        List<String> pieces=ScriptText.pieces(sample,rule);check(String.join("",pieces).equals(sample),rule+" pieces rejoin");
        List<String> rejoined=new ArrayList<>();for(String piece:pieces)rejoined.addAll(ScriptText.clusters(piece));
        check(rejoined.equals(ScriptText.clusters(sample)),rule+" never splits a cluster");
    }
    // Tokenizer: unchanged for non-Myanmar text, whole runs for Myanmar.
    check(TextOverlay.NativeTextToken.parse("日本語ABC").size()==6,"non-Myanmar text stays one token per code point");
    List<TextOverlay.NativeTextToken> mixed=TextOverlay.NativeTextToken.parse("A@i"+word+"@r<"+word+"|x>");
    check(mixed.size()==3&&mixed.get(0).base.equals("A")&&!mixed.get(0).italic,"Latin before control");
    check(mixed.get(1).base.equals(word)&&mixed.get(1).italic,"Myanmar run stays whole and italic");
    check(mixed.get(2).base.equals(word)&&mixed.get(2).ruby.text.equals("x"),"Myanmar ruby base");
    TextOverlay.NativeTextToken spaced=TextOverlay.NativeTextToken.parse(word+" "+word).get(1);
    check(spaced.soft&&spaced.base.equals(" "),"inter-word space is soft");
    check(TextOverlay.NativeTextToken.parse(word).get(0).splittable(1000,10)&&TextOverlay.NativeTextToken.parse(word).get(0).clusters().size()==3,"oversized pieces split into clusters");
    // Parity with native visibleLength for the generated corpus.
    List<String> lines=Files.readAllLines(Paths.get(args[0]),StandardCharsets.UTF_8);StringBuilder out=new StringBuilder();
    for(String line:lines){String text=line.replace("\\n","\n");out.append(tokenUnits(text)).append('\n');}
    Files.write(Paths.get(args[1]),out.toString().getBytes(StandardCharsets.UTF_8));
    System.out.println("myanmar text: "+checks+" checks passed");
}}
"""

NATIVE = r"""#include "text.h"
#include <fstream>
#include <iostream>
#include <string>
int main(int argc,char** argv){
    std::ifstream in(argv[1],std::ios::binary);std::ofstream out(argv[2],std::ios::binary);std::string line;
    while(std::getline(in,line)){std::string text;for(size_t i=0;i<line.size();++i){if(line.compare(i,2,"\\n")==0){text+='\n';++i;}else text+=line[i];}out<<mahoyo::text::visibleLength(text)<<'\n';}
    return 0;
}
"""


def corpus(count=3000, seed=20261219):
    rng = random.Random(seed)
    letters = [chr(c) for c in range(0x1000, 0x102B)] + ["\u103F", "\u1040", "\u104A", "\u104B", "\u1050"]
    marks = [chr(c) for c in range(0x102B, 0x103F)] + ["\u1056", "\u105E", "\u1062", "\u1071", "\u1082", "\u109A"]
    other = ["a", "B", " ", "日", "本", "😀", "\u200B", "\u200C", "\u200D", "\u1039", "\u103A", "\uAA60", "\uA9E5", "\uAA7B"]
    controls = ["@i", "@r", "@o", "@c1", "@c5", "@z", "@a1", "<i>", "</i>", "<fr>", "\\n"]

    def plain(n):
        out = []
        for _ in range(n):
            roll = rng.random()
            out.append(rng.choice(letters) if roll < .45 else rng.choice(marks) if roll < .8 else rng.choice(other))
        return "".join(out)

    lines = []
    for _ in range(count):
        parts = []
        for _ in range(rng.randint(1, 6)):
            roll = rng.random()
            if roll < .6:
                parts.append(plain(rng.randint(1, 12)))
            elif roll < .85:
                parts.append(rng.choice(controls))
            else:
                parts.append("<" + plain(rng.randint(1, 5)) + "|" + plain(rng.randint(0, 3)) + ">")
        lines.append("".join(parts))
    return lines


def main():
    spec = importlib.util.spec_from_file_location("panel_check", ROOT / "scripts/android-panel-check.py")
    panel = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(panel)
    if OUT.exists():
        shutil.rmtree(OUT)
    OUT.mkdir(parents=True)
    art = (SOURCE / "DialogueArt.java").read_text(encoding="utf-8")
    start = art.index("    static RectF cursorBounds(")
    end = art.index("\n    }", start) + len("\n    }")
    stubs = dict(panel.STUBS)
    stubs["org/mahoyo/port/DialogueArt.java"] = stubs["org/mahoyo/port/DialogueArt.java"][:-1] + art[start:end] + "}"
    paths = []
    for name, content in stubs.items():
        path = OUT / "fake" / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(content, encoding="utf-8")
        paths.append(str(path))
    test = OUT / "MyanmarSelfTest.java"
    test.write_text(TEST, encoding="utf-8")
    lines = corpus()
    (OUT / "corpus.txt").write_text("\n".join(lines) + "\n", encoding="utf-8")
    jdk = Path(os.environ.get("JAVA_HOME", "")) / "bin"
    javac = str(jdk / "javac.exe") if (jdk / "javac.exe").exists() else "javac"
    java = str(jdk / "java.exe") if (jdk / "java.exe").exists() else "java"
    sources = [str(SOURCE / name) for name in ("TextOverlay.java", "ScriptText.java", "Viewport.java", "DisplayPrefs.java", "AmbientEdge.java")]
    subprocess.run([javac, "-encoding", "UTF-8", "-d", str(OUT / "classes"), *paths, *sources, str(test)], check=True)
    result = subprocess.run([java, "-Dfile.encoding=UTF-8", "-cp", str(OUT / "classes"), "org.mahoyo.port.MyanmarSelfTest", str(OUT / "corpus.txt"), str(OUT / "java.txt")], check=True, capture_output=True, text=True)
    print(result.stdout.strip())
    native = OUT / "native.cpp"
    native.write_text(NATIVE, encoding="utf-8")
    binary = OUT / ("native.exe" if os.name == "nt" else "native")
    subprocess.run(["clang++", "-std=c++17", "-O1", "-I", str(ROOT / "runtime"), str(native), str(ROOT / "runtime/text.cpp"), "-o", str(binary)], check=True)
    subprocess.run([str(binary), str(OUT / "corpus.txt"), str(OUT / "native.txt")], check=True)
    java_counts = (OUT / "java.txt").read_text(encoding="utf-8").split()
    native_counts = (OUT / "native.txt").read_text(encoding="utf-8").split()
    if len(java_counts) != len(lines) or java_counts != native_counts:
        bad = next(i for i, (a, b) in enumerate(zip(java_counts, native_counts)) if a != b)
        raise SystemExit(f"reveal-unit parity mismatch on line {bad}: java={java_counts[bad]} native={native_counts[bad]} text={json.dumps(lines[bad])}")
    print(f"reveal-unit parity: {len(lines)} random strings match the native runtime")


if __name__ == "__main__":
    main()
