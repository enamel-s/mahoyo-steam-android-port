# Myanmar (Burmese) support

The app can display Unicode Burmese in dialogue, history and choices, using a translation patch that you import as a ZIP. The repository contains no Burmese translation, no Myanmar font and no game files.

| Part | Status |
| --- | --- |
| Shaped Burmese text, syllable-by-syllable reveal, custom fonts | Done |
| Font choice and import in Settings | Done |
| Patch ZIP import and the မြန်မာ language option | Done |
| Tool that turns a translation spreadsheet into a patch | Not started |
| App menus and settings in Burmese | Not started |
| Artwork for images with baked-in text | The importer accepts it; none has been made |
| Test on a real phone | Not done |

## Change fonts in the app

Open **Settings → Display** and scroll to the font cards. Each has a preview, and changes apply when you return to the game.

| Card | Choices | Used for |
| --- | --- | --- |
| **Story font** | Default, Sans-serif, or an imported file | All story text except Burmese |
| **Myanmar font** | Default, or an imported file | Burmese text only |

- Tap **Import a font file…** and pick a `.ttf` or `.otf` file of up to 64 MB. The app keeps its own copy, so you can delete the original.
- Each card remembers one imported font. Importing another replaces it.
- The app refuses files that aren't usable fonts, and refuses a Myanmar font without Burmese letters. The current font then stays in use.
- If a Myanmar font has the letters but no Unicode shaping rules, the app applies it and warns that it may be Zawgyi. Check the preview.
- Characters missing from a font come from the phone's own fonts. Italic text is slanted from the imported font.
- Menus and text inside images don't change. The Myanmar card isn't shown on the Korean edition.

## Bundle a default Myanmar font

A bundled font is what **Default** means on the Myanmar card. Create `android/app/src/main/res/font/` and put the files there before building the APK:

| File | Required | If missing |
| --- | --- | --- |
| `myanmar_regular.ttf` or `.otf` | No | The phone's own Myanmar font is used |
| `myanmar_italic.ttf` or `.otf` | No | Android slants the regular font |

- The names must match exactly. Android allows only lowercase letters, digits and underscores in them.
- The fonts must be Unicode fonts with OpenType shaping for Myanmar. Zawgyi fonts will not work.
- The Myanmar font is used only for Myanmar characters. Latin and Japanese text on the same line keeps the existing font.
- Line height adjusts to the font, between 1.65 and 2.6 times the text size.
- Check that the font's license allows bundling it in an app.

See [BUILDING.md](BUILDING.md) for building the APK.

## Make a patch ZIP

```text
my-patch.zip
├── manifest.json
├── script_text_my.ctd
└── images/                          optional
    └── title_titlelogo_en.cbg.png   example name
```

### manifest.json

```json
{
  "schema": 1,
  "language": "my",
  "version": "0.1",
  "englishSha256": "optional"
}
```

`schema` and `language` must be exactly as shown. `englishSha256` is the SHA-256 of the installed `script_text_en.ctd` that the translation was made from. If you include it, the patch is refused on any other version of the English text.

### script_text_my.ctd

- UTF-8 text with one message per line, in the same order as `script_text_en.ctd`.
- It must have **exactly** as many lines as the English file. The game finds messages by line number, so an added or removed line shifts everything after it.
- Leave a line in English if it isn't translated yet. Don't delete it.
- Keep the `@` control codes and `<text|reading>` tags from the original line.
- Use Unicode, not Zawgyi. The importer refuses files that look like Zawgyi.
- To suggest a line break, insert a zero-width space (U+200B). It is invisible and doesn't slow the text reveal.

### images

- Name each file after the original image plus `.png`: lowercase letters, digits and underscores, then `.mzp.png` or `.cbg.png`.
- The original image must exist in the game, and the replacement must be exactly the same size in pixels.
- Images you don't replace use the English version.

Limits: 20,000 ZIP entries, 64 MB for the text file, 32 MB per image and 4 GB in total.

## Install a patch

1. Install the game from Steam in the app. The Korean edition is not supported.
2. On the installation screen, tap **Apply a Myanmar patch ZIP**.
3. Open **Settings → Language** and choose **မြန်မာ**.

To update, import the newer ZIP in the same place. It replaces the old patch completely.

If a ZIP fails validation, the patch already installed stays in place. If it passes but the game engine can't load it, the patch is removed. The previous patch is not restored in that case, so keep your old ZIP.

## Line breaking

Burmese doesn't put spaces between words, so the app needs a rule for where lines may wrap. The final choice is still open. The rule is set by `policy` in `ScriptText.java`:

| Rule | Lines may break at |
| --- | --- |
| `ZWSP_DICTIONARY` (current default) | Zero-width spaces, spaces and Android's Burmese dictionary |
| `DICTIONARY` | Android's dictionary only; zero-width spaces are ignored |
| `SYLLABLE` | Any syllable |
| `ZWSP_ONLY` | Zero-width spaces and spaces |

No rule breaks inside a syllable, except that a word too long for a whole line is split between letter clusters.

**The dictionary rules still need checking on a phone.** The Burmese dictionary is part of Android and is missing from the desktop Java used for the tests and preview screenshots, so there the first two rules broke only at spaces.

## How it works

- **Shaping:** `ScriptText.java` passes Burmese to Android in whole runs, so stacked consonants, kinzi and vowel signs are positioned by the font. Text without Burmese takes the original path.
- **Layout:** `TextOverlay.java`, `HistoryView.java` and `ChoiceView.java` join neighbouring pieces on a line, so breaking text up for wrapping doesn't change its spacing.
- **Reveal:** a consonant and its marks appear together. `RevealUnits` in `runtime/text.cpp` and `ScriptText.Units` must count identically. Change both together, or the reveal goes out of step.
- **Fonts:** `ReaderFonts.java` stores the choices and imported files, and `FontFile.java` checks a file before it is used. Layout caches include `ScriptText.fontRevision()`, so changing the font re-measures the text.
- **Patch files:** `MyanmarPatch.java` writes to `text/my`, `images/my` and two files in `meta`. It never changes the original game files.
- **Language slot:** scripts see Myanmar as English, so language-specific scenes follow the English version.

## Tests

From the repository root:

```sh
cmake -S . -B build/host -G Ninja -DCMAKE_BUILD_TYPE=Release -DCMAKE_CXX_COMPILER=clang++
cmake --build build/host
ctest --test-dir build/host --output-on-failure
python3 scripts/android-myanmar-check.py
python3 scripts/android-panel-check.py
```

`android-myanmar-check.py` needs JDK and `clang++`. It compares the Java and C++ reveal counts on 3,000 random strings. It isn't part of `check-android.ps1` yet. `MyanmarPatchTest` covers the patch importer and `FontFileTest` covers the font checks. Both run with the app's unit tests.

### Check on a phone

- [ ] The APK builds with your fonts and uses them
- [ ] Importing a font in Settings works, and the game uses it when you go back
- [ ] A patch imports, and မြန်မာ appears in the language list
- [ ] Dialogue, history and choices are readable and don't overflow
- [ ] Lines wrap at sensible places
- [ ] Switching language during play works
- [ ] Replacement images appear
