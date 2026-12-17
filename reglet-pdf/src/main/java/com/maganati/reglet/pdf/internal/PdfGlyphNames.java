package com.maganati.reglet.pdf.internal;

import java.text.Normalizer;
import java.util.HashMap;
import java.util.Map;

/**
 * Adobe glyph names to Unicode for fonts whose {@code /Encoding} lists {@code /Differences} (LaTeX and dvips output).
 * A subset of the Adobe Glyph List; unknown names give {@code null}.
 */
public final class PdfGlyphNames {
    private static final Map<String, String> NAMES = build();
    private static final String[][] ACCENTS = {
        {"grave", "̀"}, {"acute", "́"}, {"circumflex", "̂"}, {"tilde", "̃"}, {"macron", "̄"},
        {"breve", "̆"}, {"dotaccent", "̇"}, {"dieresis", "̈"}, {"ring", "̊"}, {"hungarumlaut", "̋"},
        {"caron", "̌"}, {"cedilla", "̧"}, {"ogonek", "̨"},
    };

    private PdfGlyphNames() {}

    public static String toUnicode(String name) {
        String text = NAMES.get(name);
        if (text != null) {
            return text;
        }
        if (name.length() == 1) {
            return name;
        }
        if (name.startsWith("uni") && name.length() >= 7 && name.substring(3, 7).chars().allMatch(c -> Character.digit(c, 16) >= 0)) {
            int code = Integer.parseInt(name.substring(3, 7), 16);
            if (code < Character.MIN_SURROGATE || code > Character.MAX_SURROGATE) {
                return String.valueOf((char) code);
            }
        }
        // A letter with an accent: Aacute, odieresis, ccedilla ...
        for (String[] accent : ACCENTS) {
            char first = name.charAt(0);
            if (name.length() == accent[0].length() + 1 && ((first >= 'a' && first <= 'z') || (first >= 'A' && first <= 'Z'))
                    && name.endsWith(accent[0])) {
                return Normalizer.normalize(first + accent[1], Normalizer.Form.NFC);
            }
        }
        return null;
    }

    private static Map<String, String> build() {
        Map<String, String> map = new HashMap<>();
        String[] pairs = {
            "space", " ", "exclam", "!", "quotedbl", "\"", "numbersign", "#", "dollar", "$", "percent", "%",
            "ampersand", "&", "quoteright", "’", "quoteleft", "‘", "quotesingle", "'", "parenleft", "(",
            "parenright", ")", "asterisk", "*", "plus", "+", "comma", ",", "hyphen", "-", "period", ".",
            "slash", "/", "colon", ":", "semicolon", ";", "less", "<", "equal", "=", "greater", ">",
            "question", "?", "at", "@", "bracketleft", "[", "backslash", "\\", "bracketright", "]",
            "asciicircum", "^", "underscore", "_", "grave", "`", "braceleft", "{", "bar", "|", "braceright", "}",
            "asciitilde", "~", "tilde", "~", "dieresis", "¨", "acute", "´", "circumflex", "^",
            "zero", "0", "one", "1", "two", "2", "three", "3", "four", "4", "five", "5", "six", "6",
            "seven", "7", "eight", "8", "nine", "9",
            "ff", "ff", "fi", "fi", "fl", "fl", "ffi", "ffi", "ffl", "ffl", "dotlessi", "i", "dotlessj", "j",
            "germandbls", "ß", "ae", "æ", "AE", "Æ", "oe", "œ", "OE", "Œ",
            "oslash", "ø", "Oslash", "Ø", "aring", "å", "Aring", "Å",
            "endash", "–", "emdash", "—", "quotedblleft", "“", "quotedblright", "”",
            "quotesinglbase", "‚", "quotedblbase", "„", "guillemotleft", "«", "guillemotright", "»",
            "bullet", "•", "ellipsis", "…", "dagger", "†", "daggerdbl", "‡", "section", "§",
            "paragraph", "¶", "degree", "°", "copyright", "©", "registered", "®",
            "minus", "−", "plusminus", "±", "minusplus", "∓", "multiply", "×", "divide", "÷",
            "periodcentered", "·", "asteriskmath", "∗", "lessequal", "≤", "greaterequal", "≥",
            "notequal", "≠", "approxequal", "≈", "equivalence", "≡", "similar", "∼",
            "proportional", "∝", "infinity", "∞", "integral", "∫", "summation", "∑",
            "product", "∏", "radical", "√", "partialdiff", "∂", "nabla", "∇", "element", "∈",
            "emptyset", "∅", "universal", "∀", "existential", "∃", "logicaland", "∧",
            "logicalor", "∨", "logicalnot", "¬", "union", "∪", "intersection", "∩",
            "propersubset", "⊂", "propersuperset", "⊃", "reflexsubset", "⊆", "reflexsuperset", "⊇",
            "arrowleft", "←", "arrowright", "→", "arrowup", "↑", "arrowdown", "↓",
            "arrowboth", "↔", "arrowdblleft", "⇐", "arrowdblright", "⇒", "arrowdblboth", "⇔",
            "prime", "′", "aleph", "ℵ", "circleplus", "⊕", "circlemultiply", "⊗",
            "angbracketleft", "⟨", "angbracketright", "⟩", "floorleft", "⌊", "floorright", "⌋",
            "ceilingleft", "⌈", "ceilingright", "⌉", "bardbl", "‖", "lessmuch", "≪",
            "greatermuch", "≫", "epsilon1", "ε", "theta1", "ϑ", "phi1", "ϕ", "rho1", "ϱ",
            "sigma1", "ς", "omega1", "ϖ", "pi1", "ϖ", "Euro", "€", "sterling", "£",
            "yen", "¥", "cent", "¢", "trademark", "™", "onehalf", "½", "onequarter", "¼",
            "threequarters", "¾", "mu1", "µ",
        };
        for (int index = 0; index < pairs.length; index += 2) {
            map.put(pairs[index], pairs[index + 1]);
        }
        String[] lower = {"alpha", "beta", "gamma", "delta", "epsilon", "zeta", "eta", "theta", "iota", "kappa", "lambda", "mu", "nu", "xi",
            "omicron", "pi", "rho", "sigma", "tau", "upsilon", "phi", "chi", "psi", "omega"};
        String lowerLetters = "αβγδεζηθικλμνξοπρστυφχψω";
        String capitals = "ΑΒΓΔΕΖΗΘΙΚΛΜΝΞΟΠΡΣΤΥΦΧΨΩ";
        for (int index = 0; index < lower.length; index++) {
            map.put(lower[index], String.valueOf(lowerLetters.charAt(index)));
            map.put(Character.toUpperCase(lower[index].charAt(0)) + lower[index].substring(1), String.valueOf(capitals.charAt(index)));
        }
        map.put("Delta", "Δ"); // not the increment sign U+2206
        map.put("Omega", "Ω");
        return map;
    }
}
