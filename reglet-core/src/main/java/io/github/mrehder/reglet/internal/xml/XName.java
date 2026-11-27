package io.github.mrehder.reglet.internal.xml;

/** An expanded XML name (C# {@code XName}); instances are interned per namespace. Internal API. */
public final class XName {
    private final XNamespace namespace;
    private final String localName;

    XName(XNamespace namespace, String localName) {
        this.namespace = namespace;
        this.localName = localName;
    }

    /** A name without namespace ({@code (XName)"local"}). */
    public static XName of(String localName) {
        return XNamespace.NONE.name(localName);
    }

    /** A name in the namespace with the URI. */
    public static XName of(String namespaceUri, String localName) {
        return XNamespace.get(namespaceUri).name(localName);
    }

    /** The namespace. */
    public XNamespace namespace() {
        return namespace;
    }

    /** The namespace URI ({@code NamespaceName}). */
    public String namespaceName() {
        return namespace.uri();
    }

    /** The local name. */
    public String localName() {
        return localName;
    }

    /** {@code {ns}local}, or the local name without namespace, as in .NET. */
    @Override
    public String toString() {
        return namespace.uri().isEmpty() ? localName : "{" + namespace.uri() + "}" + localName;
    }
}
