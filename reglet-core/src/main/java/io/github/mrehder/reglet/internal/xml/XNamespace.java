package io.github.mrehder.reglet.internal.xml;

import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/** An XML namespace (C# {@code XNamespace}); instances are interned, so {@code ==} compares. Internal API. */
public final class XNamespace {
    private static final ConcurrentHashMap<String, XNamespace> CACHE = new ConcurrentHashMap<>();

    /** The empty namespace. */
    public static final XNamespace NONE = get("");
    /** The {@code xml} namespace. */
    public static final XNamespace XML = get("http://www.w3.org/XML/1998/namespace");
    /** The {@code xmlns} namespace of namespace declarations. */
    public static final XNamespace XMLNS = get("http://www.w3.org/2000/xmlns/");

    private final String uri;
    private final ConcurrentHashMap<String, XName> names = new ConcurrentHashMap<>();

    private XNamespace(String uri) {
        this.uri = uri;
    }

    /** The namespace with the URI ({@code (XNamespace)"uri"}). */
    public static XNamespace get(String uri) {
        Objects.requireNonNull(uri, "uri");
        return CACHE.computeIfAbsent(uri, XNamespace::new);
    }

    /** The URI of the namespace ({@code NamespaceName}). */
    public String uri() {
        return uri;
    }

    /** The name in this namespace ({@code ns + "local"}). */
    public XName name(String localName) {
        return names.computeIfAbsent(localName, local -> new XName(this, local));
    }

    @Override
    public String toString() {
        return uri;
    }
}
