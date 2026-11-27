package io.github.mrehder.reglet.internal.xml;

import io.github.mrehder.reglet.internal.NetFormat;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.stream.Stream;

/** A node with child nodes (C# {@code XContainer}). Internal API. */
public abstract class XContainer extends XNode {
    final List<XNode> nodes = new ArrayList<>();

    XContainer() {}

    /** The child nodes (a snapshot). */
    public List<XNode> nodes() {
        return new ArrayList<>(nodes);
    }

    /** The first child node, or null. */
    public XNode firstNode() {
        return nodes.isEmpty() ? null : nodes.get(0);
    }

    /** The last child node, or null. */
    public XNode lastNode() {
        return nodes.isEmpty() ? null : nodes.get(nodes.size() - 1);
    }

    /** The child elements. */
    public List<XElement> elements() {
        List<XElement> result = new ArrayList<>();
        for (XNode node : nodes) {
            if (node instanceof XElement element) {
                result.add(element);
            }
        }
        return result;
    }

    /** The child elements with the name. */
    public List<XElement> elements(XName name) {
        List<XElement> result = new ArrayList<>();
        for (XNode node : nodes) {
            if (node instanceof XElement element && element.name() == name) {
                result.add(element);
            }
        }
        return result;
    }

    /** The first child element with the name, or null. */
    public XElement element(XName name) {
        for (XNode node : nodes) {
            if (node instanceof XElement element && element.name() == name) {
                return element;
            }
        }
        return null;
    }

    /** All descendant elements in document order. */
    public List<XElement> descendants() {
        List<XElement> result = new ArrayList<>();
        collect(this, null, result);
        return result;
    }

    /** The descendant elements with the name in document order. */
    public List<XElement> descendants(XName name) {
        List<XElement> result = new ArrayList<>();
        collect(this, name, result);
        return result;
    }

    /** All descendant nodes in document order. */
    public List<XNode> descendantNodes() {
        List<XNode> result = new ArrayList<>();
        collectNodes(this, result);
        return result;
    }

    /** Appends content: nodes, attributes, strings, numbers, collections, arrays or streams; null is ignored. */
    public void add(Object... content) {
        insert(nodes.size(), content);
    }

    /** Inserts content before the first child. */
    public void addFirst(Object... content) {
        insert(0, content);
    }

    /** Removes all child nodes. */
    public void removeNodes() {
        for (XNode node : nodes) {
            node.parent = null;
        }
        nodes.clear();
    }

    /** Replaces the child nodes with the content. */
    public void replaceNodes(Object... content) {
        // Evaluate first: the content may be derived from the current children (as in .NET).
        List<Object> snapshot = new ArrayList<>();
        flatten(content, snapshot);
        removeNodes();
        add(snapshot.toArray());
    }

    void insert(int index, Object[] content) {
        List<Object> flat = new ArrayList<>();
        flatten(content, flat);
        for (Object item : flat) {
            if (item instanceof XAttribute attribute) {
                if (!(this instanceof XElement element)) {
                    throw new IllegalArgumentException("An attribute cannot be added to a document.");
                }
                element.addAttribute(attribute);
                continue;
            }
            if (item instanceof XNode node) {
                if (node.parent != null || node == this) {
                    node = node.cloneNode();
                }
                node.parent = this;
                nodes.add(index++, node);
                continue;
            }
            String text = stringOf(item);
            XNode previous = index > 0 ? nodes.get(index - 1) : null;
            if (previous instanceof XText previousText && !(previous instanceof XCData)) {
                previousText.value += text;
            } else if (!text.isEmpty() || this instanceof XElement) {
                XText node = new XText(text);
                node.parent = this;
                nodes.add(index++, node);
            }
        }
    }

    private static void flatten(Object content, List<Object> target) {
        if (content == null) {
            return;
        }
        if (content instanceof Object[] array) {
            for (Object item : array) {
                flatten(item, target);
            }
        } else if (content instanceof Collection<?> collection) {
            for (Object item : collection) {
                flatten(item, target);
            }
        } else if (content instanceof Stream<?> stream) {
            stream.forEach(item -> flatten(item, target));
        } else {
            target.add(content);
        }
    }

    /** The XML text of a value the way .NET LINQ to XML converts it ({@code XmlConvert}). */
    static String stringOf(Object value) {
        if (value instanceof String text) {
            return text;
        }
        if (value instanceof Boolean flag) {
            return flag ? "true" : "false";
        }
        if (value instanceof Double number) {
            return NetFormat.xmlDouble(number);
        }
        if (value instanceof Float number) {
            return NetFormat.xmlDouble(number);
        }
        return value.toString();
    }

    private static void collect(XContainer container, XName name, List<XElement> result) {
        for (XNode node : container.nodes) {
            if (node instanceof XElement element) {
                if (name == null || element.name() == name) {
                    result.add(element);
                }
                collect(element, name, result);
            }
        }
    }

    private static void collectNodes(XContainer container, List<XNode> result) {
        for (XNode node : container.nodes) {
            result.add(node);
            if (node instanceof XContainer child) {
                collectNodes(child, result);
            }
        }
    }
}
