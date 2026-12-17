package com.maganati.reglet.pdf;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

import com.maganati.reglet.pdf.internal.PdfDictionary;
import com.maganati.reglet.pdf.internal.PdfFilter;
import com.maganati.reglet.pdf.internal.PdfInteger;
import com.maganati.reglet.pdf.internal.PdfStreamFilters;
import com.maganati.reglet.pdf.internal.PdfValue;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.DeflaterOutputStream;
import org.junit.jupiter.api.Test;

/** Port of PdfFilterChecks: the stream filters (ASCII85, LZW, RunLength) and the /DecodeParms predictors (TIFF and PNG). */
class PdfFilterTest {
    private static byte[] decode(String filter, byte[] data, PdfDictionary parameters) {
        return PdfStreamFilters.decode(data, List.of(new PdfFilter(filter, parameters)));
    }

    private static byte[] decode(String filter, String text) {
        return decode(filter, text.getBytes(StandardCharsets.US_ASCII), null);
    }

    private static PdfDictionary parameters(int predictor, int colors, int bitsPerComponent, int columns) {
        Map<String, PdfValue> entries = new LinkedHashMap<>();
        entries.put("Predictor", new PdfInteger(predictor));
        entries.put("Colors", new PdfInteger(colors));
        entries.put("BitsPerComponent", new PdfInteger(bitsPerComponent));
        entries.put("Columns", new PdfInteger(columns));
        return new PdfDictionary(entries);
    }

    private static byte[] deflate(byte[] data) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (DeflaterOutputStream zlib = new DeflaterOutputStream(output)) {
            zlib.write(data);
        }
        return output.toByteArray();
    }

    @Test
    void decodesAscii85() {
        assertArrayEquals("Man ".getBytes(StandardCharsets.US_ASCII), decode("ASCII85Decode", "9jqo^~>"));
        assertArrayEquals(new byte[4], decode("ASCII85Decode", "z~>"), "'z' is zero");
    }

    @Test
    void decodesRunLength() {
        // 2 -> three literals, 254 -> 3 times the next byte, 128 -> end.
        assertArrayEquals("ABCxxx".getBytes(StandardCharsets.US_ASCII), decode("RunLengthDecode", new byte[] {2, 'A', 'B', 'C', (byte) 254, 'x', (byte) 128}, null));
    }

    @Test
    void decodesLzwSpecVector() {
        // PDF specification 7.4.4.2: the codes of "-----A---B".
        int[] codes = {256, 45, 258, 258, 65, 259, 66, 257};
        List<Boolean> bits = new ArrayList<>();
        for (int code : codes) {
            for (int index = 8; index >= 0; index--) {
                bits.add(((code >> index) & 1) == 1);
            }
        }
        byte[] packed = new byte[(bits.size() + 7) / 8];
        for (int index = 0; index < bits.size(); index++) {
            if (bits.get(index)) {
                packed[index / 8] |= (byte) (1 << (7 - (index % 8)));
            }
        }
        assertArrayEquals(new byte[] {45, 45, 45, 45, 45, 65, 45, 45, 45, 66}, decode("LZWDecode", packed, null));
    }

    @Test
    void decodesPredictors() throws IOException {
        // PNG Up: two rows of 3 bytes, the second encoded with filter 2.
        assertArrayEquals(new byte[] {10, 20, 30, 15, 25, 35}, decode("FlateDecode", deflate(new byte[] {0, 10, 20, 30, 2, 5, 5, 5}), parameters(12, 1, 8, 3)));
        // TIFF predictor 2: each sample is the difference from the previous sample of the row.
        assertArrayEquals(new byte[] {10, 20, 30, 15, 25, 35}, decode("FlateDecode", deflate(new byte[] {10, 10, 10, 15, 10, 10}), parameters(2, 1, 8, 3)));
    }
}
