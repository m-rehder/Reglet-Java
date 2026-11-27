package com.maganati.reglet.internal;

import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.internal.xml.XAttribute;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XNode;
import com.maganati.reglet.internal.xml.XText;

/** Limits the XML that binding a template may add in total. Internal API. */
public final class TemplateTextBudget {
    private final long limit;
    private long used;

    public TemplateTextBudget(long limit) {
        this.limit = limit;
    }

    public void charge(long characters) {
        used += characters;
        if (used > limit) {
            throw new DocumentValidationException("The bound template exceeds the limit of " + limit + " characters.");
        }
    }

    /** The characters of an element with its descendants, names and attributes included. */
    public static long sizeOf(XElement element) {
        long size = 0;
        for (XElement item : element.descendantsAndSelf()) {
            size += item.name().localName().length();
            for (XAttribute attribute : item.attributes()) {
                size += attribute.value().length();
            }
            for (XNode node : item.nodes()) {
                if (node instanceof XText text) {
                    size += text.value().length();
                }
            }
        }
        return size;
    }
}
