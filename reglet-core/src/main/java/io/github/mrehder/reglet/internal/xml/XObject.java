package io.github.mrehder.reglet.internal.xml;

/** Base of the XML tree types (C# {@code XObject}). Internal API. */
public abstract class XObject {
    XContainer parent;
    int line;
    int column;
    private java.util.List<Object> annotations;

    XObject() {}

    /** The parent element, or null (also for a root under a document). */
    public XElement parent() {
        return parent instanceof XElement element ? element : null;
    }

    /** The document, or null. */
    public XDocument document() {
        XObject node = this;
        while (node.parent != null) {
            node = node.parent;
        }
        return node instanceof XDocument document ? document : null;
    }

    /** Line of the object in the parsed source (1-based), 0 when unknown ({@code IXmlLineInfo}). */
    public int lineNumber() {
        return line;
    }

    /** Column of the object in the parsed source (1-based), 0 when unknown. */
    public int linePosition() {
        return column;
    }

    /** Adds an annotation ({@code AddAnnotation}); copies of the node do not carry it. */
    public void addAnnotation(Object annotation) {
        if (annotations == null) {
            annotations = new java.util.ArrayList<>(1);
        }
        annotations.add(java.util.Objects.requireNonNull(annotation, "annotation"));
    }

    /** The first annotation of the type, or null ({@code Annotation<T>}). */
    public <T> T annotation(Class<T> type) {
        if (annotations != null) {
            for (Object annotation : annotations) {
                if (type.isInstance(annotation)) {
                    return type.cast(annotation);
                }
            }
        }
        return null;
    }
}
