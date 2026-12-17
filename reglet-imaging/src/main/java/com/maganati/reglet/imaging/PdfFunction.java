package com.maganati.reglet.imaging;

import com.maganati.reglet.internal.NetChar;
import com.maganati.reglet.internal.NetFormat;
import com.maganati.reglet.pdf.internal.PdfDictionary;
import com.maganati.reglet.pdf.internal.PdfFile;
import com.maganati.reglet.pdf.internal.PdfStreamValue;
import com.maganati.reglet.pdf.internal.PdfValue;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongConsumer;

/**
 * PDF functions (ISO 32000-1, 7.10) for shadings and tint transforms (ADR-0053 phase 7c): sampled (type 0,
 * multilinear as poppler interpolates), exponential (type 2), stitching (type 3) and PostScript calculator (type 4).
 * Inputs are clipped to the domain and outputs to the range. Each evaluation charges its work to the page, so that a
 * calculator program or a deep stitching cannot run on unpaid.
 */
abstract class PdfFunction {
    private static final int MAX_DEPTH = 8;
    private static final int MAX_INPUTS = 8;
    private static final int MAX_OUTPUTS = 32;
    private static final long MAX_SAMPLES = 4_000_000;
    private static final int MAX_PROGRAM = 10_000;
    private static final int MAX_STACK = 100;

    private static final int MAX_NODES = 256;

    double[] domain = {};
    double[] range;

    /** Charges work to the page. */
    LongConsumer spend = units -> { };

    int inputs() {
        return this.domain.length / 2;
    }

    abstract int outputs();

    /** Evaluates the function; {@code output} holds at least {@code Outputs} values. */
    void evaluate(double[] input, double[] output) {
        double[] clipped = new double[inputs()];
        for (var index = 0; index < clipped.length; index++) {
            var value = index < input.length && Double.isFinite(input[index]) ? input[index] : this.domain[2 * index];
            clipped[index] = Math.clamp(value, this.domain[2 * index], this.domain[2 * index + 1]);
        }

        spend.accept(1 + outputs());
        compute(clipped, output);
        for (var index = 0; index < outputs(); index++) {
            var value = Double.isFinite(output[index]) ? output[index] : 0;
            output[index] = range != null && 2 * index + 1 < range.length ? Math.clamp(value, range[2 * index], range[2 * index + 1]) : value;
        }
    }

    abstract void compute(double[] input, double[] output);

    /** Reads a function, or null when it is missing, damaged or beyond the limits. */
    static PdfFunction read(PdfFile file, PdfValue value, LongConsumer spend, Map<Object, PdfFunction> cache) {
        return read(file, value, spend, 0, cache, new int[1]);
    }

    private static PdfFunction read(PdfFile file, PdfValue value, LongConsumer spend, int depth, Map<Object, PdfFunction> cache, int[] nodes) {
        if (depth > MAX_DEPTH) {
            return null;
        }

        try {
            var stream = file.stream(value);
            var dictionary = stream != null ? stream.dictionary() : file.dictionary(value);
            if (dictionary != null && cache.containsKey(dictionary)) {
                return cache.get(dictionary);
            }

            // Functions read anew count; one named again is the same function.
            if (++nodes[0] > MAX_NODES) {
                return null;
            }

            var function = readNew(file, stream, dictionary, spend, depth, cache, nodes);
            if (dictionary != null) {
                cache.put(dictionary, function);
            }

            return function;
        } catch (RuntimeException exception) {
            return null;
        }
    }

    private static PdfFunction readNew(PdfFile file, PdfStreamValue stream, PdfDictionary dictionary, LongConsumer spend, int depth, Map<Object, PdfFunction> cache, int[] nodes) {
        spend.accept(100);
        var domain = dictionary == null ? null : numbers(file, dictionary.get("Domain"));
        if (domain == null || domain.length < 2 || domain.length % 2 != 0 || domain.length / 2 > MAX_INPUTS) {
            return null;
        }

        for (var index = 0; index < domain.length; index += 2) {
            if (domain[index] > domain[index + 1]) {
                return null;
            }
        }

        var range = numbers(file, dictionary.get("Range"));
        if (range != null && (range.length % 2 != 0 || range.length / 2 > MAX_OUTPUTS)) {
            return null;
        }

        for (var index = 0; range != null && index < range.length; index += 2) {
            if (range[index] > range[index + 1]) {
                return null;
            }
        }

        var type = file.integer(dictionary.get("FunctionType"));
        var sampled = stream != null && range != null;
        var function = type == null ? null : switch (type.intValue()) {
            case 0 -> sampled ? Sampled.create(file, stream, domain, range, spend) : null;
            case 2 -> Exponential.create(file, dictionary, domain);
            case 3 -> Stitching.create(file, dictionary, domain, spend, depth, cache, nodes);
            case 4 -> sampled ? Calculator.create(decoded(file, stream, spend), range.length / 2) : null;
            default -> null;
        };
        if (function == null || (function.outputs() < 1 || function.outputs() > MAX_OUTPUTS)) {
            return null;
        }

        function.domain = domain;
        function.range = range;
        function.spend = spend;
        return function;
    }

    private static byte[] decoded(PdfFile file, PdfStreamValue stream, LongConsumer spend) {
        var data = file.decodeStream(stream);
        spend.accept(data.length);
        return data;
    }

    /** One function, or an array of single-output functions combined (as shadings allow). */
    static PdfFunction readAny(PdfFile file, PdfValue value, LongConsumer spend, Map<Object, PdfFunction> cache) {
        var array = file.array(value);
        if (array == null) {
            return read(file, value, spend, cache);
        }

        if ((array.items().size() < 1 || array.items().size() > MAX_OUTPUTS)) {
            return null;
        }

        var parts = new PdfFunction[array.items().size()];
        for (var index = 0; index < parts.length; index++) {
            var part = read(file, array.items().get(index), spend, cache);
            if (part == null || part.outputs() != 1) {
                return null;
            }

            parts[index] = part;
        }

        var combined = new Combined(parts);
        combined.domain = parts[0].domain;
        combined.spend = spend;
        return combined;
    }

    private static double[] numbers(PdfFile file, PdfValue value) {
        var array = file.array(value);
        if (array == null || array.items().size() > 4 * MAX_OUTPUTS) {
            return null;
        }

        var numbers = new double[array.items().size()];
        for (var index = 0; index < numbers.length; index++) {
            var number = file.number(array.items().get(index));
            if (number == null || !Double.isFinite(number)) {
                return null;
            }

            numbers[index] = number;
        }

        return numbers;
    }

    private static final class Combined extends PdfFunction {
        private final PdfFunction[] parts;

        Combined(PdfFunction[] parts) {
            this.parts = parts;
        }

        @Override int outputs() {
            return parts.length;
        }

        @Override void compute(double[] input, double[] output) {
            double[] one = new double[1];
            for (var index = 0; index < parts.length; index++) {
                parts[index].evaluate(input, one);
                output[index] = one[0];
            }
        }
    }

    /** Type 0: samples on a grid, multilinear between them. */
    private static final class Sampled extends PdfFunction {
        private int[] size = {};
        private double[] encode = {};
        private double[] decode = {};
        private double[] samples = {};
        private int outputCount;

        @Override int outputs() {
            return outputCount;
        }

        static Sampled create(PdfFile file, PdfStreamValue stream, double[] domain, double[] range, LongConsumer spend) {
            var dictionary = stream.dictionary();
            var inputs = domain.length / 2;
            var outputs = range.length / 2;
            var depth = file.integer(dictionary.get("BitsPerSample"));
            var bits = depth == null ? 0 : depth.intValue();
            var size = numbers(file, dictionary.get("Size"));
            if (size == null || size.length != inputs || !(bits == 1 || bits == 2 || bits == 4 || bits == 8 || bits == 12 || bits == 16 || bits == 24 || bits == 32)) {
                return null;
            }

            long count = outputs;
            var sizes = new int[inputs];
            for (var index = 0; index < inputs; index++) {
                if ((size[index] < 1 || size[index] > MAX_SAMPLES)) {
                    return null;
                }

                sizes[index] = (int) size[index];
                count *= sizes[index];
                if (count > MAX_SAMPLES) {
                    return null;
                }
            }

            var given = numbers(file, dictionary.get("Encode"));
            var encode = given;
            if (given == null || given.length != 2 * inputs) {
                encode = new double[2 * inputs];
                for (var index = 0; index < inputs; index++) {
                    encode[2 * index + 1] = sizes[index] - 1;
                }
            }

            var decode = numbers(file, dictionary.get("Decode"));
            if (decode == null || decode.length != 2 * outputs) {
                decode = range;
            }

            var data = decoded(file, stream, spend);
            spend.accept(count * 64); // a sample is kept as a double for the whole page: the work limit bounds the memory too
            var samples = new double[(int) count];
            var max = (1L << bits) - 1;
            long bit = 0;
            for (var index = 0; index < count; index++) {
                // Data cut short reads as 0.
                long raw = 0;
                for (var taken = 0; taken < bits; taken++, bit++) {
                    var at = bit >> 3;
                    raw = raw << 1 | (at < data.length ? (data[(int) at] >> (7 - (int) (bit & 7))) & 1 : 0);
                }

                var output = index % outputs;
                samples[index] = decode[2 * output] + raw * (decode[2 * output + 1] - decode[2 * output]) / max;
            }

            var made = new Sampled();
            made.size = sizes;
            made.encode = encode;
            made.decode = decode;
            made.samples = samples;
            made.outputCount = outputs;
            return made;
        }

        @Override void compute(double[] input, double[] output) {
            var inputs = size.length;
            int[] low = new int[inputs];
            double[] fraction = new double[inputs];
            for (var index = 0; index < inputs; index++) {
                var d0 = this.domain[2 * index];
                var d1 = this.domain[2 * index + 1];
                var e = d1 == d0 ? this.encode[2 * index] : this.encode[2 * index] + (input[index] - d0) * (this.encode[2 * index + 1] - this.encode[2 * index]) / (d1 - d0);
                e = Math.clamp(e, 0.0, size[index] - 1);
                var whole = (int) Math.floor(e);
                if (whole >= size[index] - 1 && size[index] > 1) {
                    whole = size[index] - 2;
                }

                low[index] = Math.max(whole, 0);
                fraction[index] = size[index] > 1 ? e - low[index] : 0;
            }

            // Each corner of the cell around the point, weighted by the fractions.
            var corners = 1 << inputs;
            spend.accept(corners * (long) outputs());
            for (var component = 0; component < outputs(); component++) {
                double sum = 0;
                for (var corner = 0; corner < corners; corner++) {
                    double weight = 1;
                    long offset = 0;
                    long stride = 1;
                    for (var index = 0; index < inputs; index++) {
                        var up = (corner >> index & 1) == 1;
                        weight *= up ? fraction[index] : 1 - fraction[index];
                        var at = Math.min(low[index] + (up ? 1 : 0), size[index] - 1);
                        offset += at * stride;
                        stride *= size[index];
                    }

                    if (weight != 0) {
                        sum += weight * this.samples[(int) (offset * outputs() + component)];
                    }
                }

                output[component] = sum;
            }
        }
    }

    /** Type 2: C0 + x^N · (C1 − C0). */
    private static final class Exponential extends PdfFunction {
        private double[] c0 = {};
        private double[] c1 = {};
        private double n;

        @Override int outputs() {
            return this.c0.length;
        }

        private static double[] orElse(double[] given, double value) {
            return given != null ? given : new double[] {value};
        }

        static Exponential create(PdfFile file, PdfDictionary dictionary, double[] domain) {
            var c0 = orElse(numbers(file, dictionary.get("C0")), 0);
            var c1 = orElse(numbers(file, dictionary.get("C1")), 1);
            var n = file.number(dictionary.get("N"));
            if (n == null || !Double.isFinite(n) || c0.length != c1.length || c0.length == 0 || domain.length != 2) {
                return null;
            }

            var made = new Exponential();
            made.c0 = c0;
            made.c1 = c1;
            made.n = n;
            return made;
        }

        @Override void compute(double[] input, double[] output) {
            var power = this.n == 1 ? input[0] : Math.pow(input[0], this.n);
            for (var index = 0; index < this.c0.length; index++) {
                output[index] = this.c0[index] + power * (this.c1[index] - this.c0[index]);
            }
        }
    }

    /** Type 3: one function for each part of the domain, the input mapped into its own. */
    private static final class Stitching extends PdfFunction {
        private PdfFunction[] functions = {};
        private double[] bounds = {};
        private double[] encode = {};

        @Override int outputs() {
            return this.functions[0].outputs();
        }

        static Stitching create(PdfFile file, PdfDictionary dictionary, double[] domain, LongConsumer spend, int depth, Map<Object, PdfFunction> cache, int[] nodes) {
            var items = file.array(dictionary.get("Functions"));
            if (domain.length != 2 || items == null || items.items().isEmpty() || items.items().size() > 64) {
                return null;
            }

            // The bounds and encoding first: the parts are read only for a stitching that can be used.
            var bounds = numbers(file, dictionary.get("Bounds"));
            if (bounds == null) {
                bounds = new double[0];
            }

            var encode = numbers(file, dictionary.get("Encode"));
            if (bounds.length != items.items().size() - 1 || encode == null || encode.length != 2 * items.items().size()) {
                return null;
            }

            var functions = new PdfFunction[items.items().size()];
            for (var index = 0; index < functions.length; index++) {
                var function = PdfFunction.read(file, items.items().get(index), spend, depth + 1, cache, nodes);
                if (function == null || function.inputs() != 1 || (index > 0 && function.outputs() != functions[0].outputs())) {
                    return null;
                }

                functions[index] = function;
            }

            var made = new Stitching();
            made.functions = functions;
            made.bounds = bounds;
            made.encode = encode;
            return made;
        }

        @Override void compute(double[] input, double[] output) {
            var x = input[0];
            var part = 0;
            while (part < this.bounds.length && x >= this.bounds[part]) {
                part++;
            }

            spend.accept(part);

            var low = part == 0 ? this.domain[0] : this.bounds[part - 1];
            var high = part == this.bounds.length ? this.domain[1] : this.bounds[part];
            var e0 = this.encode[2 * part];
            var e1 = this.encode[2 * part + 1];
            var mapped = high == low ? e0 : e0 + (x - low) * (e1 - e0) / (high - low);
            this.functions[part].evaluate(new double[] {mapped}, output);
        }
    }

    /** Type 4: a program of the PostScript calculator language, compiled to steps with jumps. */
    private static final class Calculator extends PdfFunction {
        private record Step(String operator, double value, int jump) {}

        private final List<Step> steps = new ArrayList<>();
        private int outputCount;
        private final double[] stack = new double[MAX_STACK];
        private final double[] roll = new double[MAX_STACK];
        private int top;

        @Override int outputs() {
            return outputCount;
        }

        static Calculator create(byte[] program, int outputs) {
            var text = new String(program, StandardCharsets.ISO_8859_1);
            var tokens = new ArrayList<String>();
            var at = 0;
            while (at < text.length() && tokens.size() <= MAX_PROGRAM) {
                var c = text.charAt(at);
                if (NetChar.isWhiteSpace(c)) {
                    at++;
                } else if ((c == '{' || c == '}')) {
                    tokens.add(String.valueOf(c));
                    at++;
                } else if (c == '%') {
                    while (at < text.length() && !(text.charAt(at) == '\n' || text.charAt(at) == '\r')) {
                        at++;
                    }
                } else {
                    var start = at;
                    while (at < text.length() && !NetChar.isWhiteSpace(text.charAt(at)) && !(text.charAt(at) == '{' || text.charAt(at) == '}' || text.charAt(at) == '%')) {
                        at++;
                    }

                    tokens.add(text.substring(start, at));
                }
            }

            if (tokens.size() > MAX_PROGRAM || tokens.size() < 2 || !"{".equals(tokens.get(0))) {
                return null;
            }

            var calculator = new Calculator();
            calculator.outputCount = outputs;
            var position = new int[] {1};
            if (!calculator.compile(tokens, position, 0) || position[0] != tokens.size()) {
                return null;
            }

            // The outputs are what the range says; the last values on the stack are taken.
            return calculator;
        }

        /** Compiles a procedure body up to its closing brace; if and ifelse become conditional jumps. */
        private boolean compile(List<String> tokens, int[] position, int depth) {
            if (depth > 32) {
                return false;
            }

            while (position[0] < tokens.size()) {
                var token = tokens.get(position[0]++);
                if ("}".equals(token)) {
                    return true;
                }

                if ("{".equals(token)) {
                    // { a } if   or   { a } { b } ifelse
                    var jumpIfFalse = this.steps.size();
                    this.steps.add(new Step("jumpfalse", 0, 0));
                    if (!compile(tokens, position, depth + 1)) {
                        return false;
                    }

                    if (position[0] < tokens.size() && "{".equals(tokens.get(position[0]))) {
                        position[0]++;
                        var jumpOver = this.steps.size();
                        this.steps.add(new Step("jump", 0, 0));
                        steps.set(jumpIfFalse, new Step("jumpfalse", 0, steps.size()));
                        if (!compile(tokens, position, depth + 1) || position[0] >= tokens.size() || !"ifelse".equals(tokens.get(position[0]++))) {
                            return false;
                        }

                        steps.set(jumpOver, new Step("jump", 0, steps.size()));
                    } else if (position[0] < tokens.size() && "if".equals(tokens.get(position[0]++))) {
                        steps.set(jumpIfFalse, new Step("jumpfalse", 0, steps.size()));
                    } else {
                        return false;
                    }

                    continue;
                }

                var number = NetFormat.tryParseDouble(token);

                if (number != null) {
                    this.steps.add(new Step("number", number, 0));
                } else if (("true".equals(token) || "false".equals(token))) {
                    this.steps.add(new Step("number", "true".equals(token) ? 1 : 0, 0));
                } else if (OPERATORS.contains(token)) {
                    this.steps.add(new Step(token, 0, 0));
                } else {
                    return false;
                }
            }

            return false;
        }

        private static final Set<String> OPERATORS = Set.of(
            "abs", "add", "atan", "ceiling", "cos", "cvi", "cvr", "div", "exp", "floor", "idiv", "ln", "log", "mod", "mul", "neg",
            "round", "sin", "sqrt", "sub", "truncate", "and", "bitshift", "eq", "ge", "gt", "le", "lt", "ne", "not", "or", "xor",
            "copy", "dup", "exch", "index", "pop", "roll");

        @Override void compute(double[] input, double[] output) {
            // Buffers of the function: a page's painter evaluates on one thread.
            this.top = 0;
            for (var value : input) {
                push(value);
            }

            var steps = 0L;
            for (var at = 0; at < this.steps.size(); at++) {
                steps++;
                var step = this.steps.get(at);
                var number = step.value;
                var jump = step.jump;
                switch (step.operator) {
                    case "number": push(number); break;
                    case "jumpfalse": if (pop() == 0) { at = jump - 1; } break;
                    case "jump": at = jump - 1; break;
                    case "abs": push(Math.abs(pop())); break;
                    case "add": { var b = pop(); push(pop() + b); break; }
                    case "sub": { var b = pop(); push(pop() - b); break; }
                    case "mul": { var b = pop(); push(pop() * b); break; }
                    case "div": { var b = pop(); var a = pop(); push(b == 0 ? 0 : a / b); break; }
                    case "idiv": { var b = whole(pop()); var a = whole(pop()); push(b == 0 ? 0 : a / b); break; }
                    case "mod": { var b = whole(pop()); var a = whole(pop()); push(b == 0 ? 0 : a % b); break; }
                    case "atan": {
                        var den = pop();
                        var angle = Math.atan2(pop(), den) * 180 / Math.PI;
                        push(angle < 0 ? angle + 360 : angle);
                        break;
                    }
                    case "ceiling": push(Math.ceil(pop())); break;
                    case "floor": push(Math.floor(pop())); break;
                    case "round": push(Math.floor(pop() + 0.5)); break;
                    case "truncate": push(truncate(pop())); break;
                    case "cvi": push(whole(pop())); break;
                    case "cvr": break;
                    case "cos": push(Math.cos(pop() * Math.PI / 180)); break;
                    case "sin": push(Math.sin(pop() * Math.PI / 180)); break;
                    case "exp": { var e = pop(); push(Math.pow(pop(), e)); break; }
                    case "ln": push(Math.log(pop())); break;
                    case "log": push(Math.log10(pop())); break;
                    case "sqrt": push(Math.sqrt(pop())); break;
                    case "neg": push(-pop()); break;
                    case "and": { var b = whole(pop()); push(whole(pop()) & b); break; }
                    case "or": { var b = whole(pop()); push(whole(pop()) | b); break; }
                    case "xor": { var b = whole(pop()); push(whole(pop()) ^ b); break; }
                    case "not": { var a = pop(); push(a == 0 ? 1 : a == 1 ? 0 : ~whole(a)); break; }
                    case "bitshift": { var s = Math.clamp(whole(pop()), -63, 63); var a = whole(pop()); push(s >= 0 ? a << s : a >> -s); break; }
                    case "eq": { var b = pop(); push(pop() == b ? 1 : 0); break; }
                    case "ne": { var b = pop(); push(pop() != b ? 1 : 0); break; }
                    case "ge": { var b = pop(); push(pop() >= b ? 1 : 0); break; }
                    case "gt": { var b = pop(); push(pop() > b ? 1 : 0); break; }
                    case "le": { var b = pop(); push(pop() <= b ? 1 : 0); break; }
                    case "lt": { var b = pop(); push(pop() < b ? 1 : 0); break; }
                    case "dup": { var a = pop(); push(a); push(a); break; }
                    case "pop": pop(); break;
                    case "exch": { var b = pop(); var a = pop(); push(b); push(a); break; }
                    case "copy": {
                        var n = Math.clamp(whole(pop()), 0, top);
                        steps += n;
                        for (var index = 0; index < n; index++) {
                            push(stack[top - n]);
                        }

                        break;
                    }
                    case "index": {
                        var n = whole(pop());
                        steps += 1;
                        push(n >= 0 && n < top ? stack[top - 1 - (int) n] : 0);
                        break;
                    }
                    case "roll": {
                        var j = whole(pop());
                        var n = Math.clamp(whole(pop()), 0, top);
                        if (n > 0) {
                            steps += 2 * n;
                            var shift = (int) (((j % n) + n) % n);
                            var part = roll;
                            System.arraycopy(stack, top - n, part, 0, n);
                            for (var index = 0; index < n; index++) {
                                stack[top - n + (index + shift) % n] = part[index];
                            }
                        }

                        break;
                    }
                    default: break;
                }
            }

            spend.accept(steps);
            for (var index = 0; index < outputs(); index++) {
                var from = top - outputs() + index;
                output[index] = from >= 0 ? stack[from] : 0;
            }
        }

        private double pop() {
            return top > 0 ? stack[--top] : 0;
        }

        private void push(double value) {
            if (top < MAX_STACK) {
                stack[top++] = value;
            }
        }

        private static double truncate(double value) {
            return value < 0 ? Math.ceil(value) : Math.floor(value);
        }

        private static long whole(double value) {
            return Double.isFinite(value) ? (long) Math.clamp(truncate(value), Integer.MIN_VALUE, Integer.MAX_VALUE) : 0;
        }
    }
}
