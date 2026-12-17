package com.maganati.reglet.html.internal;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import com.maganati.reglet.internal.Cancellation;
import com.maganati.reglet.internal.NetChar;

/**
 * The rules of the document's {@code <style>} elements (ADR-0049): each element gets the declarations of the rules that
 * match it, in the order of the cascade, ahead of its own {@code style} attribute, so the rest of the reader sees one
 * {@code style} as before. Selectors: type, {@code *}, {@code .class}, {@code #id}, compounds of them and the descendant
 * and child combinators; rules for print and all media, not screen-only ones.
 */
public final class HtmlStylesheet {
    private HtmlStylesheet() {}

    private record Compound(String tag, List<String> classes, String id) {}

    /** A selector from right to left: the element's compound first; {@code child} tells how it joins the next one. */
    private record Selector(Compound[] parts, boolean[] child, int specificity) {}

    private record Rule(Selector selector, int order, List<Map.Entry<String, String>> declarations) {}

    /** The most rule parts times elements the reader matches; a larger stylesheet on a larger document is left out. */
    private static final long MAX_WORK = 20_000_000;

    /** The most declarations copied into the elements' styles (each matching element gets its own copy; a match counts at least 1). */
    private static final long MAX_COPIES = 2_000_000;

    /** The most compounds in one selector; @media blocks nested deeper than {@link #MAX_NESTING} are left out. */
    private static final int MAX_PARTS = 32;

    private static final int MAX_NESTING = 8;

    public static void apply(HtmlNode root, Consumer<String> warn) {
        String css = collect(root);
        if (css.isEmpty()) {
            return;
        }

        List<Rule> rules = new ArrayList<>();
        parse(stripComments(css), rules, warn, 0);
        if (rules.isEmpty()) {
            return;
        }

        List<HtmlNode> elements = new ArrayList<>();
        Deque<HtmlNode> stack = new ArrayDeque<>();
        stack.push(root);
        while (!stack.isEmpty()) {
            HtmlNode node = stack.pop();
            for (HtmlNode child : node.children) {
                stack.push(child);
            }

            if (!node.isText() && node.parent != null) {
                node.index = elements.size();
                elements.add(node);
            }
        }

        // A compound costs one test and one more for each of its classes.
        long parts = rules.stream().flatMap(rule -> Arrays.stream(rule.selector().parts())).mapToLong(part -> 1L + part.classes().size()).sum();
        if (parts * elements.size() > MAX_WORK) {
            warn.accept("HTML: the stylesheet is too large for a document of this size; it is left out.");
            return;
        }

        // The class words of each element, split once (not per rule: a long class attribute made that quadratic).
        List<Set<String>> classes = new ArrayList<>(elements.size());
        for (HtmlNode element : elements) {
            String value = element.attribute("class");
            classes.add(value == null ? Set.of() : new HashSet<>(HtmlStyles.words(value)));
        }

        // Rule by rule (so in their order), each with its own memo of the ancestor searches.
        List<List<Rule>> matched = new ArrayList<>(elements.size());
        for (int i = 0; i < elements.size(); i++) {
            matched.add(null);
        }
        long copies = 0;
        for (Rule rule : rules) {
            Cancellation.check();
            Matcher matcher = new Matcher(rule.selector(), elements.size(), classes);
            for (HtmlNode element : elements) {
                if (matcher.matches(0, element)) {
                    if (matched.get(element.index) == null) {
                        matched.set(element.index, new ArrayList<>());
                    }
                    matched.get(element.index).add(rule);
                    copies += Math.max(1, rule.declarations().size());
                    if (copies > MAX_COPIES) {
                        warn.accept("HTML: the stylesheet is too large for a document of this size; it is left out.");
                        return;
                    }
                }
            }
        }

        for (HtmlNode element : elements) {
            List<Rule> list = matched.get(element.index);
            if (list == null) {
                continue;
            }

            Map<String, String> merged = new LinkedHashMap<>();
            list.sort(Comparator.comparingInt(rule -> rule.selector().specificity())); // stable: equal ones keep their order
            for (Rule rule : list) {
                for (Map.Entry<String, String> declaration : rule.declarations()) {
                    merged.remove(declaration.getKey());
                    merged.put(declaration.getKey(), declaration.getValue());
                }
            }
            for (Map.Entry<String, String> declaration : HtmlStyles.declarations(element.attribute("style")).entrySet()) {
                merged.remove(declaration.getKey());
                merged.put(declaration.getKey(), declaration.getValue());
            }

            StringBuilder style = new StringBuilder();
            for (Map.Entry<String, String> declaration : merged.entrySet()) {
                if (!style.isEmpty()) {
                    style.append(';');
                }
                style.append(declaration.getKey()).append(':').append(declaration.getValue());
            }
            element.attributes.put("style", style.toString());
        }
    }

    /** The text of the style elements for print, in document order (without recursion: the tree is foreign). */
    private static String collect(HtmlNode root) {
        StringBuilder css = new StringBuilder();
        Deque<HtmlNode> stack = new ArrayDeque<>();
        stack.push(root);
        while (!stack.isEmpty()) {
            HtmlNode node = stack.pop();
            if ("style".equals(node.name)) {
                if (forPrint(node.attribute("media"))) {
                    css.append(node.textContent()).append('\n');
                }
                continue;
            }

            for (int i = node.children.size() - 1; i >= 0; i--) {
                if (!node.children.get(i).isText()) {
                    stack.push(node.children.get(i));
                }
            }
        }
        return css.toString();
    }

    /** A media list that applies to print: none, or one naming print or all (a bare feature query counts as all). */
    private static boolean forPrint(String media) {
        if (NetChar.isNullOrWhiteSpace(media)) {
            return true;
        }

        for (String query : media.split(",", -1)) {
            List<String> words = new ArrayList<>();
            for (String word : HtmlStyles.trim(query).toLowerCase(Locale.ROOT).split(" ", -1)) {
                if (!word.isEmpty()) {
                    words.add(word);
                }
            }
            if (words.isEmpty() || words.get(0).equals("print") || words.get(0).equals("all") || words.get(0).startsWith("(")
                    || (words.size() >= 2 && words.get(0).equals("only") && (words.get(1).equals("print") || words.get(1).equals("all")))) {
                return true;
            }
        }
        return false;
    }

    public static String stripComments(String css) {
        StringBuilder builder = new StringBuilder(css.length());
        for (int i = 0; i < css.length(); i++) {
            if (css.charAt(i) == '/' && i + 1 < css.length() && css.charAt(i + 1) == '*') {
                int end = css.indexOf("*/", i + 2);
                i = end < 0 ? css.length() : end + 1;
                builder.append(' ');
                continue;
            }

            builder.append(css.charAt(i));
        }

        return builder.toString();
    }

    // Recursion only into @media blocks, at most MAX_NESTING deep.
    private static void parse(String css, List<Rule> rules, Consumer<String> warn, int nesting) {
        int i = 0;
        int open = -1;
        while (i < css.length()) {
            // The brace found for an at-rule without a block is kept: searched and cut out again for each of them,
            // a long run of "@a;" was quadratic.
            if (open < i) {
                open = css.indexOf('{', i);
            }
            if (open < 0) {
                return;
            }

            // A stray ";" between rules is skipped, as browsers do.
            while (i < open && (css.charAt(i) == ';' || NetChar.isWhiteSpace(css.charAt(i)))) {
                i++;
            }

            // Only up to the brace: searching to the end for every rule made a long sheet without ";" quadratic.
            int semicolon = css.charAt(i) == '@' ? css.indexOf(';', i, open) : -1;
            if (semicolon >= 0) {
                i = semicolon + 1; // @import, @charset: nothing to read
                continue;
            }

            String prelude = HtmlStyles.trim(css.substring(i, open));
            int close = blockEnd(css, open);
            String body = css.substring(open + 1, close);
            i = close + 1;
            if (prelude.regionMatches(true, 0, "@media", 0, 6)) {
                if (forPrint(prelude.substring(6)) && nesting < MAX_NESTING) {
                    parse(body, rules, warn, nesting + 1);
                }
            } else if (prelude.startsWith("@")) {
                // @page, @font-face, @keyframes: not rules for elements.
            } else {
                List<Map.Entry<String, String>> declarations = new ArrayList<>();
                for (Map.Entry<String, String> pair : HtmlStyles.declarations(body).entrySet()) {
                    String value = importantLess(pair.getValue());
                    if (!value.isEmpty()) {
                        declarations.add(Map.entry(pair.getKey(), value));
                    }
                }
                for (String text : prelude.split(",", -1)) {
                    Selector selector = parseSelector(text);
                    if (selector != null) {
                        rules.add(new Rule(selector, rules.size(), declarations));
                    } else if (!HtmlStyles.trim(text).isEmpty()) {
                        warn.accept("HTML: CSS selectors with attributes, pseudo-classes, sibling combinators or more than 32 parts are not supported; their rules are left out.");
                    }
                }
            }
        }
    }

    /** The index of the brace that closes the block opened at {@code open}, or the end of the text. */
    private static int blockEnd(String css, int open) {
        int depth = 0;
        for (int i = open; i < css.length(); i++) {
            if (css.charAt(i) == '{') {
                depth++;
            } else if (css.charAt(i) == '}' && --depth == 0) {
                return i;
            }
        }

        return css.length();
    }

    // shortcut: !important is read as a normal declaration, so an inline style still wins; real !important ordering when a
    // document relies on it.
    private static String importantLess(String value) {
        int bang = value.indexOf('!');
        return HtmlStyles.trim(bang >= 0 && HtmlStyles.trim(value.substring(bang + 1)).equalsIgnoreCase("important") ? value.substring(0, bang) : value);
    }

    private static Selector parseSelector(String text) {
        List<String> tokens = HtmlStyles.words(text.replace(">", " > "));
        if (tokens.isEmpty()) {
            return null;
        }

        List<Compound> parts = new ArrayList<>();
        List<Boolean> child = new ArrayList<>();
        int specificity = 0;
        boolean nextIsChild = false;
        for (String token : tokens) {
            if (token.equals(">")) {
                if (parts.isEmpty() || nextIsChild) {
                    return null;
                }

                nextIsChild = true;
                continue;
            }

            Compound compound = parseCompound(token);
            if (compound == null) {
                return null;
            }

            if (!parts.isEmpty()) {
                child.add(nextIsChild);
            }

            nextIsChild = false;
            parts.add(compound);
            specificity += (compound.id() == null ? 0 : 100) + compound.classes().size() * 10 + (compound.tag() == null ? 0 : 1);
        }

        if (nextIsChild || parts.size() > MAX_PARTS) {
            return null;
        }

        Compound[] reversed = new Compound[parts.size()];
        for (int i = 0; i < reversed.length; i++) {
            reversed[i] = parts.get(parts.size() - 1 - i);
        }
        boolean[] joins = new boolean[child.size()];
        for (int i = 0; i < joins.length; i++) {
            joins[i] = child.get(child.size() - 1 - i);
        }
        return new Selector(reversed, joins, specificity);
    }

    private static int nameEnd(String text, int from) {
        while (from < text.length() && (Character.isLetterOrDigit(text.charAt(from)) || text.charAt(from) == '-' || text.charAt(from) == '_')) {
            from++;
        }

        return from;
    }

    private static Compound parseCompound(String token) {
        String tag = null;
        String id = null;
        List<String> classes = new ArrayList<>();
        int i = 0;
        if (token.charAt(0) == '*') {
            i = 1;
        } else if (Character.isLetter(token.charAt(0))) {
            i = nameEnd(token, 0);
            tag = token.substring(0, i).toLowerCase(Locale.ROOT);
        }

        while (i < token.length()) {
            char kind = token.charAt(i);
            int end = nameEnd(token, i + 1);
            if ((kind != '.' && kind != '#') || end == i + 1) {
                return null;
            }

            if (kind == '.') {
                classes.add(token.substring(i + 1, end));
            } else {
                id = token.substring(i + 1, end);
            }

            i = end;
        }

        return new Compound(tag, classes, id);
    }

    /**
     * Matches one selector against elements. Whether some ancestor of an element matches the selector from a part on is
     * remembered per part and element, so a selector such as {@code z * * * *} on a deep tree costs parts × elements, not
     * every combination of ancestors.
     */
    private static final class Matcher {
        private final Selector selector;
        private final int count;
        private final BitSet known;
        private final BitSet found;
        private final List<Set<String>> classes;

        Matcher(Selector selector, int count, List<Set<String>> classes) {
            this.selector = selector;
            this.count = count;
            this.classes = classes;
            int size = Math.multiplyExact(selector.parts().length, count);
            this.known = new BitSet(size);
            this.found = new BitSet(size);
        }

        // Recursion is bounded by the selector's parts (at most 32), not by the tree.
        boolean matches(int index, HtmlNode element) {
            if (!HtmlStylesheet.matches(selector.parts()[index], element, classes.get(element.index))) {
                return false;
            }

            if (index == selector.parts().length - 1) {
                return true;
            }

            HtmlNode parent = element.parent;
            return parent != null && parent.parent != null
                    && (selector.child()[index] ? matches(index + 1, parent) : inAncestors(index + 1, parent));
        }

        /** Whether {@code element} or one of its ancestors matches the selector from {@code index} on. */
        private boolean inAncestors(int index, HtmlNode element) {
            List<HtmlNode> path = new ArrayList<>();
            boolean result = false;
            for (HtmlNode node = element; node != null && node.parent != null; node = node.parent) {
                int slot = index * count + node.index;
                if (known.get(slot)) {
                    result = found.get(slot);
                    break;
                }

                path.add(node);
                if (matches(index, node)) {
                    result = true;
                    break;
                }
            }

            for (HtmlNode node : path) {
                known.set(index * count + node.index);
                found.set(index * count + node.index, result);
            }

            return result;
        }
    }

    private static boolean matches(Compound compound, HtmlNode element, Set<String> classes) {
        if ((compound.tag() != null && !compound.tag().equals(element.name))
                || (compound.id() != null && !compound.id().equals(element.attribute("id")))) {
            return false;
        }

        return classes.containsAll(compound.classes());
    }
}
