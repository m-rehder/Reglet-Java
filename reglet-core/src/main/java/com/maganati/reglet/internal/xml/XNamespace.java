package com.maganati.reglet.internal.xml;

import java.util.Objects;

/**
 * An XML namespace (C# {@code XNamespace}); instances are interned, so {@code ==} compares. Namespaces and names are held
 * weakly: one nobody uses any more is freed. Internal API.
 */
public final class XNamespace {
    static final WeakInterner<XNamespace> CACHE = new WeakInterner<>();

    /** The empty namespace. */
    public static final XNamespace NONE = get("");
    /** The {@code xml} namespace. */
    public static final XNamespace XML = get("http://www.w3.org/XML/1998/namespace");
    /** The {@code xmlns} namespace of namespace declarations. */
    public static final XNamespace XMLNS = get("http://www.w3.org/2000/xmlns/");

    private final String uri;
    final WeakInterner<XName> names = new WeakInterner<>();

    private XNamespace(String uri) {
        this.uri = uri;
    }

    /** The namespace with the URI ({@code (XNamespace)"uri"}). */
    public static XNamespace get(String uri) {
        Objects.requireNonNull(uri, "uri");
        return CACHE.get(uri, XNamespace::new);
    }

    /** The URI of the namespace ({@code NamespaceName}). */
    public String uri() {
        return uri;
    }

    /** The name in this namespace ({@code ns + "local"}). */
    public XName name(String localName) {
        return names.get(localName, local -> new XName(this, local));
    }

    @Override
    public String toString() {
        return uri;
    }
}
