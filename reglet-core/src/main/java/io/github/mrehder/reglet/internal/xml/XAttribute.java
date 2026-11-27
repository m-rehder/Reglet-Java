package io.github.mrehder.reglet.internal.xml;

import java.util.Objects;

/** An attribute (C# {@code XAttribute}). Internal API. */
public final class XAttribute extends XObject {
    private final XName name;
    private String value;

    /** Creates an attribute; the value is converted like .NET ({@code bool} → {@code true}/{@code false}). */
    public XAttribute(XName name, Object value) {
        this.name = Objects.requireNonNull(name, "name");
        this.value = XContainer.stringOf(Objects.requireNonNull(value, "value"));
    }

    /** The name. */
    public XName name() {
        return name;
    }

    /** The value. */
    public String value() {
        return value;
    }

    /** Replaces the value. */
    public void setValue(Object value) {
        this.value = XContainer.stringOf(Objects.requireNonNull(value, "value"));
    }

    /** Whether the attribute declares a namespace ({@code xmlns} or {@code xmlns:p}). */
    public boolean isNamespaceDeclaration() {
        return name.namespace() == XNamespace.XMLNS || (name.namespace() == XNamespace.NONE && name.localName().equals("xmlns"));
    }

    /** Removes the attribute from its element. */
    public void remove() {
        if (!(parent instanceof XElement element)) {
            throw new IllegalStateException("The parent is missing.");
        }
        element.attributes.remove(this);
        parent = null;
    }

    @Override
    public String toString() {
        return name.localName() + "=\"" + value + "\"";
    }
}
