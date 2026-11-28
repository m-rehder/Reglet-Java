package com.maganati.reglet.validation;

import com.maganati.reglet.internal.IssueList;
import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.internal.xml.XAttribute;
import com.maganati.reglet.internal.xml.XElement;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Set;

/**
 * The ODF 1.3 and 1.4 RELAX NG schemas (OASIS, embedded unmodified): the document schema for content, styles, meta and
 * settings parts, and the manifest schema. A part declaring version 1.4 is checked against 1.4, any other against 1.3
 * (the earlier versions' documents are, with few exceptions, valid 1.3). Loaded once each and frozen; each validation
 * derives its patterns in a factory of its own.
 */
final class OdfSchemas {
    private OdfSchemas() {}

    private static final class Document13 {
        static final RngSchema SCHEMA = load("OpenDocument-v1.3-schema.rng");
    }

    private static final class Document14 {
        static final RngSchema SCHEMA = load("OpenDocument-v1.4-schema.rng");
    }

    private static final class Manifest13 {
        static final RngSchema SCHEMA = load("OpenDocument-v1.3-manifest-schema.rng");
    }

    private static final class Manifest14 {
        static final RngSchema SCHEMA = load("OpenDocument-v1.4-manifest-schema.rng");
    }

    /** The document schema for a part's office:version. */
    static RngSchema document(String version) {
        return "1.4".equals(version) ? Document14.SCHEMA : Document13.SCHEMA;
    }

    /** The manifest schema for a manifest's manifest:version. */
    static RngSchema manifest(String version) {
        return "1.4".equals(version) ? Manifest14.SCHEMA : Manifest13.SCHEMA;
    }

    /**
     * Validates a part. Markup in namespaces the schema does not know is removed first: ODF calls a document with such
     * foreign markup (LibreOffice's loext, for example) an extended conforming document when it is valid without it.
     */
    static void validate(RngSchema schema, XElement root, String part, IssueList issues) {
        removeForeign(root, schema.namespaces());
        try {
            new RngValidator(schema, (node, message) -> issues.error(part, PackageXml.line(node), message)).validate(root);
        } catch (RngPatterns.BudgetExceededException exception) {
            issues.warning(part, null, "The part is too complex to check against the schema completely; the check stopped.");
        }
    }

    private static void removeForeign(XElement root, Set<String> namespaces) {
        for (XElement element : root.descendants().stream().filter(element -> !namespaces.contains(element.name().namespaceName())).toList()) {
            element.remove();
        }
        for (XElement element : root.descendantsAndSelf()) {
            for (XAttribute attribute : element.attributes().stream()
                    .filter(attribute -> !attribute.isNamespaceDeclaration() && !namespaces.contains(attribute.name().namespaceName())).toList()) {
                attribute.remove();
            }
        }
    }

    private static RngSchema load(String file) {
        try (InputStream stream = OdfSchemas.class.getResourceAsStream("schemas/" + file)) {
            if (stream == null) {
                throw new IllegalStateException("The schema " + file + " is not embedded.");
            }
            return new RngSchema(ReaderGuard.loadXml(stream).root());
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }
}
