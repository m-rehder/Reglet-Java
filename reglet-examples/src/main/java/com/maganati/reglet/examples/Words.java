package com.maganati.reglet.examples;

import java.util.Random;

/** Neutral filler text in English, so the layout examples have something to lay out. */
public final class Words {
    private static final String[] POOL = {
        "the", "page", "line", "letter", "printer", "paper", "ink", "column", "margin", "word", "space", "type",
        "measure", "chapter", "reader", "story", "press", "proof", "sheet", "edition", "heading", "note", "table",
        "picture", "author", "copy", "draft", "layout", "setting", "frame",
    };

    private Words() {}

    /** A sentence-like paragraph of about {@code words} words; the seed varies it. */
    public static String paragraph(int seed, int words) {
        Random random = new Random(seed);
        StringBuilder text = new StringBuilder();
        int sentence = 0;
        for (int index = 0; index < words; index++) {
            String word = POOL[random.nextInt(POOL.length)];
            text.append(sentence == 0 ? Character.toUpperCase(word.charAt(0)) + word.substring(1) : word);
            sentence++;
            if (sentence > 7 && random.nextInt(4) == 0 || index == words - 1) {
                text.append(". ");
                sentence = 0;
            } else {
                text.append(' ');
            }
        }
        return text.toString().strip();
    }
}
