package com.maganati.reglet.validation;

import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.internal.xml.XAttribute;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XNode;
import com.maganati.reglet.internal.xml.XObject;
import com.maganati.reglet.internal.xml.XText;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.BiConsumer;
import java.util.function.UnaryOperator;

/**
 * Validates an element tree against a {@link RngSchema} with James Clark's derivative algorithm. Each element that does
 * not fit gets one finding; validation then goes on with its parent as if the element had fitted, so one fault does not
 * cascade. One instance validates one part; its derived patterns live in its own child factory, so several validators
 * may share a schema across threads.
 */
final class RngValidator {
    private record OpenKey(int pattern, QualifiedName name) {}

    private final RngSchema schema;
    private final BiConsumer<XObject, String> report;
    private final RngPatterns p;
    private final Map<OpenKey, RngPattern> open = new HashMap<>();
    private final Map<Integer, RngPattern> close = new HashMap<>();
    private final Map<Integer, RngPattern> end = new HashMap<>();

    RngValidator(RngSchema schema, BiConsumer<XObject, String> report) {
        this.schema = schema;
        this.report = report;
        p = new RngPatterns(schema.patterns());
    }

    void validate(XElement root) {
        element(schema.start(), root);
    }

    private RngPattern element(RngPattern state, XElement element) {
        ReaderGuard.ensureStack();
        QualifiedName name = new QualifiedName(element.name().namespaceName(), element.name().localName());
        RngPattern opened = startTagOpen(state, name);
        if (opened instanceof RngPattern.NotAllowed) {
            report.accept(element, "The element " + schema.describe(name) + " is not allowed here" + expected(state) + ".");
            return state;
        }
        RngPattern current = opened;
        boolean attributeFault = false;
        for (XAttribute attribute : element.attributes()) {
            if (attribute.isNamespaceDeclaration()) {
                continue;
            }
            QualifiedName attributeName = new QualifiedName(attribute.name().namespaceName(), attribute.name().localName());
            RngPattern next = attributeDeriv(current, attributeName, attribute.value());
            if (next instanceof RngPattern.NotAllowed) {
                report.accept(element, allowsName(current, attributeName)
                        ? "The value '" + shorten(attribute.value()) + "' of " + schema.describe(attributeName) + " on " + schema.describe(name) + " is not valid."
                        : "The attribute " + schema.describe(attributeName) + " is not allowed on " + schema.describe(name) + ".");
                attributeFault = true;
                continue;
            }
            current = next;
        }
        RngPattern closed = startTagClose(current);
        if (closed instanceof RngPattern.NotAllowed) {
            // A required attribute whose value was just reported is not reported again as missing.
            if (!attributeFault) {
                report.accept(element, schema.describe(name) + " lacks a required attribute" + list(requiredAttributes(current)) + ".");
            }
            return continuation(opened);
        }
        current = closed;
        List<XNode> children = new ArrayList<>();
        List<XText> texts = new ArrayList<>();
        for (XNode node : element.nodes()) {
            if (node instanceof XText text) {
                children.add(node);
                texts.add(text);
            } else if (node instanceof XElement) {
                children.add(node);
            }
        }
        if (children.size() == texts.size()) {
            // Only text (or nothing): whitespace may also stand for no content.
            StringBuilder joined = new StringBuilder();
            texts.forEach(text -> joined.append(text.value()));
            String text = joined.toString();
            RngPattern derived = textDeriv(current, text);
            current = isWhitespace(text) ? p.choice(current, derived) : derived;
            if (current instanceof RngPattern.NotAllowed) {
                report.accept(element, "The text '" + shorten(text) + "' is not valid in " + schema.describe(name) + ".");
                return continuation(closed);
            }
        } else {
            for (XNode child : children) {
                if (child instanceof XElement childElement) {
                    current = element(current, childElement);
                } else if (child instanceof XText text && !isWhitespace(text.value())) {
                    RngPattern derived = textDeriv(current, text.value());
                    if (derived instanceof RngPattern.NotAllowed) {
                        report.accept(element, "Text is not allowed in " + schema.describe(name) + ": '" + shorten(text.value()) + "'.");
                        continue;
                    }
                    current = derived;
                }
            }
        }
        RngPattern ended = endTag(current);
        if (ended instanceof RngPattern.NotAllowed) {
            report.accept(element, schema.describe(name) + " is incomplete" + expected(current) + ".");
            return continuation(current);
        }
        return ended;
    }

    private RngPattern startTagOpen(RngPattern pattern, QualifiedName name) {
        OpenKey key = new OpenKey(pattern.id, name);
        RngPattern cached = open.get(key);
        if (cached != null) {
            return cached;
        }
        RngPattern result;
        if (pattern instanceof RngPattern.Choice choice) {
            result = p.choice(startTagOpen(choice.first, name), startTagOpen(choice.second, name));
        } else if (pattern instanceof RngPattern.Element element) {
            result = element.name.contains(name) ? p.after(element.content, p.empty) : p.notAllowed;
        } else if (pattern instanceof RngPattern.Interleave interleave) {
            result = p.choice(
                    applyAfter(x -> p.interleave(x, interleave.second), startTagOpen(interleave.first, name)),
                    applyAfter(x -> p.interleave(interleave.first, x), startTagOpen(interleave.second, name)));
        } else if (pattern instanceof RngPattern.OneOrMore more) {
            result = applyAfter(x -> p.group(x, p.choice(more, p.empty)), startTagOpen(more.content, name));
        } else if (pattern instanceof RngPattern.Group group) {
            RngPattern first = applyAfter(x -> p.group(x, group.second), startTagOpen(group.first, name));
            result = group.first.nullable() ? p.choice(first, startTagOpen(group.second, name)) : first;
        } else if (pattern instanceof RngPattern.After after) {
            result = applyAfter(x -> p.after(x, after.second), startTagOpen(after.first, name));
        } else {
            result = p.notAllowed;
        }
        open.put(key, result);
        return result;
    }

    private RngPattern applyAfter(UnaryOperator<RngPattern> f, RngPattern pattern) {
        if (pattern instanceof RngPattern.After after) {
            return p.after(after.first, f.apply(after.second));
        }
        if (pattern instanceof RngPattern.Choice choice) {
            return p.choice(applyAfter(f, choice.first), applyAfter(f, choice.second));
        }
        return p.notAllowed;
    }

    private RngPattern attributeDeriv(RngPattern pattern, QualifiedName name, String value) {
        if (pattern instanceof RngPattern.After after) {
            return p.after(attributeDeriv(after.first, name, value), after.second);
        }
        if (pattern instanceof RngPattern.Choice choice) {
            return p.choice(attributeDeriv(choice.first, name, value), attributeDeriv(choice.second, name, value));
        }
        if (pattern instanceof RngPattern.Group group) {
            return p.choice(
                    p.group(attributeDeriv(group.first, name, value), group.second),
                    p.group(group.first, attributeDeriv(group.second, name, value)));
        }
        if (pattern instanceof RngPattern.Interleave interleave) {
            return p.choice(
                    p.interleave(attributeDeriv(interleave.first, name, value), interleave.second),
                    p.interleave(interleave.first, attributeDeriv(interleave.second, name, value)));
        }
        if (pattern instanceof RngPattern.OneOrMore more) {
            return p.group(attributeDeriv(more.content, name, value), p.choice(more, p.empty));
        }
        if (pattern instanceof RngPattern.Attribute attribute) {
            return attribute.name.contains(name) && valueMatch(attribute.content, value) ? p.empty : p.notAllowed;
        }
        return p.notAllowed;
    }

    private boolean valueMatch(RngPattern pattern, String value) {
        return (pattern.nullable() && isWhitespace(value)) || textDeriv(pattern, value).nullable();
    }

    private RngPattern startTagClose(RngPattern pattern) {
        RngPattern cached = close.get(pattern.id);
        if (cached != null) {
            return cached;
        }
        RngPattern result;
        if (pattern instanceof RngPattern.After after) {
            result = p.after(startTagClose(after.first), after.second);
        } else if (pattern instanceof RngPattern.Choice choice) {
            result = p.choice(startTagClose(choice.first), startTagClose(choice.second));
        } else if (pattern instanceof RngPattern.Group group) {
            result = p.group(startTagClose(group.first), startTagClose(group.second));
        } else if (pattern instanceof RngPattern.Interleave interleave) {
            result = p.interleave(startTagClose(interleave.first), startTagClose(interleave.second));
        } else if (pattern instanceof RngPattern.OneOrMore more) {
            result = p.oneOrMore(startTagClose(more.content));
        } else if (pattern instanceof RngPattern.Attribute) {
            result = p.notAllowed;
        } else {
            result = pattern;
        }
        close.put(pattern.id, result);
        return result;
    }

    private RngPattern textDeriv(RngPattern pattern, String text) {
        if (pattern instanceof RngPattern.Choice choice) {
            return p.choice(textDeriv(choice.first, text), textDeriv(choice.second, text));
        }
        if (pattern instanceof RngPattern.Interleave interleave) {
            return p.choice(
                    p.interleave(textDeriv(interleave.first, text), interleave.second),
                    p.interleave(interleave.first, textDeriv(interleave.second, text)));
        }
        if (pattern instanceof RngPattern.Group group) {
            return group.first.nullable()
                    ? p.choice(p.group(textDeriv(group.first, text), group.second), textDeriv(group.second, text))
                    : p.group(textDeriv(group.first, text), group.second);
        }
        if (pattern instanceof RngPattern.After after) {
            return p.after(textDeriv(after.first, text), after.second);
        }
        if (pattern instanceof RngPattern.OneOrMore more) {
            return p.group(textDeriv(more.content, text), p.choice(more, p.empty));
        }
        if (pattern instanceof RngPattern.Text) {
            return pattern;
        }
        if (pattern instanceof RngPattern.Value value) {
            return value.type.equal(value.literal, text) ? p.empty : p.notAllowed;
        }
        if (pattern instanceof RngPattern.Data data) {
            return data.type.allows(text) && (data.except == null || !textDeriv(data.except, text).nullable()) ? p.empty : p.notAllowed;
        }
        if (pattern instanceof RngPattern.List list) {
            return listDeriv(list.content, text).nullable() ? p.empty : p.notAllowed;
        }
        return p.notAllowed;
    }

    private RngPattern listDeriv(RngPattern pattern, String text) {
        for (String token : text.split("[ \t\n\r]+")) {
            if (token.isEmpty()) {
                continue;
            }
            pattern = textDeriv(pattern, token);
            if (pattern instanceof RngPattern.NotAllowed) {
                break;
            }
        }
        return pattern;
    }

    private RngPattern endTag(RngPattern pattern) {
        RngPattern cached = end.get(pattern.id);
        if (cached != null) {
            return cached;
        }
        RngPattern result;
        if (pattern instanceof RngPattern.Choice choice) {
            result = p.choice(endTag(choice.first), endTag(choice.second));
        } else if (pattern instanceof RngPattern.After after) {
            result = after.first.nullable() ? after.second : p.notAllowed;
        } else {
            result = p.notAllowed;
        }
        end.put(pattern.id, result);
        return result;
    }

    /** Where the parent goes on after an element that failed: the second parts of the open element's states. */
    private RngPattern continuation(RngPattern pattern) {
        if (pattern instanceof RngPattern.After after) {
            return after.second;
        }
        if (pattern instanceof RngPattern.Choice choice) {
            return p.choice(continuation(choice.first), continuation(choice.second));
        }
        return p.notAllowed;
    }

    private String expected(RngPattern state) {
        TreeSet<String> names = new TreeSet<>();
        firsts(state, names, new HashSet<>());
        return names.isEmpty() ? "" : "; expected " + String.join(", ", names.stream().limit(12).toList()) + (names.size() > 12 ? ", …" : "");
    }

    private void firsts(RngPattern pattern, TreeSet<String> names, Set<Integer> seen) {
        if (!seen.add(pattern.id) || names.size() > 12) {
            return;
        }
        if (pattern instanceof RngPattern.After after) {
            firsts(after.first, names, seen);
        } else if (pattern instanceof RngPattern.Choice || pattern instanceof RngPattern.Interleave) {
            RngPattern.Binary binary = (RngPattern.Binary) pattern;
            firsts(binary.first, names, seen);
            firsts(binary.second, names, seen);
        } else if (pattern instanceof RngPattern.Group group) {
            firsts(group.first, names, seen);
            if (group.first.nullable()) {
                firsts(group.second, names, seen);
            }
        } else if (pattern instanceof RngPattern.OneOrMore more) {
            firsts(more.content, names, seen);
        } else if (pattern instanceof RngPattern.Element element) {
            element.name.names().forEach(name -> names.add(schema.describe(name)));
        } else if (pattern instanceof RngPattern.Text || pattern instanceof RngPattern.Data || pattern instanceof RngPattern.Value || pattern instanceof RngPattern.List) {
            names.add("text");
        }
    }

    private TreeSet<String> requiredAttributes(RngPattern pattern) {
        TreeSet<String> names = new TreeSet<>();
        collect(pattern, names, new HashSet<>());
        return names;
    }

    private void collect(RngPattern pattern, TreeSet<String> found, Set<Integer> seen) {
        if (!seen.add(pattern.id) || pattern.nullable()) {
            return;
        }
        if (pattern instanceof RngPattern.After after) {
            collect(after.first, found, seen);
        } else if (pattern instanceof RngPattern.Choice || pattern instanceof RngPattern.Group || pattern instanceof RngPattern.Interleave) {
            RngPattern.Binary binary = (RngPattern.Binary) pattern;
            collect(binary.first, found, seen);
            collect(binary.second, found, seen);
        } else if (pattern instanceof RngPattern.OneOrMore more) {
            collect(more.content, found, seen);
        } else if (pattern instanceof RngPattern.Attribute attribute) {
            attribute.name.names().forEach(name -> found.add(schema.describe(name)));
        }
    }

    private static boolean allowsName(RngPattern pattern, QualifiedName name) {
        if (pattern instanceof RngPattern.After after) {
            return allowsName(after.first, name);
        }
        if (pattern instanceof RngPattern.Choice || pattern instanceof RngPattern.Group || pattern instanceof RngPattern.Interleave) {
            RngPattern.Binary binary = (RngPattern.Binary) pattern;
            return allowsName(binary.first, name) || allowsName(binary.second, name);
        }
        if (pattern instanceof RngPattern.OneOrMore more) {
            return allowsName(more.content, name);
        }
        return pattern instanceof RngPattern.Attribute attribute && attribute.name.contains(name);
    }

    private static String list(TreeSet<String> names) {
        return names.isEmpty() ? "" : " (" + String.join(", ", names.stream().limit(8).toList()) + ")";
    }

    private static boolean isWhitespace(String text) {
        return text.chars().allMatch(character -> character == ' ' || character == '\t' || character == '\n' || character == '\r');
    }

    private static String shorten(String text) {
        return text.length() > 60 ? text.substring(0, 60) + "…" : text;
    }
}
