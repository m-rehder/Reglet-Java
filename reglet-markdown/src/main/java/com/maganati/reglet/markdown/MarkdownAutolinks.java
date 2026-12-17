package com.maganati.reglet.markdown;

import com.maganati.reglet.internal.NetChar;
import com.maganati.reglet.markdown.MarkdownNode.Kind;
import java.util.ArrayList;
import java.util.List;

/**
 * GFM extended autolinks: {@code www.}, {@code http://} and {@code https://} links and e-mail addresses in plain text
 * become links (outside links, images and code), with the trailing-punctuation rules of the GFM spec.
 */
final class MarkdownAutolinks {
    private MarkdownAutolinks() {}

    /** A link (none when the end is not past the start), and how far the text was scanned for it. */
    private record Found(int start, int end, String target, int scanned) {
        static Found none(int scanned) {
            return new Found(0, 0, "", scanned);
        }
    }

    static void apply(MarkdownNode parent) {
        mergeTexts(parent);
        for (MarkdownNode node = parent.firstChild; node != null;) {
            MarkdownNode next = node.next;
            switch (node.kind) {
                case TEXT -> split(node);
                case LINK, IMAGE, CODE, HTML_INLINE -> { }
                default -> apply(node);
            }
            node = next;
        }
    }

    private static void mergeTexts(MarkdownNode parent) {
        for (MarkdownNode node = parent.firstChild; node != null; node = node.next) {
            // Escaped characters stay apart, so "www\." or "foo\@bar" written to keep text from linking stays text.
            if (!node.isPlainText() || node.next == null || !node.next.isPlainText()) {
                continue;
            }
            // One builder for the whole run of texts: appending to the string each time is quadratic.
            StringBuilder text = new StringBuilder(node.literal);
            while (node.next != null && node.next.isPlainText()) {
                text.append(node.next.literal);
                node.next.unlink();
            }
            node.literal = text.toString();
        }
    }

    private static void split(MarkdownNode text) {
        String literal = text.literal;
        MarkdownNode anchor = text;
        int done = 0;
        for (int i = 0; i < literal.length(); i++) {
            Found found = find(literal, i, done);
            if (found.end() <= found.start()) {
                // shortcut: a domain that failed is not scanned again from a later "www." inside it (after an
                // underscore), which keeps this linear; GFM would still link such a rare inner domain.
                i = Math.max(i, found.scanned() - 1);
                continue;
            }
            if (found.start() > done) {
                MarkdownNode before = MarkdownNode.text(literal.substring(done, found.start()));
                anchor.insertAfter(before);
                anchor = before;
            }
            MarkdownNode link = MarkdownNode.link(MarkdownInlineParser.normalizeUri(found.target()), literal.substring(found.start(), found.end()));
            anchor.insertAfter(link);
            anchor = link;
            done = found.end();
            i = done - 1;
        }
        if (done == 0) {
            return;
        }
        if (done < literal.length()) {
            anchor.insertAfter(MarkdownNode.text(literal.substring(done)));
        }
        text.unlink();
    }

    private static Found find(String text, int i, int done) {
        boolean precededWell = i == 0 || " \t\n*_~(".indexOf(text.charAt(i - 1)) >= 0;
        if (precededWell && starts(text, i, "www.")) {
            int[] url = url(text, i);
            return url[0] > i ? new Found(i, url[0], "http://" + text.substring(i, url[0]), url[0]) : Found.none(url[1]);
        }
        for (String scheme : new String[] {"http://", "https://"}) {
            if (precededWell && starts(text, i, scheme)) {
                int[] url = url(text, i + scheme.length());
                return url[0] > i + scheme.length() ? new Found(i, url[0], text.substring(i, url[0]), url[0]) : Found.none(url[1]);
            }
        }
        if (text.charAt(i) != '@') {
            return Found.none(i);
        }
        int start = i;
        while (start > done && (MarkdownSyntax.isAsciiLetterOrDigit(text.charAt(start - 1)) || ".-_+".indexOf(text.charAt(start - 1)) >= 0)) {
            start--;
        }
        if (start == i) {
            return Found.none(i);
        }
        int end = i + 1;
        int periods = 0;
        while (end < text.length()) {
            char c = text.charAt(end);
            if (c == '.' && end + 1 < text.length() && MarkdownSyntax.isAsciiLetterOrDigit(text.charAt(end + 1))) {
                periods++;
            } else if (!MarkdownSyntax.isAsciiLetterOrDigit(c) && c != '-' && c != '_') {
                break;
            }
            end++;
        }
        if (periods == 0 || end == i + 1 || text.charAt(end - 1) == '-' || text.charAt(end - 1) == '_') {
            return Found.none(i);
        }
        return new Found(start, end, "mailto:" + text.substring(start, end), end);
    }

    private static boolean starts(String text, int i, String prefix) {
        return text.regionMatches(true, i, prefix, 0, prefix.length());
    }

    /** The end of a link whose domain starts at the index (that index when the domain is not valid) and the end of the scanned domain. */
    private static int[] url(String text, int domainStart) {
        int end = domainStart;
        List<int[]> segments = new ArrayList<>();
        int segmentStart = end;
        while (end < text.length() && (isLetterOrDigit(text.charAt(end)) || "-_.".indexOf(text.charAt(end)) >= 0)) {
            if (text.charAt(end) == '.') {
                segments.add(new int[] {segmentStart, end});
                segmentStart = end + 1;
            }
            end++;
        }
        segments.add(new int[] {segmentStart, end});

        // A trailing period ends the sentence, not the domain.
        while (segments.size() > 1 && segments.getLast()[0] == segments.getLast()[1]) {
            segments.removeLast();
            end--;
        }
        if (segments.size() < 2 || segments.stream().anyMatch(segment -> segment[0] == segment[1])
                || segments.subList(segments.size() - 2, segments.size()).stream().anyMatch(segment -> text.substring(segment[0], segment[1]).indexOf('_') >= 0)) {
            return new int[] {domainStart, end};
        }
        while (end < text.length() && !NetChar.isWhiteSpace(text.charAt(end)) && text.charAt(end) != '<') {
            end++;
        }

        // Trailing punctuation, an unbalanced closing parenthesis and an entity-like ending are not part of the link.
        int scannedEnd = end;
        long opening = text.substring(domainStart, end).chars().filter(c -> c == '(').count();
        long closing = text.substring(domainStart, end).chars().filter(c -> c == ')').count();
        while (end > domainStart) {
            char last = text.charAt(end - 1);
            if ("?!.,:*_~'\"".indexOf(last) >= 0) {
                end--;
            } else if (last == ')' && closing > opening) {
                end--;
                closing--;
            } else if (last == ';') {
                int amp = end - 2;
                while (amp > domainStart && MarkdownSyntax.isAsciiLetterOrDigit(text.charAt(amp))) {
                    amp--;
                }
                if (amp < domainStart || text.charAt(amp) != '&' || amp >= end - 2) {
                    break;
                }
                // The entity has only letters and digits: no parenthesis is cut with it.
                end = amp;
            } else {
                break;
            }
        }
        return new int[] {end, scannedEnd};
    }

    /** .NET {@code char.IsLetterOrDigit}: letters and decimal digits, a surrogate is neither. */
    private static boolean isLetterOrDigit(char c) {
        return Character.isLetterOrDigit(c);
    }
}
