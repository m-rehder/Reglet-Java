package io.github.mrehder.reglet.internal.xml;

/**
 * An XML declaration (C# {@code XDeclaration}); null values are left out.
 *
 * @param version the version, e.g. {@code 1.0}
 * @param encoding the encoding as written, e.g. {@code UTF-8}
 * @param standalone {@code yes}, {@code no} or null
 */
public record XDeclaration(String version, String encoding, String standalone) {
    @Override
    public String toString() {
        StringBuilder builder = new StringBuilder("<?xml");
        if (version != null) {
            builder.append(" version=\"").append(version).append('"');
        }
        if (encoding != null) {
            builder.append(" encoding=\"").append(encoding).append('"');
        }
        if (standalone != null) {
            builder.append(" standalone=\"").append(standalone).append('"');
        }
        return builder.append("?>").toString();
    }
}
