package com.maganati.reglet.validation;

import com.maganati.reglet.internal.IssueList;
import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.internal.ZipReader;
import com.maganati.reglet.internal.xml.XDocument;
import com.maganati.reglet.internal.xml.XmlException;
import java.io.IOException;
import java.io.InputStream;
import java.util.zip.ZipException;

/** Loads a package part as XML with line numbers, within the reader limits; a malformed part is reported. */
final class PackageXml {
    private PackageXml() {}

    static XDocument load(ZipReader.Entry entry, IssueList issues) throws IOException {
        byte[] data;
        try (InputStream stream = ReaderGuard.openBounded(entry)) {
            data = stream.readAllBytes();
        } catch (ZipException exception) {
            issues.error(entry.fullName(), null, "The part cannot be decompressed: " + exception.getMessage());
            return null;
        }
        try {
            return ReaderGuard.loadXml(data);
        } catch (XmlException exception) {
            issues.error(entry.fullName(), exception.lineNumber() > 0 ? exception.lineNumber() : null, "The XML is not well-formed: " + exception.getMessage());
            return null;
        }
    }

    /** The line of a node ({@code IXmlLineInfo}); null when unknown or when markup compatibility copied the node. */
    static Integer line(com.maganati.reglet.internal.xml.XObject node) {
        return node.annotation(MarkupCompatibility.Copied.class) == null && node.lineNumber() > 0 ? node.lineNumber() : null;
    }
}
