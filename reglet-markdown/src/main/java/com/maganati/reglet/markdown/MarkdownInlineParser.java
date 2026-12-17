package com.maganati.reglet.markdown;

import com.maganati.reglet.internal.Cancellation;
import com.maganati.reglet.internal.NetChar;
import com.maganati.reglet.markdown.MarkdownNode.Kind;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The inline phase of CommonMark 0.31.2 with the delimiter-stack algorithm of its appendix, plus GFM strikethrough
 * ({@code ~}, {@code ~~}) and extended autolinks ({@code www.}, {@code http://}, {@code https://}, e-mail addresses).
 */
final class MarkdownInlineParser {
    /** The target of a link reference definition. */
    record Reference(String destination, String title) {}

    private static final class Delimiter {
        char character;
        int count;
        int originalCount;
        MarkdownNode node;
        Delimiter previous;
        Delimiter next;
        boolean canOpen;
        boolean canClose;
    }

    private static final class Bracket {
        MarkdownNode node;
        Bracket previous;
        Delimiter previousDelimiter;
        int index;
        boolean image;
        int sequence;
        boolean bracketAfter;
    }

    // The loops are possessive: their alternatives never overlap, and Java's backtracking loops would recurse once per round.
    private static final String ENTITY = "&(?:#[xX][a-fA-F0-9]{1,6}|#[0-9]{1,7}|[a-zA-Z][a-zA-Z0-9]{1,31});";
    private static final String HOST_LABEL = "[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?";
    private static final Pattern ENTITY_HERE = Pattern.compile(ENTITY);
    private static final Pattern ENTITY_OR_ESCAPED_CHARACTER = Pattern.compile("\\\\[!-/:-@\\[-`{-~]|" + ENTITY);
    private static final Pattern LINK_TITLE = Pattern.compile(
            "\"(?:\\\\[\\s\\S]|[^\\\\\\x00\"])*+\"|'(?:\\\\[\\s\\S]|[^\\\\\\x00'])*+'|\\((?:\\\\[\\s\\S]|[^\\\\\\x00()])*+\\)");
    private static final Pattern LINK_DESTINATION_BRACES = Pattern.compile("<(?:[^<>\\n\\\\\\x00]|\\\\[^\\n])*+>");
    private static final Pattern LINK_LABEL = Pattern.compile("\\[(?:[^\\\\\\[\\]]|\\\\[\\s\\S]){0,1000}+\\]");
    private static final Pattern MAIN_TEXT = Pattern.compile("[^\\n`\\[\\]\\\\!<&*_~]++");
    private static final Pattern EMAIL_AUTOLINK = Pattern.compile("<([a-zA-Z0-9.!#$%&'*+/=?^_`{|}~-]++@" + HOST_LABEL + "(?:\\." + HOST_LABEL + ")*+)>");
    private static final Pattern AUTOLINK = Pattern.compile("<[A-Za-z][A-Za-z0-9.+-]{1,31}:[^<>\\x00-\\x20]*+>");
    private static final Pattern HTML_TAG = Pattern.compile(MarkdownSyntax.OPEN_TAG + "|" + MarkdownSyntax.CLOSE_TAG
            + "|<!-->|<!--->|<!--[\\s\\S]*?-->|<[?][\\s\\S]*?[?]>|<![A-Za-z]+[^>]*+>|<!\\[CDATA\\[[\\s\\S]*?\\]\\]>", Pattern.CASE_INSENSITIVE);

    private final Map<String, Reference> references;
    private final boolean autolinks;
    private String subject = "";
    private int position;
    private Delimiter delimiters;
    private Bracket brackets;
    private final Map<Integer, Integer> noTicksAfter = new HashMap<>();
    private final Map<String, Integer> nextTerminator = new HashMap<>();
    private int bracketSequence;

    // After a link every link opener before it is inactive (no links in links): one number marks them all, so
    // deactivating does not walk the bracket stack, which was quadratic for many [ before many links.
    private int inactiveUpTo = -1;

    MarkdownInlineParser(Map<String, Reference> references, boolean autolinks) {
        this.references = references;
        this.autolinks = autolinks;
    }

    /** Parses the inline content of every paragraph, heading and table cell below the node. */
    void processBlocks(MarkdownNode root) {
        Deque<MarkdownNode> stack = new ArrayDeque<>();
        stack.push(root);
        while (!stack.isEmpty()) {
            Cancellation.check();
            MarkdownNode node = stack.pop();
            if (node.kind == Kind.PARAGRAPH || node.kind == Kind.HEADING || node.kind == Kind.TABLE_CELL) {
                parse(node);
                continue;
            }
            for (MarkdownNode child = node.lastChild; child != null; child = child.previous) {
                stack.push(child);
            }
        }
    }

    /** Whether a text starts as a GFM task list item: {@code [ ]} or {@code [x]} and a space. */
    static boolean startsTask(String text) {
        return text.length() >= 4 && text.charAt(0) == '[' && " xX".indexOf(text.charAt(1)) >= 0 && text.charAt(2) == ']' && MarkdownSyntax.isSpaceOrTab(text.charAt(3));
    }

    private void parse(MarkdownNode block) {
        subject = MarkdownSyntax.trim(block.content.toString(), " \t\n");
        block.content.setLength(0);
        position = 0;
        delimiters = null;
        brackets = null;
        noTicksAfter.clear();
        nextTerminator.clear();
        inactiveUpTo = -1;

        // A task list item is decided on the source: an escaped \[x\] is not one, which the merged text cannot tell.
        block.task = block.kind == Kind.PARAGRAPH && block.parent != null && block.parent.kind == Kind.ITEM && block.parent.firstChild == block && startsTask(subject);
        while (position < subject.length()) {
            parseInline(block);
        }
        processEmphasis(null);
        if (autolinks) {
            MarkdownAutolinks.apply(block);
        }
    }

    private int peek() {
        return position < subject.length() ? subject.charAt(position) : -1;
    }

    private String match(Pattern pattern) {
        Matcher matcher = pattern.matcher(subject).region(position, subject.length());
        if (!matcher.lookingAt()) {
            return null;
        }
        position = matcher.end();
        return matcher.group();
    }

    private static String inner(String text) {
        return text.substring(1, text.length() - 1);
    }

    private void parseInline(MarkdownNode block) {
        char c = subject.charAt(position);
        boolean handled = switch (c) {
            case '\n' -> parseNewline(block);
            case '\\' -> parseBackslash(block);
            case '`' -> parseBackticks(block);
            case '*', '_', '~' -> handleDelimiter(c, block);
            case '[' -> parseOpenBracket(block);
            case '!' -> parseBang(block);
            case ']' -> parseCloseBracket(block);
            case '<' -> parseAutolink(block) || parseHtmlTag(block);
            case '&' -> parseEntity(block);
            default -> parseString(block);
        };
        if (!handled) {
            position++;
            block.appendChild(MarkdownNode.text(String.valueOf(c)));
        }
    }

    private boolean parseNewline(MarkdownNode block) {
        position++;
        MarkdownNode last = block.lastChild;
        if (last != null && last.kind == Kind.TEXT && last.literal.endsWith(" ")) {
            boolean hard = last.literal.endsWith("  ");
            last.literal = MarkdownSyntax.trimEnd(last.literal, " ");
            block.appendChild(new MarkdownNode(hard ? Kind.LINE_BREAK : Kind.SOFT_BREAK));
        } else {
            block.appendChild(new MarkdownNode(Kind.SOFT_BREAK));
        }
        while (peek() == ' ') {
            position++;
        }
        return true;
    }

    private static void appendEscaped(MarkdownNode block, String literal) {
        MarkdownNode node = MarkdownNode.text(literal);
        node.escaped = true;
        block.appendChild(node);
    }

    private boolean parseBackslash(MarkdownNode block) {
        position++;
        if (peek() == '\n') {
            position++;
            block.appendChild(new MarkdownNode(Kind.LINE_BREAK));
        } else if (position < subject.length() && MarkdownSyntax.isEscapable(subject.charAt(position))) {
            appendEscaped(block, String.valueOf(subject.charAt(position)));
            position++;
        } else {
            block.appendChild(MarkdownNode.text("\\"));
        }
        return true;
    }

    private boolean parseBackticks(MarkdownNode block) {
        int start = position;
        while (peek() == '`') {
            position++;
        }
        int ticks = position - start;
        int afterOpen = position;

        // A run of this length was not found after an earlier position: no need to search again (linear time).
        Integer searchedFrom = noTicksAfter.get(ticks);
        if (searchedFrom == null || afterOpen < searchedFrom) {
            int i = afterOpen;
            while (i < subject.length()) {
                if (subject.charAt(i) != '`') {
                    i++;
                    continue;
                }
                int runStart = i;
                while (i < subject.length() && subject.charAt(i) == '`') {
                    i++;
                }
                if (i - runStart == ticks) {
                    String contents = subject.substring(afterOpen, runStart).replace('\n', ' ');
                    // One space comes off each end when both ends have one and the span is not only spaces.
                    if (contents.length() > 2 && contents.startsWith(" ") && contents.endsWith(" ") && !MarkdownSyntax.trim(contents, " ").isEmpty()) {
                        contents = inner(contents);
                    }
                    MarkdownNode code = new MarkdownNode(Kind.CODE);
                    code.literal = contents;
                    block.appendChild(code);
                    position = i;
                    return true;
                }
            }
            noTicksAfter.put(ticks, afterOpen);
        }
        position = afterOpen;
        block.appendChild(MarkdownNode.text("`".repeat(ticks)));
        return true;
    }

    private boolean handleDelimiter(char c, MarkdownNode block) {
        int start = position;
        while (peek() == c) {
            position++;
        }
        int count = position - start;
        int before = start - 1;
        int after = position;
        boolean afterWhitespace = MarkdownSyntax.isWhitespace(subject, after);
        boolean afterPunctuation = MarkdownSyntax.isPunctuation(subject, after);
        boolean beforeWhitespace = MarkdownSyntax.isWhitespace(subject, before);
        boolean beforePunctuation = MarkdownSyntax.isPunctuation(subject, before);
        boolean leftFlanking = !afterWhitespace && (!afterPunctuation || beforeWhitespace || beforePunctuation);
        boolean rightFlanking = !beforeWhitespace && (!beforePunctuation || afterWhitespace || afterPunctuation);
        MarkdownNode node = MarkdownNode.text(subject.substring(start, position));
        block.appendChild(node);

        // GFM strikethrough takes one or two tildes; a longer run is text.
        if (c == '~' && count > 2) {
            return true;
        }
        Delimiter delimiter = new Delimiter();
        delimiter.character = c;
        delimiter.count = count;
        delimiter.originalCount = count;
        delimiter.node = node;
        delimiter.previous = delimiters;
        delimiter.canOpen = leftFlanking && (c != '_' || !rightFlanking || beforePunctuation);
        delimiter.canClose = rightFlanking && (c != '_' || !leftFlanking || afterPunctuation);
        if (delimiters != null) {
            delimiters.next = delimiter;
        }
        delimiters = delimiter;
        return true;
    }

    /**
     * Shortens the text of a delimiter run to the markers that are left. Done once, when the run leaves the stack: per
     * match it copied the run each time, quadratic for a long run closed one marker at a time.
     */
    private static void settle(Delimiter delimiter) {
        if (delimiter.count < delimiter.node.literal.length()) {
            delimiter.node.literal = delimiter.node.literal.substring(0, delimiter.count);
        }
    }

    private void removeDelimiter(Delimiter delimiter) {
        settle(delimiter);
        if (delimiter.previous != null) {
            delimiter.previous.next = delimiter.next;
        }
        if (delimiter.next != null) {
            delimiter.next.previous = delimiter.previous;
        } else {
            delimiters = delimiter.previous;
        }
    }

    private static boolean matches(Delimiter opener, Delimiter closer) {
        if (opener.character != closer.character || !opener.canOpen) {
            return false;
        }
        if (closer.character == '~') {
            return opener.count == closer.count;
        }
        return !((closer.canOpen || opener.canClose) && closer.originalCount % 3 != 0 && (opener.originalCount + closer.originalCount) % 3 == 0);
    }

    private void processEmphasis(Delimiter stackBottom) {
        Delimiter[] openersBottom = new Delimiter[16];
        Arrays.fill(openersBottom, stackBottom);
        Delimiter closer = delimiters;
        while (closer != null && closer.previous != stackBottom) {
            closer = closer.previous;
        }
        while (closer != null) {
            if (!closer.canClose) {
                closer = closer.next;
                continue;
            }
            int index = switch (closer.character) {
                case '_' -> (closer.canOpen ? 3 : 0) + closer.originalCount % 3;
                case '*' -> 6 + (closer.canOpen ? 3 : 0) + closer.originalCount % 3;
                default -> 12 + Math.min(closer.originalCount, 2);
            };
            Delimiter opener = closer.previous;
            while (opener != null && opener != stackBottom && opener != openersBottom[index] && !matches(opener, closer)) {
                opener = opener.previous;
            }
            if (opener == null || opener == stackBottom || opener == openersBottom[index]) {
                Delimiter oldCloser = closer;
                closer = closer.next;
                openersBottom[index] = oldCloser.previous;
                if (!oldCloser.canOpen) {
                    removeDelimiter(oldCloser);
                }
                continue;
            }
            int used = closer.character == '~' ? closer.count : closer.count >= 2 && opener.count >= 2 ? 2 : 1;
            opener.count -= used;
            closer.count -= used;
            MarkdownNode emphasis = new MarkdownNode(closer.character == '~' ? Kind.STRIKETHROUGH : used == 1 ? Kind.EMPHASIS : Kind.STRONG);
            moveSiblings(opener.node.next, closer.node, emphasis);
            opener.node.insertAfter(emphasis);
            if (opener.next != closer) {
                for (Delimiter skipped = opener.next; skipped != null && skipped != closer; skipped = skipped.next) {
                    settle(skipped);
                }
                opener.next = closer;
                closer.previous = opener;
            }
            if (opener.count == 0) {
                opener.node.unlink();
                removeDelimiter(opener);
            }
            if (closer.count == 0) {
                closer.node.unlink();
                Delimiter next = closer.next;
                removeDelimiter(closer);
                closer = next;
            }
        }
        while (delimiters != null && delimiters != stackBottom) {
            removeDelimiter(delimiters);
        }
    }

    /** Moves the nodes from the first up to the end (not included; null for all) into the target. */
    private static void moveSiblings(MarkdownNode first, MarkdownNode end, MarkdownNode target) {
        for (MarkdownNode node = first; node != null && node != end;) {
            MarkdownNode next = node.next;
            target.appendChild(node);
            node = next;
        }
    }

    private void addBracket(MarkdownNode block, String text, int index, boolean image) {
        MarkdownNode node = MarkdownNode.text(text);
        block.appendChild(node);
        if (brackets != null) {
            brackets.bracketAfter = true;
        }
        Bracket bracket = new Bracket();
        bracket.node = node;
        bracket.previous = brackets;
        bracket.previousDelimiter = delimiters;
        bracket.index = index;
        bracket.image = image;
        bracket.sequence = ++bracketSequence;
        brackets = bracket;
    }

    private boolean parseOpenBracket(MarkdownNode block) {
        addBracket(block, "[", position++, false);
        return true;
    }

    private boolean parseBang(MarkdownNode block) {
        position++;
        if (peek() == '[') {
            addBracket(block, "![", position++, true);
        } else {
            block.appendChild(MarkdownNode.text("!"));
        }
        return true;
    }

    private boolean parseCloseBracket(MarkdownNode block) {
        position++;
        int start = position;
        Bracket opener = brackets;
        if (opener == null || (!opener.image && opener.sequence <= inactiveUpTo)) {
            block.appendChild(MarkdownNode.text("]"));
            brackets = opener != null ? opener.previous : null;
            return true;
        }
        Reference target = parseInlineTarget();
        if (target == null) {
            position = start;
            int length = parseLinkLabel();
            String label = length > 2 ? subject.substring(start, start + length) : !opener.bracketAfter ? subject.substring(opener.index, start) : null;
            target = label != null ? references.get(normalizeLabel(label)) : null;
        }
        if (target == null) {
            brackets = opener.previous;
            position = start;
            block.appendChild(MarkdownNode.text("]"));
            return true;
        }
        MarkdownNode link = new MarkdownNode(opener.image ? Kind.IMAGE : Kind.LINK);
        link.destination = target.destination();
        link.title = target.title();
        moveSiblings(opener.node.next, null, link);
        block.appendChild(link);
        processEmphasis(opener.previousDelimiter);
        brackets = opener.previous;
        opener.node.unlink();

        // No links inside links: earlier link openers can no longer become links.
        if (!opener.image) {
            inactiveUpTo = bracketSequence;
        }
        return true;
    }

    /** The target in parentheses after a link text; null when there is none. */
    private Reference parseInlineTarget() {
        if (peek() != '(') {
            return null;
        }
        position++;
        skipSpacesAndNewline();
        String destination = parseLinkDestination();
        if (destination == null) {
            return null;
        }
        skipSpacesAndNewline();
        String title = NetChar.isWhiteSpace(subject.charAt(position - 1)) ? parseLinkTitle() : null;
        skipSpacesAndNewline();
        if (peek() != ')') {
            return null;
        }
        position++;
        return new Reference(destination, title != null ? title : "");
    }

    private void skipSpaces() {
        while (MarkdownSyntax.isSpaceOrTab(peek())) {
            position++;
        }
    }

    private void skipSpacesAndNewline() {
        skipSpaces();
        if (peek() == '\n') {
            position++;
            skipSpaces();
        }
    }

    private String parseLinkDestination() {
        String braced = match(LINK_DESTINATION_BRACES);
        if (braced != null) {
            return normalizeUri(unescape(inner(braced)));
        }
        if (peek() == '<') {
            return null;
        }
        int start = position;
        int parentheses = 0;
        int c;
        while ((c = peek()) != -1) {
            if (c == '\\' && position + 1 < subject.length() && MarkdownSyntax.isEscapable(subject.charAt(position + 1))) {
                position++;
            } else if (c == '(') {
                if (++parentheses > 32) {
                    return null;
                }
            } else if (c == ')') {
                if (parentheses < 1) {
                    break;
                }
                parentheses--;
            } else if (c <= ' ' || c == 0x7F) {
                break;
            }
            position++;
        }
        if ((position == start && c != ')') || parentheses != 0) {
            position = start;
            return null;
        }
        return normalizeUri(unescape(subject.substring(start, position)));
    }

    private String parseLinkTitle() {
        String title = match(LINK_TITLE);
        return title != null ? unescape(inner(title)) : null;
    }

    private int parseLinkLabel() {
        int start = position;
        String label = match(LINK_LABEL);
        if (label == null || label.length() > 1001) {
            position = start;
            return 0;
        }
        return label.length();
    }

    private boolean parseAutolink(MarkdownNode block) {
        String email = match(EMAIL_AUTOLINK);
        String target = email != null ? email : match(AUTOLINK);
        if (target == null) {
            return false;
        }
        block.appendChild(MarkdownNode.link(normalizeUri((email != null ? "mailto:" : "") + inner(target)), inner(target)));
        return true;
    }

    private boolean parseHtmlTag(MarkdownNode block) {
        // Every kind of tag needs its terminator later in the text; without one the pattern would scan to the end
        // for each '<', which is quadratic.
        String terminator = subject.startsWith("<!-->", position) || subject.startsWith("<!--->", position) ? ">"
                : subject.startsWith("<!--", position) ? "-->"
                : subject.startsWith("<?", position) ? "?>"
                : subject.startsWith("<![CDATA[", position) ? "]]>" : ">";

        // The next terminator found is kept (-1: none from there on), so each one is searched for once.
        Integer next = nextTerminator.get(terminator);
        if (next == null || (next >= 0 && next <= position)) {
            next = subject.indexOf(terminator, position + 1);
            nextTerminator.put(terminator, next);
        }
        String tag = next < 0 ? null : match(HTML_TAG);
        if (tag == null) {
            return false;
        }
        MarkdownNode node = new MarkdownNode(Kind.HTML_INLINE);
        node.literal = tag;
        block.appendChild(node);
        return true;
    }

    private boolean parseEntity(MarkdownNode block) {
        String entity = match(ENTITY_HERE);
        if (entity == null) {
            return false;
        }
        appendEscaped(block, MarkdownSyntax.decodeEntity(entity));
        return true;
    }

    private boolean parseString(MarkdownNode block) {
        String text = match(MAIN_TEXT);
        if (text == null) {
            return false;
        }
        block.appendChild(MarkdownNode.text(text));
        return true;
    }

    /** Resolves backslash escapes and character references (link destinations, titles, info strings). */
    static String unescape(String text) {
        return text.indexOf('\\') < 0 && text.indexOf('&') < 0 ? text : ENTITY_OR_ESCAPED_CHARACTER.matcher(text).replaceAll(match ->
                Matcher.quoteReplacement(match.group().charAt(0) == '\\' ? match.group().substring(1) : MarkdownSyntax.decodeEntity(match.group())));
    }

    /** A link label for matching: without brackets, whitespace collapsed, case folded (CommonMark 4.7). */
    static String normalizeLabel(String label) {
        StringBuilder builder = new StringBuilder(label.length());
        // Character by character, as .NET's invariant case mapping; folding maps ß and ẞ to "ss", which upper case alone does not.
        MarkdownSyntax.trim(inner(label), " \t\n\r").replaceAll("[ \t\n\r]+", " ").codePoints().map(Character::toLowerCase).forEach(c -> {
            if (c == 'ß') {
                builder.append("SS");
            } else {
                builder.appendCodePoint(Character.toUpperCase(c));
            }
        });
        return builder.toString();
    }

    /** Percent-encodes what a URL may not contain, keeping existing escapes (as the reference implementations). */
    static String normalizeUri(String uri) {
        StringBuilder builder = new StringBuilder(uri.length());
        for (int i = 0; i < uri.length(); i++) {
            char c = uri.charAt(i);
            boolean escape = c == '%' && i + 2 < uri.length() && NetChar.isAsciiHexDigit(uri.charAt(i + 1)) && NetChar.isAsciiHexDigit(uri.charAt(i + 2));
            if (escape || MarkdownSyntax.isAsciiLetterOrDigit(c) || ";/?:@&=+$,-_.!~*'()#".indexOf(c) >= 0) {
                builder.append(c);
                continue;
            }
            int code = uri.codePointAt(i);
            i += Character.charCount(code) - 1;
            String character = Character.isSurrogate(c) && code == c ? "\uFFFD" : Character.toString(code);
            for (byte value : character.getBytes(StandardCharsets.UTF_8)) {
                builder.append(String.format(Locale.ROOT, "%%%02X", value));
            }
        }
        return builder.toString();
    }

    /**
     * Parses one link reference definition at an index of the text into the map (the first definition of a label wins);
     * returns its length, 0 when there is none.
     */
    static int parseReference(String text, int start, Map<String, Reference> map) {
        MarkdownInlineParser parser = new MarkdownInlineParser(map, false);
        parser.subject = text;
        parser.position = start;
        return parser.parseReferenceHere() ? parser.position - start : 0;
    }

    private boolean parseReferenceHere() {
        int start = position;
        int length = parseLinkLabel();
        String label = subject.substring(start, start + length);

        // [^…]: is a GFM footnote definition, which Reglet keeps as text rather than taking it as a link.
        if (length == 0 || label.startsWith("[^") || peek() != ':') {
            return false;
        }
        position++;
        skipSpacesAndNewline();
        String destination = parseLinkDestination();
        if (destination == null) {
            return false;
        }
        int beforeTitle = position;
        skipSpacesAndNewline();
        String title = position != beforeTitle ? parseLinkTitle() : null;
        if (title == null) {
            title = "";
            position = beforeTitle;
        }
        boolean atLineEnd = atLineEnd();
        if (!atLineEnd && !title.isEmpty()) {
            title = "";
            position = beforeTitle;
            atLineEnd = atLineEnd();
        }
        String normalized = normalizeLabel(label);
        if (!atLineEnd || normalized.isEmpty()) {
            return false;
        }
        references.putIfAbsent(normalized, new Reference(destination, title));
        return true;
    }

    private boolean atLineEnd() {
        int end = position;
        while (end < subject.length() && MarkdownSyntax.isSpaceOrTab(subject.charAt(end))) {
            end++;
        }
        if (end == subject.length() || subject.charAt(end) == '\n') {
            position = Math.min(end + 1, subject.length());
            return true;
        }
        return false;
    }
}
