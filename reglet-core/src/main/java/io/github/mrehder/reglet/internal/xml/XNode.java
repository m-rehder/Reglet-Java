package io.github.mrehder.reglet.internal.xml;

import java.util.ArrayList;
import java.util.List;

/** A node of the XML tree (C# {@code XNode}). Internal API. */
public abstract class XNode extends XObject {
    XNode() {}

    /** A deep copy without parent. */
    abstract XNode cloneNode();

    /** Writes the node ({@code WriteTo}). */
    public abstract void writeTo(XmlWriter writer);

    /** Removes the node from its parent. */
    public void remove() {
        if (parent == null) {
            throw new IllegalStateException("The parent is missing.");
        }
        parent.nodes.remove(indexInParent());
        parent = null;
    }

    /** The next sibling node, or null. */
    public XNode nextNode() {
        if (parent == null) {
            return null;
        }
        int index = indexInParent();
        return index + 1 < parent.nodes.size() ? parent.nodes.get(index + 1) : null;
    }

    /** The previous sibling node, or null. */
    public XNode previousNode() {
        if (parent == null) {
            return null;
        }
        int index = indexInParent();
        return index > 0 ? parent.nodes.get(index - 1) : null;
    }

    /** Adds content directly after this node. */
    public void addAfterSelf(Object... content) {
        requireParent().insert(indexInParent() + 1, content);
    }

    /** Adds content directly before this node. */
    public void addBeforeSelf(Object... content) {
        requireParent().insert(indexInParent(), content);
    }

    /** Replaces this node with the content. */
    public void replaceWith(Object... content) {
        XContainer container = requireParent();
        int index = indexInParent();
        remove();
        container.insert(index, content);
    }

    /** The sibling elements after this node. */
    public List<XElement> elementsAfterSelf() {
        List<XElement> result = new ArrayList<>();
        if (parent != null) {
            List<XNode> siblings = parent.nodes;
            for (int i = indexInParent() + 1; i < siblings.size(); i++) {
                if (siblings.get(i) instanceof XElement element) {
                    result.add(element);
                }
            }
        }
        return result;
    }

    /** The sibling elements before this node. */
    public List<XElement> elementsBeforeSelf() {
        List<XElement> result = new ArrayList<>();
        if (parent != null) {
            List<XNode> siblings = parent.nodes;
            for (int i = 0, end = indexInParent(); i < end; i++) {
                if (siblings.get(i) instanceof XElement element) {
                    result.add(element);
                }
            }
        }
        return result;
    }

    /** The sibling nodes after this node. */
    public List<XNode> nodesAfterSelf() {
        return parent == null ? List.of() : new ArrayList<>(parent.nodes.subList(indexInParent() + 1, parent.nodes.size()));
    }

    /** The ancestor elements, nearest first. */
    public List<XElement> ancestors() {
        List<XElement> result = new ArrayList<>();
        for (XElement element = parent(); element != null; element = element.parent()) {
            result.add(element);
        }
        return result;
    }

    /** The XML of the node without formatting. */
    @Override
    public String toString() {
        // shortcut: always SaveOptions.DisableFormatting; .NET's default ToString() indents. Add indenting when a caller needs it.
        java.io.StringWriter target = new java.io.StringWriter();
        try (XmlWriter writer = new XmlWriter(target, true)) {
            writeTo(writer);
        }
        return target.toString();
    }

    private XContainer requireParent() {
        if (parent == null) {
            throw new IllegalStateException("The parent is missing.");
        }
        return parent;
    }

    private int indexInParent() {
        List<XNode> siblings = parent.nodes;
        for (int i = 0; i < siblings.size(); i++) {
            if (siblings.get(i) == this) {
                return i;
            }
        }
        throw new IllegalStateException("The node is not a child of its parent.");
    }
}
