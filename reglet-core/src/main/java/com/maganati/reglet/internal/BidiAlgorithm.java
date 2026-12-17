package com.maganati.reglet.internal;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;

/**
 * Unicode bidirectional algorithm (UAX #9) for direction-correct output (phase P, P04). Works on code
 * points and uses the generated Unicode data. Internal API.
 */
public final class BidiAlgorithm {
    private static final int MAX_DEPTH = 125;
    private static final int MAX_BRACKET_STACK = 63;

    /**
     * Result of the bidi resolution: embedding level per character.
     *
     * @param levels the levels (0–126)
     * @param removed the characters removed by X9
     */
    public record Result(byte[] levels, boolean[] removed) {}

    private record Run(int start, int end, int level) {}

    private record Entry(int level, BidiClass override, boolean isolate) {}

    private BidiAlgorithm() {}

    /** Determines the paragraph direction P2/P3 (0 = LTR, 1 = RTL); isolated text is skipped. */
    public static int paragraphLevel(int[] codePoints) {
        int isolateDepth = 0;
        for (int codePoint : codePoints) {
            BidiClass bidiClass = BidiData.bidiClass(codePoint);
            if (bidiClass == BidiClass.LRI || bidiClass == BidiClass.RLI || bidiClass == BidiClass.FSI) {
                isolateDepth++;
                continue;
            }
            if (bidiClass == BidiClass.PDI) {
                isolateDepth = Math.max(0, isolateDepth - 1);
                continue;
            }
            if (bidiClass == BidiClass.B) {
                break;
            }
            if (isolateDepth > 0) {
                continue;
            }
            if (bidiClass == BidiClass.L) {
                return 0;
            }
            if (bidiClass == BidiClass.R || bidiClass == BidiClass.AL) {
                return 1;
            }
        }
        return 0;
    }

    /** Resolves the embedding levels of a paragraph. */
    public static Result resolve(int[] codePoints, int paragraphLevel) {
        // Without right-to-left letters, Arabic digits and explicit embeddings every character of a left-to-right
        // paragraph resolves to level 0 (W7 turns European digits into L); most text never needs the full algorithm.
        boolean[] removed = new boolean[codePoints.length];
        for (int i = 0; i < codePoints.length; i++) {
            BidiClass bidiClass = BidiData.bidiClass(codePoints[i]);
            if (paragraphLevel != 0 || bidiClass == BidiClass.R || bidiClass == BidiClass.AL || bidiClass == BidiClass.AN
                || bidiClass.compareTo(BidiClass.LRE) >= 0) {
                return resolveFull(codePoints, paragraphLevel);
            }
            removed[i] = bidiClass == BidiClass.BN;
        }
        return new Result(new byte[codePoints.length], removed);
    }

    /** The full algorithm, without the shortcut for left-to-right text. */
    static Result resolveFull(int[] codePoints, int paragraphLevel) {
        int count = codePoints.length;
        BidiClass[] original = new BidiClass[count];
        for (int i = 0; i < count; i++) {
            original[i] = BidiData.bidiClass(codePoints[i]);
        }
        BidiClass[] types = original.clone();
        byte[] levels = new byte[count];
        boolean[] removed = new boolean[count];
        int[] matchingPdi = new int[count];
        int[] matchingIsolate = new int[count];
        matchIsolates(original, matchingPdi, matchingIsolate);
        applyExplicitLevels(codePoints, original, types, levels, removed, matchingPdi, paragraphLevel);
        List<Integer> order = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            if (!removed[i]) {
                order.add(i);
            }
        }
        List<Run> runs = buildRuns(order, levels);
        int[] runOf = new int[count];
        Arrays.fill(runOf, -1);
        for (int r = 0; r < runs.size(); r++) {
            for (int s = runs.get(r).start(); s <= runs.get(r).end(); s++) {
                runOf[order.get(s)] = r;
            }
        }
        // Continuation of a sequence run across an isolate with a matching PDI.
        int[] next = new int[runs.size()];
        Arrays.fill(next, -1);
        for (int r = 0; r < runs.size(); r++) {
            int lastIndex = order.get(runs.get(r).end());
            if (isIsolate(original[lastIndex]) && matchingPdi[lastIndex] >= 0) {
                next[r] = runOf[matchingPdi[lastIndex]];
            }
        }
        for (int r = 0; r < runs.size(); r++) {
            int firstIndex = order.get(runs.get(r).start());
            if (original[firstIndex] == BidiClass.PDI && matchingIsolate[firstIndex] >= 0) {
                continue; // a continuation, not the start of a sequence
            }
            List<Integer> sequence = new ArrayList<>();
            for (int cursor = r; cursor >= 0; cursor = next[cursor]) {
                for (int s = runs.get(cursor).start(); s <= runs.get(cursor).end(); s++) {
                    sequence.add(order.get(s));
                }
            }
            resolveSequence(codePoints, original, types, sequence, runs.get(r).level(), levels, paragraphLevel);
        }
        // I1/I2: implicit levels based on the resolved types.
        for (int index : order) {
            int level = levels[index];
            BidiClass type = types[index];
            if ((level & 1) == 0) {
                if (type == BidiClass.R) {
                    level++;
                } else if (type == BidiClass.EN || type == BidiClass.AN) {
                    level += 2;
                }
            } else if (type == BidiClass.L || type == BidiClass.EN || type == BidiClass.AN) {
                level++;
            }
            levels[index] = (byte) level;
        }
        // X9 retained: a removed character takes the level of its neighbour so it never splits a run.
        for (int i = 0; i < count; i++) {
            if (removed[i]) {
                int neighbour = i - 1;
                if (neighbour < 0) {
                    neighbour = -1;
                    for (int j = 0; j < count; j++) {
                        if (!removed[j]) {
                            neighbour = j;
                            break;
                        }
                    }
                }
                levels[i] = neighbour >= 0 ? levels[neighbour] : (byte) paragraphLevel;
            }
        }
        applyL1(original, levels, removed, paragraphLevel);
        return new Result(levels, removed);
    }

    /** Establishes the visual order (UAX #9, L2): the logical index at each visual position. */
    public static int[] reorderVisual(byte[] levels) {
        int[] order = new int[levels.length];
        for (int i = 0; i < levels.length; i++) {
            order[i] = i;
        }
        int maxLevel = 0;
        int lowestOdd = 255;
        for (byte level : levels) {
            maxLevel = Math.max(maxLevel, level);
            if ((level & 1) == 1) {
                lowestOdd = Math.min(lowestOdd, level);
            }
        }
        if (lowestOdd == 255) {
            return order;
        }
        for (int level = maxLevel; level >= lowestOdd; level--) {
            for (int i = 0; i < order.length; i++) {
                if (levels[order[i]] < level) {
                    continue;
                }
                int start = i;
                while (i < order.length && levels[order[i]] >= level) {
                    i++;
                }
                for (int a = start, b = i - 1; a < b; a++, b--) {
                    int swap = order[a];
                    order[a] = order[b];
                    order[b] = swap;
                }
            }
        }
        return order;
    }

    private static void matchIsolates(BidiClass[] original, int[] matchingPdi, int[] matchingIsolate) {
        Arrays.fill(matchingPdi, -1);
        Arrays.fill(matchingIsolate, -1);
        Deque<Integer> stack = new ArrayDeque<>();
        for (int i = 0; i < original.length; i++) {
            if (isIsolate(original[i])) {
                stack.push(i);
            } else if (original[i] == BidiClass.PDI && !stack.isEmpty()) {
                int open = stack.pop();
                matchingPdi[open] = i;
                matchingIsolate[i] = open;
            }
        }
    }

    private static void applyExplicitLevels(int[] codePoints, BidiClass[] original, BidiClass[] types, byte[] levels, boolean[] removed,
        int[] matchingPdi, int paragraphLevel) {
        List<Entry> stack = new ArrayList<>(List.of(new Entry(paragraphLevel, BidiClass.ON, false)));
        int overflowIsolate = 0;
        int overflowEmbedding = 0;
        int validIsolate = 0;
        for (int i = 0; i < original.length; i++) {
            Entry current = stack.get(stack.size() - 1);
            switch (original[i]) {
                case RLE, LRE, RLO, LRO -> {
                    removed[i] = true;
                    types[i] = BidiClass.BN;
                    levels[i] = (byte) current.level();
                    int newLevel = original[i] == BidiClass.RLE || original[i] == BidiClass.RLO ? nextOdd(current.level()) : nextEven(current.level());
                    if (newLevel <= MAX_DEPTH && overflowIsolate == 0 && overflowEmbedding == 0) {
                        BidiClass over = original[i] == BidiClass.RLO ? BidiClass.R : original[i] == BidiClass.LRO ? BidiClass.L : BidiClass.ON;
                        stack.add(new Entry(newLevel, over, false));
                    } else if (overflowIsolate == 0) {
                        overflowEmbedding++;
                    }
                }
                case RLI, LRI, FSI -> {
                    levels[i] = (byte) current.level();
                    types[i] = BidiClass.ON;
                    boolean rightToLeft = original[i] == BidiClass.RLI
                        || (original[i] == BidiClass.FSI && fsiIsRightToLeft(codePoints, original, matchingPdi, i));
                    int newLevel = rightToLeft ? nextOdd(current.level()) : nextEven(current.level());
                    if (newLevel <= MAX_DEPTH && overflowIsolate == 0 && overflowEmbedding == 0) {
                        stack.add(new Entry(newLevel, BidiClass.ON, true));
                        validIsolate++;
                    } else {
                        overflowIsolate++;
                    }
                }
                case PDI -> {
                    if (overflowIsolate > 0) {
                        overflowIsolate--;
                    } else if (validIsolate > 0) {
                        overflowEmbedding = 0;
                        while (!stack.get(stack.size() - 1).isolate()) {
                            stack.remove(stack.size() - 1);
                        }
                        stack.remove(stack.size() - 1);
                        validIsolate--;
                    }
                    levels[i] = (byte) stack.get(stack.size() - 1).level();
                    types[i] = BidiClass.ON;
                }
                case PDF -> {
                    removed[i] = true;
                    types[i] = BidiClass.BN;
                    levels[i] = (byte) current.level();
                    if (overflowIsolate > 0) {
                        // nothing
                    } else if (overflowEmbedding > 0) {
                        overflowEmbedding--;
                    } else if (!stack.get(stack.size() - 1).isolate() && stack.size() > 1) {
                        stack.remove(stack.size() - 1);
                    }
                }
                case B -> {
                    levels[i] = (byte) paragraphLevel;
                    stack.clear();
                    stack.add(new Entry(paragraphLevel, BidiClass.ON, false));
                    overflowIsolate = 0;
                    overflowEmbedding = 0;
                    validIsolate = 0;
                }
                default -> {
                    if (original[i] == BidiClass.BN) {
                        removed[i] = true;
                        levels[i] = (byte) current.level();
                        types[i] = BidiClass.BN;
                    } else {
                        levels[i] = (byte) current.level();
                        types[i] = current.override() == BidiClass.L ? BidiClass.L : current.override() == BidiClass.R ? BidiClass.R : original[i];
                    }
                }
            }
        }
    }

    private static boolean fsiIsRightToLeft(int[] codePoints, BidiClass[] original, int[] matchingPdi, int index) {
        int end = matchingPdi[index] >= 0 ? matchingPdi[index] : codePoints.length;
        int i = index + 1;
        while (i < end) {
            if (isIsolate(original[i])) {
                if (matchingPdi[i] < 0) {
                    break; // an unmatched nested isolate runs to the end of the paragraph
                }
                i = matchingPdi[i] + 1;
                continue;
            }
            if (original[i] == BidiClass.L) {
                return false;
            }
            if (original[i] == BidiClass.R || original[i] == BidiClass.AL) {
                return true;
            }
            i++;
        }
        return false;
    }

    private static List<Run> buildRuns(List<Integer> order, byte[] levels) {
        List<Run> runs = new ArrayList<>();
        int start = 0;
        for (int s = 1; s <= order.size(); s++) {
            if (s == order.size() || levels[order.get(s)] != levels[order.get(start)]) {
                runs.add(new Run(start, s - 1, levels[order.get(start)]));
                start = s;
            }
        }
        return runs;
    }

    /** Applies W1–N2 to an isolating run sequence and writes the types back. */
    private static void resolveSequence(int[] codePoints, BidiClass[] original, BidiClass[] types, List<Integer> sequence, int sequenceLevel,
        byte[] levels, int paragraphLevel) {
        int length = sequence.size();
        BidiClass[] work = new BidiClass[length];
        for (int i = 0; i < length; i++) {
            work[i] = types[sequence.get(i)];
        }
        BidiClass sos = sequenceDirection(sequenceLevel, prevLevel(sequence.get(0), levels, paragraphLevel));
        int lastIndex = sequence.get(length - 1);
        BidiClass eos = isIsolate(original[lastIndex])
            ? directionOf(paragraphLevel)
            : sequenceDirection(sequenceLevel, nextLevel(lastIndex, levels, paragraphLevel));
        applyWeak(work, original, sequence, sos);
        applyBrackets(codePoints, work, original, sequence, sequenceLevel, sos);
        applyNeutrals(work, sos, eos, directionOf(sequenceLevel));
        for (int i = 0; i < length; i++) {
            types[sequence.get(i)] = work[i];
        }
    }

    private static void applyWeak(BidiClass[] work, BidiClass[] original, List<Integer> sequence, BidiClass sos) {
        // W1
        for (int i = 0; i < work.length; i++) {
            if (work[i] != BidiClass.NSM) {
                continue;
            }
            work[i] = i == 0 ? sos
                : isIsolate(original[sequence.get(i - 1)]) || original[sequence.get(i - 1)] == BidiClass.PDI ? BidiClass.ON : work[i - 1];
        }
        // W2
        BidiClass strong = sos;
        for (int i = 0; i < work.length; i++) {
            if (work[i] == BidiClass.EN && strong == BidiClass.AL) {
                work[i] = BidiClass.AN;
            }
            if (work[i] == BidiClass.L || work[i] == BidiClass.R || work[i] == BidiClass.AL) {
                strong = work[i];
            }
        }
        // W3
        for (int i = 0; i < work.length; i++) {
            if (work[i] == BidiClass.AL) {
                work[i] = BidiClass.R;
            }
        }
        // W4
        for (int i = 1; i < work.length - 1; i++) {
            if (work[i] == BidiClass.ES && work[i - 1] == BidiClass.EN && work[i + 1] == BidiClass.EN) {
                work[i] = BidiClass.EN;
            } else if (work[i] == BidiClass.CS && ((work[i - 1] == BidiClass.EN && work[i + 1] == BidiClass.EN)
                || (work[i - 1] == BidiClass.AN && work[i + 1] == BidiClass.AN))) {
                work[i] = work[i - 1];
            }
        }
        // W5
        for (int i = 0; i < work.length; i++) {
            if (work[i] != BidiClass.ET) {
                continue;
            }
            int start = i;
            while (i < work.length && work[i] == BidiClass.ET) {
                i++;
            }
            boolean adjacentEn = (start > 0 && work[start - 1] == BidiClass.EN) || (i < work.length && work[i] == BidiClass.EN);
            if (adjacentEn) {
                for (int j = start; j < i; j++) {
                    work[j] = BidiClass.EN;
                }
            }
        }
        // W6
        for (int i = 0; i < work.length; i++) {
            if (work[i] == BidiClass.ES || work[i] == BidiClass.ET || work[i] == BidiClass.CS) {
                work[i] = BidiClass.ON;
            }
        }
        // W7
        strong = sos;
        for (int i = 0; i < work.length; i++) {
            if (work[i] == BidiClass.EN && strong == BidiClass.L) {
                work[i] = BidiClass.L;
            }
            if (work[i] == BidiClass.L || work[i] == BidiClass.R) {
                strong = work[i];
            }
        }
    }

    private static void applyBrackets(int[] codePoints, BidiClass[] work, BidiClass[] original, List<Integer> sequence, int sequenceLevel,
        BidiClass sos) {
        List<int[]> stack = new ArrayList<>();
        List<int[]> pairs = new ArrayList<>();
        for (int i = 0; i < work.length; i++) {
            BidiData.Bracket bracket = BidiData.bracket(codePoints[sequence.get(i)]);
            // BD14/BD15: only a bracket whose current type is ON counts (an override LRO/RLO turns it into L/R).
            if (bracket == null || work[i] != BidiClass.ON) {
                continue;
            }
            if (bracket.isOpen()) {
                // BD16: the bracket stack is limited to 63 elements; on overflow the pairing stops for the sequence.
                if (stack.size() >= MAX_BRACKET_STACK) {
                    break;
                }
                stack.add(new int[] {i, canonicalBracket(bracket.paired())});
                continue;
            }
            // Closing bracket: search for a matching opening one; without one the bracket is ignored.
            int closer = canonicalBracket(codePoints[sequence.get(i)]);
            int match = -1;
            for (int s = stack.size() - 1; s >= 0; s--) {
                if (stack.get(s)[1] == closer) {
                    match = s;
                    break;
                }
            }
            if (match >= 0) {
                pairs.add(new int[] {stack.get(match)[0], i});
                stack.subList(match, stack.size()).clear();
            }
        }
        pairs.sort((left, right) -> Integer.compare(left[0], right[0]));
        BidiClass embedding = directionOf(sequenceLevel);
        BidiClass opposite = embedding == BidiClass.L ? BidiClass.R : BidiClass.L;
        for (int[] pair : pairs) {
            int open = pair[0];
            int close = pair[1];
            boolean insideEmbedding = false;
            boolean insideOpposite = false;
            for (int i = open + 1; i <= close - 1; i++) {
                BidiClass strong = asStrong(work[i]);
                if (strong == embedding) {
                    insideEmbedding = true;
                } else if (strong == opposite) {
                    insideOpposite = true;
                }
            }
            BidiClass resolved = null;
            if (insideEmbedding) {
                resolved = embedding;
            } else if (insideOpposite) {
                resolved = strongBefore(work, open, sos) == opposite ? opposite : embedding;
            }
            if (resolved == null) {
                continue;
            }
            work[open] = resolved;
            work[close] = resolved;
            // Following NSM follow the bracket.
            for (int i = open + 1; i < close && original[sequence.get(i)] == BidiClass.NSM; i++) {
                work[i] = resolved;
            }
            for (int i = close + 1; i < work.length && original[sequence.get(i)] == BidiClass.NSM; i++) {
                work[i] = resolved;
            }
        }
    }

    private static int canonicalBracket(int codePoint) {
        return codePoint == 0x2329 ? 0x3008 : codePoint == 0x232A ? 0x3009 : codePoint;
    }

    private static BidiClass strongBefore(BidiClass[] work, int index, BidiClass sos) {
        for (int i = index - 1; i >= 0; i--) {
            BidiClass strong = asStrong(work[i]);
            if (strong != BidiClass.ON) {
                return strong;
            }
        }
        return sos == BidiClass.L ? BidiClass.L : BidiClass.R;
    }

    private static void applyNeutrals(BidiClass[] work, BidiClass sos, BidiClass eos, BidiClass embedding) {
        for (int i = 0; i < work.length; i++) {
            if (!isNeutral(work[i])) {
                continue;
            }
            int start = i;
            while (i < work.length && isNeutral(work[i])) {
                i++;
            }
            BidiClass before = start == 0 ? sos : asStrong(work[start - 1]);
            BidiClass after = i == work.length ? eos : asStrong(work[i]);
            if (before == BidiClass.ON) {
                before = sos;
            }
            if (after == BidiClass.ON) {
                after = eos;
            }
            BidiClass resolved = before == after ? before : embedding;
            for (int j = start; j < i; j++) {
                work[j] = resolved;
            }
        }
    }

    private static BidiClass asStrong(BidiClass type) {
        return switch (type) {
            case L -> BidiClass.L;
            case R, AL, EN, AN -> BidiClass.R;
            default -> BidiClass.ON;
        };
    }

    private static boolean isNeutral(BidiClass type) {
        return type == BidiClass.B || type == BidiClass.S || type == BidiClass.WS || type == BidiClass.ON;
    }

    private static BidiClass sequenceDirection(int level, int neighborLevel) {
        return directionOf(Math.max(level, neighborLevel));
    }

    private static int prevLevel(int index, byte[] levels, int paragraphLevel) {
        return index - 1 >= 0 ? levels[index - 1] : paragraphLevel;
    }

    private static int nextLevel(int index, byte[] levels, int paragraphLevel) {
        return index + 1 < levels.length ? levels[index + 1] : paragraphLevel;
    }

    private static BidiClass directionOf(int level) {
        return (level & 1) == 0 ? BidiClass.L : BidiClass.R;
    }

    private static boolean isIsolate(BidiClass type) {
        return type == BidiClass.LRI || type == BidiClass.RLI || type == BidiClass.FSI;
    }

    private static int nextOdd(int level) {
        return (level + 1) | 1;
    }

    private static int nextEven(int level) {
        return (level + 2) & ~1;
    }

    private static void applyL1(BidiClass[] original, byte[] levels, boolean[] removed, int paragraphLevel) {
        for (int i = 0; i < original.length; i++) {
            if (original[i] == BidiClass.B || original[i] == BidiClass.S) {
                levels[i] = (byte) paragraphLevel;
                for (int j = i - 1; j >= 0 && trailing(original[j], removed[j]); j--) {
                    levels[j] = (byte) paragraphLevel;
                }
            }
        }
        for (int j = original.length - 1; j >= 0 && trailing(original[j], removed[j]); j--) {
            levels[j] = (byte) paragraphLevel;
        }
    }

    private static boolean trailing(BidiClass type, boolean removed) {
        return type == BidiClass.WS || isIsolate(type) || type == BidiClass.PDI || removed;
    }
}
