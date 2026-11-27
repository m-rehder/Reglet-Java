package io.github.mrehder.reglet.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.mrehder.reglet.internal.xml.XElement;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** c14n.net.txt is the .NET 10 output of the internal XmlCanonicalizer (via reflection) for each line and its first child. */
class XmlCanonicalizerTest {
    private static List<String> lines(String name) throws IOException {
        try (InputStream input = XmlCanonicalizerTest.class.getResourceAsStream("/parity/" + name)) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8).lines().toList();
        }
    }

    @Test
    void matchesDotNet() throws IOException {
        List<String> actual = new ArrayList<>();
        for (String line : lines("c14n.txt")) {
            XElement element = XElement.parse(line);
            actual.add(new String(XmlCanonicalizer.canonicalize(element), StandardCharsets.UTF_8));
            actual.add(new String(XmlCanonicalizer.canonicalize(element.elements().get(0)), StandardCharsets.UTF_8));
        }
        assertEquals(lines("c14n.net.txt"), actual);
    }
}
