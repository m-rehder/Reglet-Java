package com.maganati.reglet.hyphenation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.HyphenationPatterns;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Port of HyphenationLanguagesChecks; the PDF case is PdfHyphenationLanguagesTest in reglet-pdf. */
class HyphenationLanguagesTest {
    @Test
    void loadsEveryLanguage() {
        assertTrue(HyphenationLanguages.available().size() >= 24);
        for (String language : HyphenationLanguages.available()) {
            assertTrue(HyphenationLanguages.load(language).count() > 100, language);
        }
        assertSame(HyphenationLanguages.load("de-1996"), HyphenationLanguages.load("DE-1996"));
    }

    @Test
    void resolvesNames() {
        assertTrue(HyphenationLanguages.isAvailable("de") && HyphenationLanguages.isAvailable("de_AT") && HyphenationLanguages.isAvailable("en"));
        assertSame(HyphenationLanguages.load("de-CH"), HyphenationLanguages.load("de-CH-1901"));
        assertFalse(HyphenationLanguages.isAvailable("xx"));
        assertThrows(IllegalArgumentException.class, () -> HyphenationLanguages.load("xx"));
    }

    @Test
    void hyphenatesKnownWords() {
        assertEquals(List.of(2, 6), HyphenationLanguages.load("en-US").breakPositions("hyphenation"));
        assertEquals(List.of(3, 6, 10), HyphenationLanguages.load("de").breakPositions("Silbentrennung"));
        assertTrue(HyphenationLanguages.load("de").breakPositions("Donaudampfschifffahrt").contains(5));
        assertFalse(HyphenationLanguages.load("fr").breakPositions("informatique").isEmpty());
        String[][] words = {{"sk", "nemocnica"}, {"lt", "kalbotyra"}, {"et", "raamatukogu"}, {"uk", "бібліотека"}, {"sl", "knjižnica"},
                {"el", "βιβλιοθήκη"}, {"be", "бібліятэка"}, {"sq", "kompjuteri"}, {"gl", "biblioteca"}, {"bg", "библиотека"}, {"eu", "liburutegia"}};
        for (String[] pair : words) {
            List<Integer> breaks = HyphenationLanguages.load(pair[0]).breakPositions(pair[1]);
            assertTrue(!breaks.isEmpty() && breaks.stream().allMatch(position -> position > 0 && position < pair[1].length()), pair[0] + ": " + breaks);
        }
    }

    @Test
    void hyphenatesQuickly() {
        HyphenationPatterns german = HyphenationLanguages.load("de");
        long start = System.nanoTime();
        for (int round = 0; round < 3000; round++) {
            german.breakPositions("Donaudampfschifffahrtsgesellschaftskapitän");
            german.breakPositions("Rechtsschutzversicherungsgesellschaften");
            german.breakPositions("Grundstücksverkehrsgenehmigungszuständigkeitsübertragungsverordnung");
        }
        german.breakPositions("abcdefghij".repeat(20_000));
        assertTrue(System.nanoTime() - start < 10_000_000_000L);
    }
}
