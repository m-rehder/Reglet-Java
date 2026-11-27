package io.github.mrehder.reglet.internal;

import io.github.mrehder.reglet.DocumentTemplate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * Detects {@code {{Name}}} placeholders in contiguous text. The DOCX and ODT binders use the same
 * detection so that the syntax does not diverge. Internal API.
 */
public final class TemplatePlaceholders {
    /** A placeholder: start, end (exclusive) and name. */
    public record Match(int start, int end, String name) {}

    /** A range to delete. */
    public record Range(int start, int end) {}

    /** The ranges to delete and the placeholders to bind, as offsets into the text. */
    public record Resolution(List<Range> deletions, List<Match> placeholders) {}

    private record Open(int start, int markerEnd, boolean keep) {}

    private TemplatePlaceholders() {}

    /**
     * Replaces the placeholders of one repeated row in a single pass: a value that itself contains
     * {@code {{Name}}} stays literal. Unknown or null fields keep their placeholder.
     */
    public static String replaceFields(String text, String rowMarker, Map<String, String> data, UnaryOperator<String> protect) {
        if (!rowMarker.isEmpty()) {
            text = text.replace(rowMarker, "");
        }
        StringBuilder builder = new StringBuilder(text.length());
        int position = 0;
        for (Match match : find(text)) {
            String value = data.get(match.name());
            if (value != null) {
                builder.append(text, position, match.start()).append(protect == null ? value : protect.apply(value));
                position = match.end();
            }
        }
        return builder.append(text, position, text.length()).toString();
    }

    /** All placeholders in the text in document order; unclosed or empty markers are skipped. */
    public static List<Match> find(String text) {
        List<Match> matches = new ArrayList<>();
        int index = 0;
        while (index < text.length()) {
            int open = text.indexOf(DocumentTemplate.OPENING_DELIMITER, index);
            if (open < 0) {
                break;
            }
            int nameStart = open + DocumentTemplate.OPENING_DELIMITER.length();
            int close = text.indexOf(DocumentTemplate.CLOSING_DELIMITER, nameStart);
            if (close < 0) {
                break;
            }
            String name = text.substring(nameStart, close);
            if (!name.isEmpty() && name.indexOf('{') < 0 && name.indexOf('}') < 0) {
                matches.add(new Match(open, close + DocumentTemplate.CLOSING_DELIMITER.length(), name));
            }
            index = close + DocumentTemplate.CLOSING_DELIMITER.length();
        }
        return matches;
    }

    /**
     * Moves every placeholder that is split over several text nodes completely into the node where it
     * starts; text outside the placeholders stays in its node. Returns whether a value changed.
     */
    public static boolean joinSplitPlaceholders(String[] values) {
        String text = String.join("", values);
        int[] offsets = new int[values.length];
        for (int index = 0, total = 0; index < values.length; index++) {
            offsets[index] = total;
            total += values[index].length();
        }
        // Later matches only change nodes behind the earlier ones, so the lookup can stay fixed.
        int[] nodes = java.util.stream.IntStream.range(0, values.length).filter(index -> !values[index].isEmpty()).toArray();
        int[] starts = Arrays.stream(nodes).map(index -> offsets[index]).toArray();
        boolean changed = false;
        List<Match> matches = find(text);
        for (int match = matches.size() - 1; match >= 0; match--) {
            int start = matches.get(match).start();
            int end = matches.get(match).end();
            int first = nodeAt(nodes, starts, start);
            int last = nodeAt(nodes, starts, end - 1);
            if (first == last) {
                continue;
            }
            String tail = values[last].substring(end - offsets[last]);
            values[first] = values[first].substring(0, start - offsets[first]) + text.substring(start, end);
            for (int index = first + 1; index < last; index++) {
                values[index] = "";
            }
            values[last] = tail;
            changed = true;
        }
        return changed;
    }

    private static int nodeAt(int[] nodes, int[] starts, int position) {
        int index = Arrays.binarySearch(starts, position);
        index = index < 0 ? ~index - 1 : index;
        return index < 0 ? 0 : nodes[index];
    }

    /**
     * Resolves {@code {{If Name}}…{{EndIf}}} regions (phase AB, AB02) and the remaining placeholders.
     *
     * @param conditions the conditions, or null
     */
    public static Resolution resolve(String text, Map<String, Boolean> conditions) {
        List<Range> deletions = new ArrayList<>();
        List<Match> placeholders = new ArrayList<>();
        List<Open> stack = new ArrayList<>();
        int dropped = 0; // open regions whose content goes away
        for (Match match : find(text)) {
            String name = match.name();
            if (name.startsWith("If:") || name.startsWith("If ")) {
                String conditionName = NetText.trim(name.substring(3));
                boolean keep = conditions != null && Boolean.TRUE.equals(conditions.get(conditionName));
                stack.add(new Open(match.start(), match.end(), keep));
                dropped += keep ? 0 : 1;
                continue;
            }
            if (name.equals("EndIf")) {
                if (stack.isEmpty()) {
                    deletions.add(new Range(match.start(), match.end()));
                    continue;
                }
                Open region = stack.remove(stack.size() - 1);
                dropped -= region.keep() ? 0 : 1;
                if (!region.keep()) {
                    // An enclosing region that is removed as a whole already covers this one.
                    if (dropped == 0) {
                        deletions.add(new Range(region.start(), match.end()));
                    }
                } else if (dropped == 0) {
                    deletions.add(new Range(region.start(), region.markerEnd()));
                    deletions.add(new Range(match.start(), match.end()));
                }
                continue;
            }
            if (dropped == 0) {
                placeholders.add(match);
            }
        }
        for (Open region : stack) {
            deletions.add(new Range(region.start(), region.markerEnd()));
        }
        return new Resolution(deletions, placeholders);
    }

    /** The condition name when the text is exactly an {@code {{If:Name}}} marker, else null. */
    public static String ifMarker(String text) {
        if (text.length() < 6 || !text.startsWith("{{If") || !text.endsWith("}}") || (text.charAt(4) != ':' && text.charAt(4) != ' ')) {
            return null;
        }
        String marker = text.substring(4, text.length() - 2);
        int start = 0;
        while (start < marker.length() && (marker.charAt(start) == ':' || marker.charAt(start) == ' ')) {
            start++;
        }
        marker = NetText.trim(marker.substring(start));
        // "{{If:a}}text{{EndIf}}" is a whole condition in one block, not a marker.
        if (marker.isEmpty() || marker.indexOf('{') >= 0 || marker.indexOf('}') >= 0) {
            return null;
        }
        return marker;
    }
}
