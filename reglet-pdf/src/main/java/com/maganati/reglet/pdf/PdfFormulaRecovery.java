package com.maganati.reglet.pdf;

import com.maganati.reglet.Equation;
import com.maganati.reglet.MathFraction;
import com.maganati.reglet.MathNary;
import com.maganati.reglet.MathNode;
import com.maganati.reglet.MathRadical;
import com.maganati.reglet.MathRow;
import com.maganati.reglet.MathScript;
import com.maganati.reglet.MathText;
import com.maganati.reglet.MathTextStyle;
import com.maganati.reglet.ReadWarning;
import com.maganati.reglet.internal.NetText;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Recovers display formulas (fractions, roots, scripts, sums, integrals) as equations (ADR-0034). */
final class PdfFormulaRecovery {
    private static final String RELATIONS = "=≈≠≤≥∼∝→⇒⇔<>≡≃";
    // .NET \d is a Unicode class; (?U) gives Java the same.
    private static final Pattern WORD = Pattern.compile("\\p{L}{6,}");
    private static final Pattern NUMERIC = Pattern.compile("(?U)\\d+[.,]?\\d*");
    private static final Pattern EQUATION_NUMBER = Pattern.compile("(?U)[,.;]?\\(\\d+(\\.\\d+)?[a-z]?\\)$");

    private PdfFormulaRecovery() {}

    private static boolean isText(List<PdfReaderLine> lines, int i) {
        return lines.get(i).image == null && !lines.get(i).segments.isEmpty();
    }

    private static double minX(PdfReaderLine line) {
        return line.segments.stream().mapToDouble(PdfTextSegment::x).min().orElseThrow();
    }

    private static double maxX(PdfReaderLine line) {
        return line.segments.stream().mapToDouble(PdfTextSegment::endX).max().orElseThrow();
    }

    private static boolean overlaps(PdfReaderLine line, double from, double to) {
        return maxX(line) > from - 1 && minX(line) < to + 1;
    }

    private static boolean containsChar(String set, String text) {
        return !text.isEmpty() && set.indexOf(text.charAt(0)) >= 0;
    }

    static List<PdfReaderLine> recoverFormulas(List<PdfReaderLine> lines, List<PdfTextSegment> rules, List<PdfTextSegment> ink, List<ReadWarning> warnings) {
        if (lines.isEmpty()) {
            return lines;
        }
        int[] parent = new int[lines.size()];
        for (int i = 0; i < parent.length; i++) {
            parent[i] = i;
        }
        Set<Integer> seeds = new LinkedHashSet<>();
        // Fraction bars: the main line sits just under the bar, numerator lines above, denominator lines below.
        for (PdfTextSegment rule : rules) {
            double length = rule.endX() - rule.x();
            if (length < 4 || length > 220) {
                continue;
            }
            List<Integer> near = new ArrayList<>();
            for (int i = 0; i < lines.size(); i++) {
                if (isText(lines, i) && overlaps(lines.get(i), rule.x() - (3 * lines.get(i).size), rule.endX() + (3 * lines.get(i).size))) {
                    near.add(i);
                }
            }
            List<Integer> mains = near.stream().filter(i -> Math.abs(lines.get(i).y - (rule.y() - (0.25 * lines.get(i).size))) <= 0.2 * lines.get(i).size).toList();
            if (mains.isEmpty()) {
                continue;
            }
            int main = mains.get(0);
            double size = lines.get(main).size;
            List<Integer> above = near.stream().filter(i -> i != main && overlaps(lines.get(i), rule.x(), rule.endX()) && lines.get(i).y > rule.y() + (0.1 * size)
                    && lines.get(i).y <= rule.y() + (1.7 * size)).toList();
            List<Integer> below = near.stream().filter(i -> i != main && overlaps(lines.get(i), rule.x(), rule.endX()) && lines.get(i).y < lines.get(main).y - (0.3 * size)
                    && lines.get(i).y >= rule.y() - (1.7 * size)).toList();
            if (above.isEmpty() || below.isEmpty()) {
                continue;
            }
            for (int member : above) {
                union(parent, main, member);
            }
            for (int member : below) {
                union(parent, main, member);
            }
            seeds.add(main);
        }
        // Big operators: lines with limits above and below (a limit line may also hold the limits of a neighbour).
        for (int i = 0; i < lines.size(); i++) {
            if (!isText(lines, i)) {
                continue;
            }
            for (PdfTextSegment op : lines.get(i).segments) {
                if (op.text().length() != 1 || MathNary.OPERATORS.indexOf(op.text().charAt(0)) < 0) {
                    continue;
                }
                for (int j = 0; j < lines.size(); j++) {
                    PdfReaderLine other = lines.get(j);
                    if (j != i && isText(lines, j) && other.size < op.size() * 0.9 && overlaps(other, op.x(), op.endX()) && Math.abs(other.y - op.y()) <= 2 * op.size()
                            && other.segments.stream().anyMatch(segment -> ((segment.x() + segment.endX()) / 2) >= op.x() - op.size()
                                    && ((segment.x() + segment.endX()) / 2) <= op.endX() + op.size())) {
                        union(parent, i, j);
                        seeds.add(i);
                    }
                }
            }
        }
        // Short, indented lines with a relation sign (display equations without any structure).
        List<Integer> prose = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            if (isText(lines, i) && lineText(lines.get(i)).length() >= 35) {
                prose.add(i);
            }
        }
        for (int i = 0; i < lines.size(); i++) {
            if (isText(lines, i) && isDisplayLine(lines.get(i), lines, prose)) {
                seeds.add(i);
            }
        }
        Map<Integer, List<Integer>> groups = new LinkedHashMap<>();
        for (int seed : seeds) {
            int root = find(parent, seed);
            if (!groups.containsKey(root)) {
                List<Integer> members = new ArrayList<>();
                for (int i = 0; i < lines.size(); i++) {
                    if (find(parent, i) == root) {
                        members.add(i);
                    }
                }
                groups.put(root, members);
            }
        }
        Map<Integer, PdfReaderLine> replace = new HashMap<>();
        Set<Integer> drop = new HashSet<>();
        for (List<Integer> members : groups.values()) {
            List<PdfTextSegment> segments = new ArrayList<>();
            members.forEach(i -> segments.addAll(lines.get(i).segments));
            double minY = segments.stream().mapToDouble(PdfTextSegment::y).min().orElseThrow() - 3;
            double maxY = segments.stream().mapToDouble(PdfTextSegment::y).max().orElseThrow() + 3;
            double left = segments.stream().mapToDouble(PdfTextSegment::x).min().orElseThrow();
            double right = segments.stream().mapToDouble(PdfTextSegment::endX).max().orElseThrow();
            double maxSize = segments.stream().mapToDouble(PdfTextSegment::size).max().orElseThrow();
            List<PdfTextSegment> inside = new ArrayList<>(rules.stream().filter(rule -> rule.y() >= minY - 6 && rule.y() <= maxY + (1.5 * maxSize) && rule.endX() > left - 1
                    && rule.x() < right + 1).toList());
            // A short rule in line with text and with nothing above or below is a minus sign.
            for (PdfTextSegment rule : new ArrayList<>(inside)) {
                PdfTextSegment neighbour = segments.stream().filter(segment -> !segment.text().isEmpty())
                        .min(Comparator.comparingDouble(segment -> Math.abs(segment.y() - rule.y() + (0.25 * segment.size())))).orElse(null);
                if (neighbour == null) {
                    continue;
                }
                double size = neighbour.size();
                boolean covered = segments.stream().anyMatch(segment -> ((segment.x() + segment.endX()) / 2) >= rule.x() && ((segment.x() + segment.endX()) / 2) <= rule.endX()
                        && Math.abs(segment.y() - (rule.y() - (0.25 * size))) > 0.3 * size);
                boolean inLine = segments.stream().anyMatch(segment -> Math.abs(segment.y() - (rule.y() - (0.25 * size))) <= 0.3 * size
                        && (Math.abs(segment.x() - rule.endX()) <= size || Math.abs(rule.x() - segment.endX()) <= size));
                if (rule.endX() - rule.x() <= 2.5 * size && !covered && inLine) {
                    segments.add(new PdfTextSegment(rule.x(), rule.y() - (0.25 * size), size, "−", false, false, false, rule.endX()));
                    inside.remove(rule);
                }
            }
            TrailingNumber number = trailingNumber(segments, lines, prose);
            if (number != null) {
                segments.remove(number.original());
                if (number.body() != null) {
                    segments.add(number.body());
                }
            }
            if (!looksLikeFormula(segments) || inDrawing(segments, ink, rules)) {
                continue;
            }
            // Word and other Unicode math producers mark italics in the letters themselves (U+1D400 block).
            boolean unicodeItalics = segments.stream().anyMatch(segment -> TextShaper.codePoints(segment.text()).length > 0
                    && java.util.Arrays.stream(TextShaper.codePoints(segment.text())).anyMatch(PdfFormulaRecovery::isMathAlphanumeric));
            MathNode root = new MathBuilder(inside, unicodeItalics).build(segments, 0);
            if (number != null) {
                root = new MathRow(List.of(root, new MathText(" " + NetText.trim(number.number().text()), MathTextStyle.NORMAL)));
            }
            if ((root instanceof MathText text && text.text().length() < 2) || (root instanceof MathRow row && row.items().stream().allMatch(item -> item instanceof MathText)
                    && segments.stream().noneMatch(segment -> containsChar(RELATIONS, segment.text())))) {
                continue;
            }
            int first = members.stream().mapToInt(Integer::intValue).min().orElseThrow();
            PdfReaderLine main = lines.get(members.stream().max(Comparator.comparingDouble((Integer i) -> lines.get(i).size).thenComparing(Comparator.reverseOrder())).orElseThrow());
            List<PdfTextSegment> ordered = new ArrayList<>(segments);
            ordered.sort(Comparator.comparingDouble(PdfTextSegment::y).reversed().thenComparingDouble(PdfTextSegment::x));
            StringBuilder alt = new StringBuilder();
            ordered.forEach(segment -> alt.append(segment.text()));
            String altText = alt.length() > 300 ? alt.substring(0, 300) : alt.toString();
            PdfReaderLine equation = new PdfReaderLine(main.y, main.size, new ArrayList<>());
            equation.segments.add(!segments.isEmpty() ? segments.get(0) : new PdfTextSegment(0, 0, 0, null, false, false, false, 0, 0, false, false, false));
            equation.image = new Equation(root).withAltText(altText);
            replace.put(first, equation);
            for (int member : members) {
                if (member != first) {
                    drop.add(member);
                }
            }
        }
        if (replace.isEmpty()) {
            return lines;
        }
        if (warnings.stream().noneMatch(warning -> warning.message().contains("formula"))) {
            warnings.add(new ReadWarning("PDF: display formulas were recovered as equations; the structure is a guess."));
        }
        List<PdfReaderLine> result = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            if (drop.contains(i)) {
                continue;
            }
            result.add(replace.getOrDefault(i, lines.get(i)));
        }
        return result;
    }

    private static int find(int[] parent, int i) {
        if (parent[i] == i) {
            return i;
        }
        parent[i] = find(parent, parent[i]);
        return parent[i];
    }

    private static void union(int[] parent, int a, int b) {
        parent[find(parent, a)] = find(parent, b);
    }

    static List<PdfTextSegment> resolveOperatorShapes(List<PdfTextSegment> segments) {
        List<PdfTextSegment> shapes = segments.stream().filter(PdfTextSegment::path).toList();
        if (shapes.isEmpty()) {
            return segments;
        }
        // Ink and vertical strokes stay for the formula check (a label inside a chart).
        List<PdfTextSegment> result = new ArrayList<>(segments.stream().filter(segment -> !segment.path() || segment.text().isEmpty() || segment.text().equals("|")).toList());
        List<PdfTextSegment> text = result.stream().filter(segment -> !segment.rule() && segment.image() < 0 && !NetText.trim(segment.text()).isEmpty()).toList();
        // Only in a formula: a relation sign close by, or (for a root sign) an overbar that starts where the sign ends.
        List<PdfTextSegment> rulesOnPage = result.stream().filter(PdfTextSegment::rule).toList();
        OperatorAdder add = (op, minX, maxX, center, height) -> {
            boolean inFormula = op.equals("√")
                    ? rulesOnPage.stream().anyMatch(rule -> Math.abs(rule.x() - maxX) <= 2 && rule.y() >= center && rule.y() <= center + (height / 2) + 2)
                    : text.stream().anyMatch(segment -> segment.text().chars().anyMatch(ch -> RELATIONS.indexOf(ch) >= 0) && Math.abs(segment.y() - center) <= height
                            && segment.x() <= maxX + (8 * height) && segment.endX() >= minX - (8 * height));
            if (!inFormula) {
                return;
            }
            double middle = (minX + maxX) / 2;
            // The size of the formula around it: the largest text close by (the limits next to it are smaller).
            List<PdfTextSegment> near = text.stream().filter(segment -> Math.abs(segment.y() - center) <= height
                    && Math.abs(((segment.x() + segment.endX()) / 2) - middle) <= 4 * height).toList();
            double size = !near.isEmpty() ? near.stream().mapToDouble(PdfTextSegment::size).max().orElseThrow() : height / 1.5;
            result.add(new PdfTextSegment(minX, center - (0.25 * size), size, op, false, false, false, maxX));
        };
        List<PdfTextSegment> legs = new ArrayList<>(shapes.stream().filter(shape -> shape.text().equals("|")).toList());
        for (PdfTextSegment rule : new ArrayList<>(result.stream().filter(PdfTextSegment::rule).toList())) {
            List<PdfTextSegment> hanging = legs.stream().filter(leg -> leg.x() >= rule.x() - 1 && leg.endX() <= rule.endX() + 1
                    && Math.abs(leg.y() + (leg.size() / 2) - rule.y()) <= 1.5).toList();
            if (hanging.size() >= 2) {
                double bottom = hanging.stream().mapToDouble(leg -> leg.y() - (leg.size() / 2)).min().orElseThrow();
                result.remove(rule);
                legs.removeIf(hanging::contains);
                result.removeIf(hanging::contains);
                add.add("∏", rule.x(), rule.endX(), (rule.y() + bottom) / 2, rule.y() - bottom);
            }
        }
        List<PdfTextSegment> integrals = new ArrayList<>(shapes.stream().filter(shape -> shape.text().equals("∫")).toList());
        integrals.sort(Comparator.comparingDouble((PdfTextSegment shape) -> Math.rint(shape.y())).reversed().thenComparingDouble(PdfTextSegment::x));
        List<PdfTextSegment> rings = shapes.stream().filter(shape -> shape.text().equals("○")).toList();
        for (int i = 0; i < integrals.size();) {
            PdfTextSegment first = integrals.get(i);
            int j = i + 1;
            while (j < integrals.size() && j - i < 3 && integrals.get(j).x() - integrals.get(j - 1).x() <= 0.6 * (integrals.get(j - 1).endX() - integrals.get(j - 1).x())
                    && Math.abs(integrals.get(j).y() - first.y()) < 1) {
                j++;
            }
            PdfTextSegment last = integrals.get(j - 1);
            boolean ring = rings.stream().anyMatch(r -> ((r.x() + r.endX()) / 2) >= first.x() && ((r.x() + r.endX()) / 2) <= last.endX() && Math.abs(r.y() - first.y()) <= first.size() / 2);
            String op = j - i == 1 ? (ring ? "∮" : "∫") : j - i == 2 ? "∬" : "∭";
            add.add(op, first.x(), last.endX(), first.y(), first.size());
            i = j;
        }
        for (PdfTextSegment shape : shapes) {
            if (shape.text().equals("∑") || shape.text().equals("⋃") || shape.text().equals("⋂") || shape.text().equals("√")) {
                add.add(shape.text(), shape.x(), shape.endX(), shape.y(), shape.size());
            }
        }
        return result;
    }

    @FunctionalInterface
    private interface OperatorAdder {
        void add(String op, double minX, double maxX, double center, double height);
    }

    private static boolean inDrawing(List<PdfTextSegment> segments, List<PdfTextSegment> ink, List<PdfTextSegment> rules) {
        double size = segments.stream().mapToDouble(PdfTextSegment::size).max().orElseThrow();
        double ownLeft = segments.stream().mapToDouble(PdfTextSegment::x).min().orElseThrow();
        double ownRight = segments.stream().mapToDouble(PdfTextSegment::endX).max().orElseThrow();
        double left = ownLeft - size;
        double right = ownRight + size;
        double bottom = segments.stream().mapToDouble(PdfTextSegment::y).min().orElseThrow() - size;
        double top = segments.stream().mapToDouble(PdfTextSegment::y).max().orElseThrow() + (2 * size);
        java.util.function.Predicate<PdfTextSegment> touches = piece -> piece.endX() >= left && piece.x() <= right && piece.y() + (piece.size() / 2) >= bottom
                && piece.y() - (piece.size() / 2) <= top;
        long touching = ink.stream().filter(touches).count() + rules.stream().filter(rule -> touches.test(rule) && (rule.x() < ownLeft - 1 || rule.endX() > ownRight + 1)).count();
        return touching >= 3;
    }

    private static boolean isMathAlphanumeric(int value) {
        return (value >= 0x1D400 && value <= 0x1D7FF) || value == 0x210E;
    }

    private static PdfTextSegment plainLetters(PdfTextSegment segment) {
        int[] codePoints = TextShaper.codePoints(segment.text());
        if (java.util.Arrays.stream(codePoints).noneMatch(PdfFormulaRecovery::isMathAlphanumeric)) {
            return segment;
        }
        StringBuilder text = new StringBuilder(segment.text().length());
        boolean italic = false;
        for (int value : codePoints) {
            String plain;
            if (value == 0x210E) {
                plain = "h";
            } else if (value >= 0x1D434 && value <= 0x1D467) {
                plain = String.valueOf((char) ((value - 0x1D434) < 26 ? 'A' + (value - 0x1D434) : 'a' + (value - 0x1D434 - 26)));
            } else if (value >= 0x1D6E2 && value <= 0x1D6FA) {
                plain = value - 0x1D6E2 == 17 ? "ϴ" : String.valueOf((char) (0x391 + (value - 0x1D6E2)));
            } else if (value >= 0x1D6FC && value <= 0x1D714) {
                plain = String.valueOf((char) (0x3B1 + (value - 0x1D6FC)));
            } else {
                plain = switch (value) {
                    case 0x1D715 -> "∂";
                    case 0x1D716 -> "ϵ";
                    case 0x1D717 -> "ϑ";
                    case 0x1D718 -> "ϰ";
                    case 0x1D719 -> "ϕ";
                    case 0x1D71A -> "ϱ";
                    case 0x1D71B -> "ϖ";
                    default -> null;
                };
            }
            italic |= plain != null;
            text.append(plain != null ? plain : new String(Character.toChars(value)));
        }
        return new PdfTextSegment(segment.x(), segment.y(), segment.size(), text.toString(), segment.bold(), italic, segment.unmapped(), segment.endX(), segment.image(),
                segment.rotated(), segment.rule(), segment.path());
    }

    private static List<PdfTextSegment> topDown(List<PdfTextSegment> segments) {
        List<PdfTextSegment> ordered = new ArrayList<>(segments);
        ordered.sort(Comparator.comparingDouble(PdfTextSegment::y).reversed().thenComparingDouble(PdfTextSegment::x));
        return ordered;
    }

    private static boolean looksLikeFormula(List<PdfTextSegment> segments) {
        List<PdfTextSegment> ordered = topDown(segments);
        String text = String.join(" ", ordered.stream().map(PdfTextSegment::text).toList());
        // Pieces often come one glyph at a time, so words are found in the text without separators.
        String joined = String.join("", ordered.stream().map(PdfTextSegment::text).toList());
        Matcher numbers = NUMERIC.matcher(text);
        int numberCount = 0;
        while (numbers.find()) {
            numberCount++;
        }
        long open = text.chars().filter(ch -> ch == '(').count();
        long close = text.chars().filter(ch -> ch == ')').count();
        return text.length() <= 120 && segments.size() <= 60 && !WORD.matcher(joined).find() && numberCount <= 6 && open == close;
    }

    private static String lineText(PdfReaderLine line) {
        List<PdfTextSegment> ordered = new ArrayList<>(line.segments);
        ordered.sort(Comparator.comparingDouble(PdfTextSegment::x));
        StringBuilder builder = new StringBuilder();
        ordered.forEach(segment -> builder.append(segment.text()));
        return builder.toString();
    }

    private record TrailingNumber(PdfTextSegment number, PdfTextSegment body, PdfTextSegment original) {}

    private static double medianOf(List<Double> values) {
        List<Double> sorted = new ArrayList<>(values);
        sorted.sort(null);
        return sorted.get(values.size() / 2);
    }

    private static TrailingNumber trailingNumber(List<PdfTextSegment> segments, List<PdfReaderLine> lines, List<Integer> prose) {
        // C# OrderByDescending(EndX).FirstOrDefault(): the first segment with the largest EndX.
        PdfTextSegment candidate = segments.isEmpty() ? null : firstMaxEndX(segments);
        String text = candidate != null && candidate.text() != null ? candidate.text() : "";
        Matcher match = EQUATION_NUMBER.matcher(text);
        if (!match.find() || prose.isEmpty() || (segments.size() < 2 && match.start() == 0)) {
            return null;
        }
        double proseRight = medianOf(prose.stream().map(i -> maxX(lines.get(i))).toList());
        if (candidate.endX() < proseRight - (2 * candidate.size())) {
            return null;
        }
        if (match.start() == 0) {
            return new TrailingNumber(candidate, null, candidate);
        }
        double split = candidate.x() + ((candidate.endX() - candidate.x()) * match.start() / text.length());
        PdfTextSegment body = new PdfTextSegment(candidate.x(), candidate.y(), candidate.size(), text.substring(0, match.start()), candidate.bold(), candidate.italic(),
                candidate.unmapped(), split, candidate.image(), candidate.rotated(), candidate.rule(), candidate.path());
        PdfTextSegment number = new PdfTextSegment(split, candidate.y(), candidate.size(), text.substring(match.start()), candidate.bold(), candidate.italic(),
                candidate.unmapped(), candidate.endX(), candidate.image(), candidate.rotated(), candidate.rule(), candidate.path());
        return new TrailingNumber(number, body, candidate);
    }

    private static PdfTextSegment firstMaxEndX(List<PdfTextSegment> segments) {
        PdfTextSegment best = segments.get(0);
        for (PdfTextSegment segment : segments) {
            if (segment.endX() > best.endX()) {
                best = segment;
            }
        }
        return best;
    }

    private static boolean isDisplayLine(PdfReaderLine line, List<PdfReaderLine> lines, List<Integer> prose) {
        String text = lineText(line);
        if (text.length() < 3 || text.length() > 70 || text.chars().noneMatch(ch -> RELATIONS.indexOf(ch) >= 0) || prose.isEmpty()) {
            return false;
        }
        List<PdfTextSegment> segments = line.segments;
        double biggest = segments.stream().mapToDouble(PdfTextSegment::size).max().orElseThrow();
        // Flush-left equations have no indent: a relation with scripts and no real words is enough.
        if (text.length() <= 60 && segments.stream().anyMatch(segment -> segment.size() < 0.85 * biggest) && looksLikeFormula(segments)) {
            return true;
        }
        long shortPieces = segments.stream().filter(segment -> NetText.trim(segment.text()).length() <= 2).count();
        if (shortPieces * 2 < segments.size()) {
            return false;
        }
        double center = (segments.stream().mapToDouble(PdfTextSegment::x).min().orElseThrow() + segments.stream().mapToDouble(PdfTextSegment::endX).max().orElseThrow()) / 2;
        List<PdfReaderLine> near = prose.stream().map(lines::get).filter(candidate -> minX(candidate) <= center && maxX(candidate) >= center).toList();
        if (near.isEmpty()) {
            return false;
        }
        double proseLeft = medianOf(near.stream().map(PdfFormulaRecovery::minX).toList());
        double proseRight = medianOf(near.stream().map(PdfFormulaRecovery::maxX).toList());
        double width = proseRight - proseLeft;
        PdfTextSegment lastPiece = firstMaxEndX(segments);
        Matcher tail = EQUATION_NUMBER.matcher(lastPiece.text());
        boolean tailFound = tail.find();
        double end;
        if (tailFound && tail.start() > 0) {
            end = lastPiece.x() + ((lastPiece.endX() - lastPiece.x()) * tail.start() / lastPiece.text().length());
        } else if (tailFound) {
            List<PdfTextSegment> others = segments.stream().filter(segment -> !segment.equals(lastPiece)).toList();
            end = (others.isEmpty() ? List.of(lastPiece) : others).stream().mapToDouble(PdfTextSegment::endX).max().orElseThrow();
        } else {
            end = lastPiece.endX();
        }
        return width > 0 && segments.stream().mapToDouble(PdfTextSegment::x).min().orElseThrow() >= proseLeft + (0.08 * width) && end <= proseRight - (0.08 * width);
    }

    /** Builds the math tree of a formula from its segments and rules. */
    private static final class MathBuilder {
        private final List<PdfTextSegment> rules;
        private final boolean unicodeItalics;

        private static final class Item {
            final boolean italic;
            final double x;
            final double endX;
            final double y;
            final double size;
            final String text;
            final MathNode node;
            final List<PdfTextSegment> sup = new ArrayList<>();
            final List<PdfTextSegment> sub = new ArrayList<>();

            Item(double x, double endX, double y, double size, String text, MathNode node, boolean italic) {
                this.x = x;
                this.endX = endX;
                this.y = y;
                this.size = size;
                this.text = text;
                this.node = node;
                this.italic = italic;
            }
        }

        MathBuilder(List<PdfTextSegment> rules, boolean unicodeItalics) {
            this.rules = rules;
            this.unicodeItalics = unicodeItalics;
        }

        // A bar used at one level must not be found again inside its own numerator, denominator or radicand.
        private MathBuilder inner(List<PdfTextSegment> done) {
            return new MathBuilder(rules.stream().filter(rule -> !done.contains(rule)).toList(), unicodeItalics);
        }

        MathNode build(List<PdfTextSegment> segments, int depth) {
            List<PdfTextSegment> work = new ArrayList<>(segments.stream().filter(segment -> !segment.rule() && !NetText.trim(segment.text()).isEmpty())
                    .map(PdfFormulaRecovery::plainLetters).toList());
            List<Item> items = new ArrayList<>();
            if (work.isEmpty()) {
                return new MathText(" ");
            }
            if (depth < 6) {
                double minX = work.stream().mapToDouble(PdfTextSegment::x).min().orElseThrow();
                double maxX = work.stream().mapToDouble(PdfTextSegment::endX).max().orElseThrow();
                double minY = work.stream().mapToDouble(PdfTextSegment::y).min().orElseThrow();
                double maxY = work.stream().mapToDouble(PdfTextSegment::y).max().orElseThrow();
                double maxSize = work.stream().mapToDouble(PdfTextSegment::size).max().orElseThrow();
                List<PdfTextSegment> local = new ArrayList<>(rules.stream().filter(rule -> rule.endX() > minX - 1 && rule.x() < maxX + 1 && rule.y() >= minY - 4
                        && rule.y() <= maxY + (1.4 * maxSize) && rule.endX() - rule.x() >= 4).toList());
                local.sort(Comparator.comparingDouble((PdfTextSegment rule) -> rule.endX() - rule.x()).reversed());
                List<PdfTextSegment> done = new ArrayList<>();
                for (PdfTextSegment rule : local) {
                    List<PdfTextSegment> covered = work.stream().filter(segment -> ((segment.x() + segment.endX()) / 2) >= rule.x() - 1
                            && ((segment.x() + segment.endX()) / 2) <= rule.endX() + 1).toList();
                    if (covered.isEmpty()) {
                        continue;
                    }
                    double size = covered.stream().mapToDouble(PdfTextSegment::size).max().orElseThrow();
                    if (done.stream().anyMatch(previous -> rule.x() >= previous.x() - 1 && rule.endX() <= previous.endX() + 1 && Math.abs(rule.y() - previous.y()) > 0.3 * size)) {
                        continue; // inside the numerator or denominator of a wider bar: found there
                    }
                    done.add(rule);
                    PdfTextSegment radical = work.stream().filter(segment -> segment.text().contains("√") && segment.endX() >= rule.x() - 5 && segment.endX() <= rule.x() + 3)
                            .findFirst().orElse(null);
                    boolean overbar = radical == null && covered.stream().allMatch(segment -> segment.y() < rule.y());
                    if (radical != null || overbar) {
                        List<PdfTextSegment> radicand = covered.stream().filter(segment -> segment.y() < rule.y() && segment.y() > rule.y() - (2 * size) && !segment.equals(radical))
                                .toList();
                        if (!radicand.isEmpty()) {
                            // The degree sits over the hook of the root sign, smaller and higher than its baseline.
                            List<PdfTextSegment> degree = radical == null ? List.of() : work.stream().filter(segment -> segment.x() < radical.x() + (0.5 * (radical.endX() - radical.x()))
                                    && segment.endX() >= radical.x() - (2 * size) && segment.size() < radical.size() * 0.8 && segment.y() > radical.y() && !radicand.contains(segment))
                                    .toList();
                            MathNode node = new MathRadical(inner(done).build(radicand, depth + 1), !degree.isEmpty() ? inner(done).build(degree, depth + 1) : null);
                            items.add(new Item(radical == null ? rule.x() : Math.min(radical.x(), rule.x()), rule.endX(),
                                    radicand.stream().mapToDouble(PdfTextSegment::y).min().orElseThrow(), size, "", node, false));
                            radicand.forEach(work::remove);
                            degree.forEach(work::remove);
                            if (radical != null) {
                                work.remove(radical);
                            }
                        }
                        continue;
                    }
                    List<PdfTextSegment> numerator = covered.stream().filter(segment -> segment.y() > rule.y()).toList();
                    List<PdfTextSegment> denominator = covered.stream().filter(segment -> segment.y() < rule.y()).toList();
                    if (numerator.isEmpty() || denominator.isEmpty()) {
                        continue;
                    }
                    items.add(new Item(rule.x(), rule.endX(), rule.y() - (0.25 * size), size, "",
                            new MathFraction(inner(done).build(numerator, depth + 1), inner(done).build(denominator, depth + 1)), false));
                    numerator.forEach(work::remove);
                    denominator.forEach(work::remove);
                }
            }
            if (work.isEmpty() && items.isEmpty()) {
                return new MathText(" ");
            }
            double mainSize = Math.max(work.isEmpty() ? 0 : work.stream().mapToDouble(PdfTextSegment::size).max().orElseThrow(),
                    items.isEmpty() ? 0 : items.stream().mapToDouble(item -> item.size).max().orElseThrow());
            List<Item> all = new ArrayList<>(items);
            List<PdfTextSegment> scripts = new ArrayList<>();
            List<PdfTextSegment> byX = new ArrayList<>(work);
            byX.sort(Comparator.comparingDouble(PdfTextSegment::x));
            for (PdfTextSegment segment : byX) {
                if (segment.size() >= mainSize * 0.8 || segment.text().length() > 3) {
                    all.add(new Item(segment.x(), segment.endX(), segment.y(), segment.size(), segment.text(), null, segment.italic()));
                } else {
                    scripts.add(segment);
                }
            }
            all.sort(Comparator.comparingDouble(item -> item.x));
            for (PdfTextSegment script : scripts) {
                double center = (script.x() + script.endX()) / 2;
                Item owner = all.stream().filter(item -> item.text.length() == 1 && "∑∏⋃⋂".indexOf(item.text.charAt(0)) >= 0 && center >= item.x - 1 && center <= item.endX + 1)
                        .findFirst().orElse(null);
                if (owner == null) {
                    for (int i = all.size() - 1; i >= 0; i--) {
                        if (all.get(i).x < script.x() + (0.3 * script.size())) {
                            owner = all.get(i);
                            break;
                        }
                    }
                }
                if (owner == null) {
                    all.add(0, new Item(script.x(), script.endX(), script.y(), script.size(), script.text(), null, script.italic()));
                    continue;
                }
                double offset = script.y() - owner.y;
                if (offset > 0.2 * mainSize) {
                    owner.sup.add(script);
                } else if (offset < -0.2 * mainSize) {
                    owner.sub.add(script);
                } else {
                    all.add(new Item(script.x(), script.endX(), script.y(), script.size(), script.text(), null, script.italic()));
                    all.sort(Comparator.comparingDouble(item -> item.x));
                }
            }
            return row(all, depth);
        }

        private MathNode row(List<Item> all, int depth) {
            List<MathNode> nodes = new ArrayList<>();
            StringBuilder pending = new StringBuilder();
            MathTextStyle[] pendingStyle = {null};
            Item last = null;
            Runnable flush = () -> {
                if (pending.length() > 0) {
                    nodes.add(new MathText(pending.toString(), pendingStyle[0] != null ? pendingStyle[0] : MathTextStyle.NORMAL));
                    pending.setLength(0);
                    pendingStyle[0] = null;
                }
            };
            for (int index = 0; index < all.size(); index++) {
                Item item = all.get(index);
                double gap = last == null ? 0 : item.x - last.endX;
                boolean hasScripts = !item.sup.isEmpty() || !item.sub.isEmpty();
                MathNode node = item.node;
                if (node == null && item.text.length() == 1 && MathNary.OPERATORS.indexOf(item.text.charAt(0)) >= 0) {
                    int stop = index + 1;
                    while (stop < all.size() && !isOperatorItem(all.get(stop))) {
                        stop++;
                    }
                    MathNode body = stop > index + 1 ? row(new ArrayList<>(all.subList(index + 1, stop)), depth + 1) : new MathText(" ");
                    flush.run();
                    nodes.add(new MathNary(item.text.charAt(0), body, !item.sub.isEmpty() ? build(item.sub, depth + 1) : null, !item.sup.isEmpty() ? build(item.sup, depth + 1) : null));
                    index = stop - 1;
                    last = all.get(Math.max(0, stop - 1));
                    continue;
                }
                MathTextStyle style = unicodeItalics ? (item.italic ? MathTextStyle.ITALIC : MathTextStyle.NORMAL)
                        : item.text.length() == 1 && Character.isLetter(item.text.charAt(0)) ? MathTextStyle.ITALIC : MathTextStyle.NORMAL;
                if (node == null && !hasScripts) {
                    if ((pendingStyle[0] != null && pendingStyle[0] != style) || (gap > 0.25 * item.size && pending.length() > 0)) {
                        if (pendingStyle[0] == style || pendingStyle[0] == null) {
                            pending.append(' ');
                        } else {
                            flush.run();
                        }
                    }
                    if (pendingStyle[0] == null) {
                        pendingStyle[0] = style;
                    }
                    pending.append(item.text);
                } else {
                    flush.run();
                    if (node == null) {
                        node = new MathText(item.text, style);
                    }
                    if (hasScripts) {
                        node = new MathScript(node, !item.sup.isEmpty() ? build(item.sup, depth + 1) : null, !item.sub.isEmpty() ? build(item.sub, depth + 1) : null);
                    }
                    nodes.add(node);
                }
                last = item;
            }
            flush.run();
            return nodes.size() == 1 ? nodes.get(0) : new MathRow(nodes);
        }

        private static boolean isOperatorItem(Item item) {
            return item.node == null && item.text.length() == 1 && (RELATIONS.indexOf(item.text.charAt(0)) >= 0 || "+−-±∓".indexOf(item.text.charAt(0)) >= 0);
        }
    }

}
