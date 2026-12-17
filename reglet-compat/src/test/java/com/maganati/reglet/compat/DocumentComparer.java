package com.maganati.reglet.compat;

import com.maganati.reglet.Color;
import com.maganati.reglet.Length;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.internal.NetFormat;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.WildcardType;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * DocumentComparer (AF01): a deep comparison of two models over their public accessors, with the differences per path. The
 * path uses the C# property names (the accessor with a capital first letter), so the allowed paths of the checks carry over.
 */
final class DocumentComparer {
    /**
     * Accessors that are methods in C#, not properties, and the members that are {@code internal} in C# (public "Internal
     * API" in Java), which the C# comparer does not see.
     */
    private static final Set<String> SKIPPED = Set.of("hashCode", "toString", "getClass", "statistics", "copy", "isEmpty", "depth", "nodeCount", "sheet", "workbook",
            "sourceBlockOrigins", "sourceCharacterStyles", "sourceHasUnmodelledContent", "sourceId", "sourcePackage", "sourceStyleBase", "sourceStyles", "sourceSections", "sourceMetadata", "sourceDefaults",
            "sourceUnmodelledWarnings", "odfStyleNames");

    record Difference(String path, String expected, String actual) {
        @Override
        public String toString() {
            return path + ": expected " + expected + ", actual " + actual;
        }
    }

    private DocumentComparer() {}

    static List<Difference> compare(PortableDocument expected, PortableDocument actual) {
        Map<String, String> left = toMap(expected);
        Map<String, String> right = toMap(actual);
        TreeSet<String> paths = new TreeSet<>(Comparator.naturalOrder());
        paths.addAll(left.keySet());
        paths.addAll(right.keySet());
        List<Difference> differences = new ArrayList<>();
        for (String path : paths) {
            String a = left.get(path);
            String b = right.get(path);
            if (a == null ? b != null : !a.equals(b)) {
                differences.add(new Difference(path, a == null ? "<missing>" : a, b == null ? "<missing>" : b));
            }
        }
        return differences;
    }

    private static Map<String, String> toMap(PortableDocument document) {
        // DOCX and ODT do not carry the numbering name; names are compared by their position in the definition list.
        Map<String, Integer> index = new HashMap<>();
        for (int position = 0; position < document.numbering().size(); position++) {
            index.put(document.numbering().get(position).name(), position);
        }
        Map<String, String> entries = new TreeMap<>();
        List<String[]> flat = new ArrayList<>();
        walk(document, PortableDocument.class, "Document", flat, 0);
        for (String[] entry : flat) {
            String path = entry[0];
            String value = entry[1];
            String name = value.length() >= 2 && value.startsWith("'") && value.endsWith("'") ? value.substring(1, value.length() - 1) : value;
            boolean numberingName = path.endsWith(".NumberingName") || (path.startsWith("Document.Numbering[") && path.endsWith("].Name"));
            entries.put(path, numberingName && index.containsKey(name) ? quote("#" + index.get(name)) : value);
        }
        return entries;
    }

    private static void walk(Object value, Type declared, String path, List<String[]> output, int depth) {
        if (depth > 200) {
            output.add(new String[] {path, "<too deep>"});
            return;
        }
        if (value == null) {
            output.add(new String[] {path, "null"});
            return;
        }
        switch (value) {
            case String text -> output.add(new String[] {path, quote(text)});
            case Boolean bool -> output.add(new String[] {path, bool ? "true" : "false"});
            case Enum<?> enumeration -> output.add(new String[] {path, enumeration.name()});
            case Length length -> output.add(new String[] {path, number(length.points())});
            case Color color -> output.add(new String[] {path, color.toString()});
            case OffsetDateTime time -> output.add(new String[] {path, time.withOffsetSameInstant(ZoneOffset.UTC).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)});
            case byte[] bytes -> output.add(new String[] {path, hash(bytes)});
            case Double number -> output.add(new String[] {path, number(number)});
            case Float number -> output.add(new String[] {path, number(number)});
            case Number number -> output.add(new String[] {path, number.toString()});
            case Character character -> output.add(new String[] {path, character.toString()});
            case Iterable<?> iterable -> {
                Type element = elementType(declared);
                int index = 0;
                for (Object item : iterable) {
                    String child = path + "[" + index + "]";
                    if (element instanceof Class<?> raw && Modifier.isAbstract(raw.getModifiers()) && !raw.isInterface()) {
                        child += "(" + (item == null ? "null" : item.getClass().getSimpleName()) + ")";
                    }
                    walk(item, element == null ? Object.class : element, child, output, depth + 1);
                    index++;
                }
            }
            case Map<?, ?> map -> {
                TreeMap<String, Object> sorted = new TreeMap<>();
                map.forEach((key, item) -> sorted.put(String.valueOf(key), item));
                sorted.forEach((key, item) -> walk(item, Object.class, path + "[" + key + "]", output, depth + 1));
            }
            default -> {
                if (value.getClass().getPackageName().startsWith("com.maganati.reglet")) {
                    List<Method> methods = new ArrayList<>();
                    for (Method method : value.getClass().getMethods()) {
                        if (method.getParameterCount() == 0 && !Modifier.isStatic(method.getModifiers()) && method.getReturnType() != void.class
                                && !SKIPPED.contains(method.getName()) && !method.getName().startsWith("with")) {
                            methods.add(method);
                        }
                    }
                    methods.sort(Comparator.comparing(DocumentComparer::property));
                    for (Method method : methods) {
                        String child = path + "." + property(method);
                        Object result;
                        try {
                            result = method.invoke(value);
                        } catch (InvocationTargetException exception) {
                            output.add(new String[] {child, "<error:" + exception.getCause().getClass().getSimpleName() + ">"});
                            continue;
                        } catch (IllegalAccessException exception) {
                            continue;
                        }
                        walk(result, method.getGenericReturnType(), child, output, depth + 1);
                    }
                } else {
                    output.add(new String[] {path, String.valueOf(value)});
                }
            }
        }
    }

    /** The C# property name of an accessor: fontSize → FontSize. */
    private static String property(Method method) {
        String name = method.getName();
        return Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }

    private static Type elementType(Type declared) {
        if (declared instanceof ParameterizedType parameterized && parameterized.getActualTypeArguments().length == 1) {
            Type argument = parameterized.getActualTypeArguments()[0];
            if (argument instanceof WildcardType wildcard && wildcard.getUpperBounds().length == 1) {
                return wildcard.getUpperBounds()[0];
            }
            return argument instanceof ParameterizedType inner ? inner.getRawType() : argument;
        }
        return null;
    }

    private static String quote(String value) {
        return "'" + value.replace("\\", "\\\\").replace("\r", "\\r").replace("\n", "\\n").replace("\t", "\\t") + "'";
    }

    private static String number(double value) {
        return value == 0 ? "0" : NetFormat.fixed(value, 6);
    }

    private static String hash(byte[] data) {
        try {
            return "sha256:" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data)) + "(" + data.length + ")";
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
