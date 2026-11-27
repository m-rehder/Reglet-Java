package io.github.mrehder.reglet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.mrehder.reglet.internal.NetFormat;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** The hashes are those of the same dump of the .NET 10 Barcode.Create output (Reglet d363e51, run with DOTNET_SYSTEM_GLOBALIZATION_INVARIANT=1). */
class BarcodeTest {
    private static String dump(DrawingShape shape) {
        String steps = shape.path().stream().map(p -> {
            String command = switch (p.command()) {
                case MOVE_TO -> "MoveTo";
                case LINE_TO -> "LineTo";
                case CUBIC_TO -> "CubicTo";
                case CLOSE -> "Close";
            };
            return command + ":" + NetFormat.roundTrip(p.x().points()) + "," + NetFormat.roundTrip(p.y().points());
        }).collect(Collectors.joining(";"));
        return steps + "|" + NetFormat.roundTrip(shape.width().points()) + "x" + NetFormat.roundTrip(shape.height().points());
    }

    private static String hash(BarcodeSymbology symbology, String text, QrErrorCorrection level) throws Exception {
        DrawingShape shape = Barcode.create(symbology, text, Length.fromPoints(1), null, null, null, level);
        return HexFormat.of().withUpperCase().formatHex(MessageDigest.getInstance("SHA-256").digest(dump(shape).getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void matchesDotNet() throws Exception {
        assertEquals("FD87E6ED1C220905C2F3F162DE3398D3BBE6513FD633BA3772A2178CEBFAA3EC", hash(BarcodeSymbology.QR_CODE, "Hello, World!", QrErrorCorrection.MEDIUM));
        assertEquals("CC5E44F53A8B951DCCE781C9D5C5D0F93F1BED174D7FC0724FAD7F8624D851D7", hash(BarcodeSymbology.QR_CODE, "12345678901234567890", QrErrorCorrection.HIGH));
        assertEquals("B0399F0F0F9E63036CC3DEF688F87B7712FC867C576BC1861FFFD3C78E7401FE", hash(BarcodeSymbology.QR_CODE, "HTTPS://EXAMPLE.COM/ABC", QrErrorCorrection.LOW));
        assertEquals("EB1E4069045A8402A7142209347F6C5C26F029D726A843C52B74E8E93EC96D16", hash(BarcodeSymbology.QR_CODE, "Grüße 🙂 ".repeat(40), QrErrorCorrection.QUARTILE));
        assertEquals("FDDD3EAC7557AFDBBC610EA19774E249068D7FFF22CB70B955B47040C07D5D85", hash(BarcodeSymbology.CODE128, "Ab12345\tx", QrErrorCorrection.MEDIUM));
        assertEquals("2E208ED83405852172D86A8E2C736D368161503DD3FEC2B0F58043DA18E2E587", hash(BarcodeSymbology.EAN13, "400638133393", QrErrorCorrection.MEDIUM));
        assertEquals("ADE3ABCEB506E3346E72DB459AFE8D29201D1FBC916D42325D13520DD4116537", hash(BarcodeSymbology.EAN8, "9638507", QrErrorCorrection.MEDIUM));
    }

    @Test
    void rejectsWrongCheckDigit() {
        assertEquals(1, Barcode.eanCheckDigit("400638133393"));
        assertThrows(IllegalArgumentException.class, () -> Barcode.create(BarcodeSymbology.EAN13, "4006381333932"));
    }
}
