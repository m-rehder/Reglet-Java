package com.maganati.reglet.imaging;

import java.util.HashMap;
import java.util.Map;

/**
 * The standard encodings of PDF simple fonts (ISO 32000-1, annex D), the CFF standard strings (CFF spec, appendix A)
 * and the code points of their glyph names. Generated from the data of fontTools (MIT) and the Adobe Glyph List
 * (BSD); see THIRD-PARTY-NOTICES.md.
 */
final class FontEncodings {
    /** StandardEncoding: a glyph name per code. */
    static final String[] STANDARD = {
        ".notdef", ".notdef", ".notdef", ".notdef", ".notdef", ".notdef", ".notdef", ".notdef", ".notdef", ".notdef",
        ".notdef", ".notdef", ".notdef", ".notdef", ".notdef", ".notdef", ".notdef", ".notdef", ".notdef", ".notdef",
        ".notdef", ".notdef", ".notdef", ".notdef", ".notdef", ".notdef", ".notdef", ".notdef", ".notdef", ".notdef",
        ".notdef", ".notdef", "space", "exclam", "quotedbl", "numbersign", "dollar", "percent", "ampersand", "quoteright",
        "parenleft", "parenright", "asterisk", "plus", "comma", "hyphen", "period", "slash", "zero", "one",
        "two", "three", "four", "five", "six", "seven", "eight", "nine", "colon", "semicolon",
        "less", "equal", "greater", "question", "at", "A", "B", "C", "D", "E",
        "F", "G", "H", "I", "J", "K", "L", "M", "N", "O",
        "P", "Q", "R", "S", "T", "U", "V", "W", "X", "Y",
        "Z", "bracketleft", "backslash", "bracketright", "asciicircum", "underscore", "quoteleft", "a", "b", "c",
        "d", "e", "f", "g", "h", "i", "j", "k", "l", "m",
        "n", "o", "p", "q", "r", "s", "t", "u", "v", "w",
        "x", "y", "z", "braceleft", "bar", "braceright", "asciitilde", ".notdef", ".notdef", ".notdef",
        ".notdef", ".notdef", ".notdef", ".notdef", ".notdef", ".notdef", ".notdef", ".notdef", ".notdef", ".notdef",
        ".notdef", ".notdef", ".notdef", ".notdef", ".notdef", ".notdef", ".notdef", ".notdef", ".notdef", ".notdef",
        ".notdef", ".notdef", ".notdef", ".notdef", ".notdef", ".notdef", ".notdef", ".notdef", ".notdef", ".notdef",
        ".notdef", "exclamdown", "cent", "sterling", "fraction", "yen", "florin", "section", "currency", "quotesingle",
        "quotedblleft", "guillemotleft", "guilsinglleft", "guilsinglright", "fi", "fl", ".notdef", "endash", "dagger", "daggerdbl",
        "periodcentered", ".notdef", "paragraph", "bullet", "quotesinglbase", "quotedblbase", "quotedblright", "guillemotright", "ellipsis", "perthousand",
        ".notdef", "questiondown", ".notdef", "grave", "acute", "circumflex", "tilde", "macron", "breve", "dotaccent",
        "dieresis", ".notdef", "ring", "cedilla", ".notdef", "hungarumlaut", "ogonek", "caron", "emdash", ".notdef",
        ".notdef", ".notdef", ".notdef", ".notdef", ".notdef", ".notdef", ".notdef", ".notdef", ".notdef", ".notdef",
        ".notdef", ".notdef", ".notdef", ".notdef", ".notdef", "AE", ".notdef", "ordfeminine", ".notdef", ".notdef",
        ".notdef", ".notdef", "Lslash", "Oslash", "OE", "ordmasculine", ".notdef", ".notdef", ".notdef", ".notdef",
        ".notdef", "ae", ".notdef", ".notdef", ".notdef", "dotlessi", ".notdef", ".notdef", "lslash", "oslash",
        "oe", "germandbls", ".notdef", ".notdef", ".notdef", ".notdef",
    };

    /** MacRomanEncoding: a glyph name per code. */
    static final String[] MAC_ROMAN = {
        "NUL", "Eth", "eth", "Lslash", "lslash", "Scaron", "scaron", "Yacute", "yacute", "HT",
        "LF", "Thorn", "thorn", "CR", "Zcaron", "zcaron", "DLE", "DC1", "DC2", "DC3",
        "DC4", "onehalf", "onequarter", "onesuperior", "threequarters", "threesuperior", "twosuperior", "brokenbar", "minus", "multiply",
        "RS", "US", "space", "exclam", "quotedbl", "numbersign", "dollar", "percent", "ampersand", "quotesingle",
        "parenleft", "parenright", "asterisk", "plus", "comma", "hyphen", "period", "slash", "zero", "one",
        "two", "three", "four", "five", "six", "seven", "eight", "nine", "colon", "semicolon",
        "less", "equal", "greater", "question", "at", "A", "B", "C", "D", "E",
        "F", "G", "H", "I", "J", "K", "L", "M", "N", "O",
        "P", "Q", "R", "S", "T", "U", "V", "W", "X", "Y",
        "Z", "bracketleft", "backslash", "bracketright", "asciicircum", "underscore", "grave", "a", "b", "c",
        "d", "e", "f", "g", "h", "i", "j", "k", "l", "m",
        "n", "o", "p", "q", "r", "s", "t", "u", "v", "w",
        "x", "y", "z", "braceleft", "bar", "braceright", "asciitilde", "DEL", "Adieresis", "Aring",
        "Ccedilla", "Eacute", "Ntilde", "Odieresis", "Udieresis", "aacute", "agrave", "acircumflex", "adieresis", "atilde",
        "aring", "ccedilla", "eacute", "egrave", "ecircumflex", "edieresis", "iacute", "igrave", "icircumflex", "idieresis",
        "ntilde", "oacute", "ograve", "ocircumflex", "odieresis", "otilde", "uacute", "ugrave", "ucircumflex", "udieresis",
        "dagger", "degree", "cent", "sterling", "section", "bullet", "paragraph", "germandbls", "registered", "copyright",
        "trademark", "acute", "dieresis", "notequal", "AE", "Oslash", "infinity", "plusminus", "lessequal", "greaterequal",
        "yen", "mu", "partialdiff", "summation", "product", "pi", "integral", "ordfeminine", "ordmasculine", "Omega",
        "ae", "oslash", "questiondown", "exclamdown", "logicalnot", "radical", "florin", "approxequal", "Delta", "guillemotleft",
        "guillemotright", "ellipsis", "nbspace", "Agrave", "Atilde", "Otilde", "OE", "oe", "endash", "emdash",
        "quotedblleft", "quotedblright", "quoteleft", "quoteright", "divide", "lozenge", "ydieresis", "Ydieresis", "fraction", "currency",
        "guilsinglleft", "guilsinglright", "fi", "fl", "daggerdbl", "periodcentered", "quotesinglbase", "quotedblbase", "perthousand", "Acircumflex",
        "Ecircumflex", "Aacute", "Edieresis", "Egrave", "Iacute", "Icircumflex", "Idieresis", "Igrave", "Oacute", "Ocircumflex",
        "apple", "Ograve", "Uacute", "Ucircumflex", "Ugrave", "dotlessi", "circumflex", "tilde", "macron", "breve",
        "dotaccent", "ring", "cedilla", "hungarumlaut", "ogonek", "caron",
    };

    /** WinAnsiEncoding: a glyph name per code. */
    static final String[] WIN_ANSI = {
        ".notdef", ".notdef", ".notdef", ".notdef", ".notdef", ".notdef", ".notdef", ".notdef", ".notdef", ".notdef",
        ".notdef", ".notdef", ".notdef", ".notdef", ".notdef", ".notdef", ".notdef", ".notdef", ".notdef", ".notdef",
        ".notdef", ".notdef", ".notdef", ".notdef", ".notdef", ".notdef", ".notdef", ".notdef", ".notdef", ".notdef",
        ".notdef", ".notdef", "space", "exclam", "quotedbl", "numbersign", "dollar", "percent", "ampersand", "quotesingle",
        "parenleft", "parenright", "asterisk", "plus", "comma", "hyphen", "period", "slash", "zero", "one",
        "two", "three", "four", "five", "six", "seven", "eight", "nine", "colon", "semicolon",
        "less", "equal", "greater", "question", "at", "A", "B", "C", "D", "E",
        "F", "G", "H", "I", "J", "K", "L", "M", "N", "O",
        "P", "Q", "R", "S", "T", "U", "V", "W", "X", "Y",
        "Z", "bracketleft", "backslash", "bracketright", "asciicircum", "underscore", "grave", "a", "b", "c",
        "d", "e", "f", "g", "h", "i", "j", "k", "l", "m",
        "n", "o", "p", "q", "r", "s", "t", "u", "v", "w",
        "x", "y", "z", "braceleft", "bar", "braceright", "asciitilde", "bullet", "Euro", "bullet",
        "quotesinglbase", "florin", "quotedblbase", "ellipsis", "dagger", "daggerdbl", "circumflex", "perthousand", "Scaron", "guilsinglleft",
        "OE", "bullet", "Zcaron", "bullet", "bullet", "quoteleft", "quoteright", "quotedblleft", "quotedblright", "bullet",
        "endash", "emdash", "ilde", "trademark", "scaron", "guilsinglright", "oe", "bullet", "zcaron", "Ydieresis",
        "space", "exclamdown", "cent", "sterling", "currency", "yen", "brokenbar", "section", "dieresis", "copyright",
        "ordfeminine", "guillemotleft", "logicalnot", "hyphen", "registered", "macron", "degree", "plusminus", "twosuperior", "threesuperior",
        "acute", "mu", "paragraph", "middot", "cedilla", "onesuperior", "ordmasculine", "guillemotright", "onequarter", "onehalf",
        "threequarters", "questiondown", "Agrave", "Aacute", "Acircumflex", "Atilde", "Adieresis", "Aring", "AE", "Ccedilla",
        "Egrave", "Eacute", "Ecircumflex", "Edieresis", "Igrave", "Iacute", "Icircumflex", "Idieresis", "Eth", "Ntilde",
        "Ograve", "Oacute", "Ocircumflex", "Otilde", "Odieresis", "multiply", "Oslash", "Ugrave", "Uacute", "Ucircumflex",
        "Udieresis", "Yacute", "Thorn", "germandbls", "agrave", "aacute", "acircumflex", "atilde", "adieresis", "aring",
        "ae", "ccedilla", "egrave", "eacute", "ecircumflex", "edieresis", "igrave", "iacute", "icircumflex", "idieresis",
        "eth", "ntilde", "ograve", "oacute", "ocircumflex", "otilde", "odieresis", "divide", "oslash", "ugrave",
        "uacute", "ucircumflex", "udieresis", "yacute", "thorn", "ydieresis",
    };

    /** The 391 standard strings of CFF; a SID below 391 names one of them. */
    static final String[] CFF_STRINGS = {
        ".notdef", "space", "exclam", "quotedbl", "numbersign", "dollar", "percent", "ampersand", "quoteright", "parenleft",
        "parenright", "asterisk", "plus", "comma", "hyphen", "period", "slash", "zero", "one", "two",
        "three", "four", "five", "six", "seven", "eight", "nine", "colon", "semicolon", "less",
        "equal", "greater", "question", "at", "A", "B", "C", "D", "E", "F",
        "G", "H", "I", "J", "K", "L", "M", "N", "O", "P",
        "Q", "R", "S", "T", "U", "V", "W", "X", "Y", "Z",
        "bracketleft", "backslash", "bracketright", "asciicircum", "underscore", "quoteleft", "a", "b", "c", "d",
        "e", "f", "g", "h", "i", "j", "k", "l", "m", "n",
        "o", "p", "q", "r", "s", "t", "u", "v", "w", "x",
        "y", "z", "braceleft", "bar", "braceright", "asciitilde", "exclamdown", "cent", "sterling", "fraction",
        "yen", "florin", "section", "currency", "quotesingle", "quotedblleft", "guillemotleft", "guilsinglleft", "guilsinglright", "fi",
        "fl", "endash", "dagger", "daggerdbl", "periodcentered", "paragraph", "bullet", "quotesinglbase", "quotedblbase", "quotedblright",
        "guillemotright", "ellipsis", "perthousand", "questiondown", "grave", "acute", "circumflex", "tilde", "macron", "breve",
        "dotaccent", "dieresis", "ring", "cedilla", "hungarumlaut", "ogonek", "caron", "emdash", "AE", "ordfeminine",
        "Lslash", "Oslash", "OE", "ordmasculine", "ae", "dotlessi", "lslash", "oslash", "oe", "germandbls",
        "onesuperior", "logicalnot", "mu", "trademark", "Eth", "onehalf", "plusminus", "Thorn", "onequarter", "divide",
        "brokenbar", "degree", "thorn", "threequarters", "twosuperior", "registered", "minus", "eth", "multiply", "threesuperior",
        "copyright", "Aacute", "Acircumflex", "Adieresis", "Agrave", "Aring", "Atilde", "Ccedilla", "Eacute", "Ecircumflex",
        "Edieresis", "Egrave", "Iacute", "Icircumflex", "Idieresis", "Igrave", "Ntilde", "Oacute", "Ocircumflex", "Odieresis",
        "Ograve", "Otilde", "Scaron", "Uacute", "Ucircumflex", "Udieresis", "Ugrave", "Yacute", "Ydieresis", "Zcaron",
        "aacute", "acircumflex", "adieresis", "agrave", "aring", "atilde", "ccedilla", "eacute", "ecircumflex", "edieresis",
        "egrave", "iacute", "icircumflex", "idieresis", "igrave", "ntilde", "oacute", "ocircumflex", "odieresis", "ograve",
        "otilde", "scaron", "uacute", "ucircumflex", "udieresis", "ugrave", "yacute", "ydieresis", "zcaron", "exclamsmall",
        "Hungarumlautsmall", "dollaroldstyle", "dollarsuperior", "ampersandsmall", "Acutesmall", "parenleftsuperior", "parenrightsuperior", "twodotenleader", "onedotenleader", "zerooldstyle",
        "oneoldstyle", "twooldstyle", "threeoldstyle", "fouroldstyle", "fiveoldstyle", "sixoldstyle", "sevenoldstyle", "eightoldstyle", "nineoldstyle", "commasuperior",
        "threequartersemdash", "periodsuperior", "questionsmall", "asuperior", "bsuperior", "centsuperior", "dsuperior", "esuperior", "isuperior", "lsuperior",
        "msuperior", "nsuperior", "osuperior", "rsuperior", "ssuperior", "tsuperior", "ff", "ffi", "ffl", "parenleftinferior",
        "parenrightinferior", "Circumflexsmall", "hyphensuperior", "Gravesmall", "Asmall", "Bsmall", "Csmall", "Dsmall", "Esmall", "Fsmall",
        "Gsmall", "Hsmall", "Ismall", "Jsmall", "Ksmall", "Lsmall", "Msmall", "Nsmall", "Osmall", "Psmall",
        "Qsmall", "Rsmall", "Ssmall", "Tsmall", "Usmall", "Vsmall", "Wsmall", "Xsmall", "Ysmall", "Zsmall",
        "colonmonetary", "onefitted", "rupiah", "Tildesmall", "exclamdownsmall", "centoldstyle", "Lslashsmall", "Scaronsmall", "Zcaronsmall", "Dieresissmall",
        "Brevesmall", "Caronsmall", "Dotaccentsmall", "Macronsmall", "figuredash", "hypheninferior", "Ogoneksmall", "Ringsmall", "Cedillasmall", "questiondownsmall",
        "oneeighth", "threeeighths", "fiveeighths", "seveneighths", "onethird", "twothirds", "zerosuperior", "foursuperior", "fivesuperior", "sixsuperior",
        "sevensuperior", "eightsuperior", "ninesuperior", "zeroinferior", "oneinferior", "twoinferior", "threeinferior", "fourinferior", "fiveinferior", "sixinferior",
        "seveninferior", "eightinferior", "nineinferior", "centinferior", "dollarinferior", "periodinferior", "commainferior", "Agravesmall", "Aacutesmall", "Acircumflexsmall",
        "Atildesmall", "Adieresissmall", "Aringsmall", "AEsmall", "Ccedillasmall", "Egravesmall", "Eacutesmall", "Ecircumflexsmall", "Edieresissmall", "Igravesmall",
        "Iacutesmall", "Icircumflexsmall", "Idieresissmall", "Ethsmall", "Ntildesmall", "Ogravesmall", "Oacutesmall", "Ocircumflexsmall", "Otildesmall", "Odieresissmall",
        "OEsmall", "Oslashsmall", "Ugravesmall", "Uacutesmall", "Ucircumflexsmall", "Udieresissmall", "Yacutesmall", "Thornsmall", "Ydieresissmall", "001.000",
        "001.001", "001.002", "001.003", "Black", "Bold", "Book", "Light", "Medium", "Regular", "Roman",
        "Semibold",
    };

    /** The 258 standard Macintosh glyph names a TrueType {@code post} table of format 2 counts from. */
    static final String[] MAC_GLYPHS = {
        ".notdef", ".null", "nonmarkingreturn", "space", "exclam", "quotedbl", "numbersign", "dollar", "percent", "ampersand",
        "quotesingle", "parenleft", "parenright", "asterisk", "plus", "comma", "hyphen", "period", "slash", "zero",
        "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "colon",
        "semicolon", "less", "equal", "greater", "question", "at", "A", "B", "C", "D",
        "E", "F", "G", "H", "I", "J", "K", "L", "M", "N",
        "O", "P", "Q", "R", "S", "T", "U", "V", "W", "X",
        "Y", "Z", "bracketleft", "backslash", "bracketright", "asciicircum", "underscore", "grave", "a", "b",
        "c", "d", "e", "f", "g", "h", "i", "j", "k", "l",
        "m", "n", "o", "p", "q", "r", "s", "t", "u", "v",
        "w", "x", "y", "z", "braceleft", "bar", "braceright", "asciitilde", "Adieresis", "Aring",
        "Ccedilla", "Eacute", "Ntilde", "Odieresis", "Udieresis", "aacute", "agrave", "acircumflex", "adieresis", "atilde",
        "aring", "ccedilla", "eacute", "egrave", "ecircumflex", "edieresis", "iacute", "igrave", "icircumflex", "idieresis",
        "ntilde", "oacute", "ograve", "ocircumflex", "odieresis", "otilde", "uacute", "ugrave", "ucircumflex", "udieresis",
        "dagger", "degree", "cent", "sterling", "section", "bullet", "paragraph", "germandbls", "registered", "copyright",
        "trademark", "acute", "dieresis", "notequal", "AE", "Oslash", "infinity", "plusminus", "lessequal", "greaterequal",
        "yen", "mu", "partialdiff", "summation", "product", "pi", "integral", "ordfeminine", "ordmasculine", "Omega",
        "ae", "oslash", "questiondown", "exclamdown", "logicalnot", "radical", "florin", "approxequal", "Delta", "guillemotleft",
        "guillemotright", "ellipsis", "nonbreakingspace", "Agrave", "Atilde", "Otilde", "OE", "oe", "endash", "emdash",
        "quotedblleft", "quotedblright", "quoteleft", "quoteright", "divide", "lozenge", "ydieresis", "Ydieresis", "fraction", "currency",
        "guilsinglleft", "guilsinglright", "fi", "fl", "daggerdbl", "periodcentered", "quotesinglbase", "quotedblbase", "perthousand", "Acircumflex",
        "Ecircumflex", "Aacute", "Edieresis", "Egrave", "Iacute", "Icircumflex", "Idieresis", "Igrave", "Oacute", "Ocircumflex",
        "apple", "Ograve", "Uacute", "Ucircumflex", "Ugrave", "dotlessi", "circumflex", "tilde", "macron", "breve",
        "dotaccent", "ring", "cedilla", "hungarumlaut", "ogonek", "caron", "Lslash", "lslash", "Scaron", "scaron",
        "Zcaron", "zcaron", "brokenbar", "Eth", "eth", "Yacute", "yacute", "Thorn", "thorn", "minus",
        "multiply", "onesuperior", "twosuperior", "threesuperior", "onehalf", "onequarter", "threequarters", "franc", "Gbreve", "gbreve",
        "Idotaccent", "Scedilla", "scedilla", "Cacute", "cacute", "Ccaron", "ccaron", "dcroat",
    };

    /** The code point of each glyph name in the tables above (Adobe Glyph List). */
    static final Map<String, Integer> CODE_POINTS = codePoints(
        "A 41;AE C6;AEsmall F7E6;Aacute C1;Aacutesmall F7E1;Acircumflex C2;Acircumflexsmall F7E2;Acutesmall F7B4;"
            + "Adieresis C4;Adieresissmall F7E4;Agrave C0;Agravesmall F7E0;Aring C5;Aringsmall F7E5;Asmall F761;Atilde C3;"
            + "Atildesmall F7E3;B 42;Brevesmall F6F4;Bsmall F762;C 43;Caronsmall F6F5;Ccedilla C7;Ccedillasmall F7E7;"
            + "Cedillasmall F7B8;Circumflexsmall F6F6;Csmall F763;D 44;Delta 2206;Dieresissmall F7A8;Dotaccentsmall F6F7;"
            + "Dsmall F764;E 45;Eacute C9;Eacutesmall F7E9;Ecircumflex CA;Ecircumflexsmall F7EA;Edieresis CB;"
            + "Edieresissmall F7EB;Egrave C8;Egravesmall F7E8;Esmall F765;Eth D0;Ethsmall F7F0;Euro 20AC;F 46;Fsmall F766;"
            + "G 47;Gravesmall F760;Gsmall F767;H 48;Hsmall F768;Hungarumlautsmall F6F8;I 49;Iacute CD;Iacutesmall F7ED;"
            + "Icircumflex CE;Icircumflexsmall F7EE;Idieresis CF;Idieresissmall F7EF;Igrave CC;Igravesmall F7EC;Ismall F769;"
            + "J 4A;Jsmall F76A;K 4B;Ksmall F76B;L 4C;Lslash 141;Lslashsmall F6F9;Lsmall F76C;M 4D;Macronsmall F7AF;"
            + "Msmall F76D;N 4E;Nsmall F76E;Ntilde D1;Ntildesmall F7F1;O 4F;OE 152;OEsmall F6FA;Oacute D3;Oacutesmall F7F3;"
            + "Ocircumflex D4;Ocircumflexsmall F7F4;Odieresis D6;Odieresissmall F7F6;Ogoneksmall F6FB;Ograve D2;"
            + "Ogravesmall F7F2;Omega 2126;Oslash D8;Oslashsmall F7F8;Osmall F76F;Otilde D5;Otildesmall F7F5;P 50;Psmall F770;"
            + "Q 51;Qsmall F771;R 52;Ringsmall F6FC;Rsmall F772;S 53;Scaron 160;Scaronsmall F6FD;Ssmall F773;T 54;Thorn DE;"
            + "Thornsmall F7FE;Tildesmall F6FE;Tsmall F774;U 55;Uacute DA;Uacutesmall F7FA;Ucircumflex DB;"
            + "Ucircumflexsmall F7FB;Udieresis DC;Udieresissmall F7FC;Ugrave D9;Ugravesmall F7F9;Usmall F775;V 56;Vsmall F776;"
            + "W 57;Wsmall F777;X 58;Xsmall F778;Y 59;Yacute DD;Yacutesmall F7FD;Ydieresis 178;Ydieresissmall F7FF;"
            + "Ysmall F779;Z 5A;Zcaron 17D;Zcaronsmall F6FF;Zsmall F77A;a 61;aacute E1;acircumflex E2;acute B4;adieresis E4;"
            + "ae E6;agrave E0;ampersand 26;ampersandsmall F726;apple F8FF;approxequal 2248;aring E5;asciicircum 5E;"
            + "asciitilde 7E;asterisk 2A;asuperior F6E9;at 40;atilde E3;b 62;backslash 5C;bar 7C;braceleft 7B;braceright 7D;"
            + "bracketleft 5B;bracketright 5D;breve 2D8;brokenbar A6;bsuperior F6EA;bullet 2022;c 63;caron 2C7;ccedilla E7;"
            + "cedilla B8;cent A2;centinferior F6DF;centoldstyle F7A2;centsuperior F6E0;circumflex 2C6;colon 3A;"
            + "colonmonetary 20A1;comma 2C;commainferior F6E1;commasuperior F6E2;copyright A9;currency A4;d 64;dagger 2020;"
            + "daggerdbl 2021;degree B0;dieresis A8;divide F7;dollar 24;dollarinferior F6E3;dollaroldstyle F724;"
            + "dollarsuperior F6E4;dotaccent 2D9;dotlessi 131;dsuperior F6EB;e 65;eacute E9;ecircumflex EA;edieresis EB;"
            + "egrave E8;eight 38;eightinferior 2088;eightoldstyle F738;eightsuperior 2078;ellipsis 2026;emdash 2014;"
            + "endash 2013;equal 3D;esuperior F6EC;eth F0;exclam 21;exclamdown A1;exclamdownsmall F7A1;exclamsmall F721;f 66;"
            + "ff FB00;ffi FB03;ffl FB04;fi FB01;figuredash 2012;five 35;fiveeighths 215D;fiveinferior 2085;fiveoldstyle F735;"
            + "fivesuperior 2075;fl FB02;florin 192;four 34;fourinferior 2084;fouroldstyle F734;foursuperior 2074;"
            + "fraction 2044;g 67;germandbls DF;grave 60;greater 3E;greaterequal 2265;guillemotleft AB;guillemotright BB;"
            + "guilsinglleft 2039;guilsinglright 203A;h 68;hungarumlaut 2DD;hyphen 2D;hypheninferior F6E5;hyphensuperior F6E6;"
            + "i 69;iacute ED;icircumflex EE;idieresis EF;igrave EC;ilde 2DC;infinity 221E;integral 222B;isuperior F6ED;j 6A;"
            + "k 6B;l 6C;less 3C;lessequal 2264;logicalnot AC;lozenge 25CA;lslash 142;lsuperior F6EE;m 6D;macron AF;middot B7;"
            + "minus 2212;msuperior F6EF;mu B5;multiply D7;n 6E;nbspace A0;nine 39;nineinferior 2089;nineoldstyle F739;"
            + "ninesuperior 2079;notequal 2260;nsuperior 207F;ntilde F1;numbersign 23;o 6F;oacute F3;ocircumflex F4;"
            + "odieresis F6;oe 153;ogonek 2DB;ograve F2;one 31;onedotenleader 2024;oneeighth 215B;onefitted F6DC;onehalf BD;"
            + "oneinferior 2081;oneoldstyle F731;onequarter BC;onesuperior B9;onethird 2153;ordfeminine AA;ordmasculine BA;"
            + "oslash F8;osuperior F6F0;otilde F5;p 70;paragraph B6;parenleft 28;parenleftinferior 208D;"
            + "parenleftsuperior 207D;parenright 29;parenrightinferior 208E;parenrightsuperior 207E;partialdiff 2202;"
            + "percent 25;period 2E;periodcentered B7;periodinferior F6E7;periodsuperior F6E8;perthousand 2030;pi 3C0;plus 2B;"
            + "plusminus B1;product 220F;q 71;question 3F;questiondown BF;questiondownsmall F7BF;questionsmall F73F;"
            + "quotedbl 22;quotedblbase 201E;quotedblleft 201C;quotedblright 201D;quoteleft 2018;quoteright 2019;"
            + "quotesinglbase 201A;quotesingle 27;r 72;radical 221A;registered AE;ring 2DA;rsuperior F6F1;rupiah F6DD;s 73;"
            + "scaron 161;section A7;semicolon 3B;seven 37;seveneighths 215E;seveninferior 2087;sevenoldstyle F737;"
            + "sevensuperior 2077;six 36;sixinferior 2086;sixoldstyle F736;sixsuperior 2076;slash 2F;space 20;ssuperior F6F2;"
            + "sterling A3;summation 2211;t 74;thorn FE;three 33;threeeighths 215C;threeinferior 2083;threeoldstyle F733;"
            + "threequarters BE;threequartersemdash F6DE;threesuperior B3;tilde 2DC;trademark 2122;tsuperior F6F3;two 32;"
            + "twodotenleader 2025;twoinferior 2082;twooldstyle F732;twosuperior B2;twothirds 2154;u 75;uacute FA;"
            + "ucircumflex FB;udieresis FC;ugrave F9;underscore 5F;v 76;w 77;x 78;y 79;yacute FD;ydieresis FF;yen A5;z 7A;"
            + "zcaron 17E;zero 30;zeroinferior 2080;zerooldstyle F730;zerosuperior 2070");

    private static Map<String, Integer> codePoints(String names) {
        var points = new HashMap<String, Integer>();
        for (var entry : names.split(";")) {
            var space = entry.indexOf(' ');
            points.put(entry.substring(0, space), Integer.parseInt(entry.substring(space + 1), 16));
        }

        return points;
    }

    private FontEncodings() {}
}
