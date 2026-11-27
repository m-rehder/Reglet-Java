package io.github.mrehder.reglet;

import io.github.mrehder.reglet.internal.QrEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Creates barcodes as vector shapes (ADR-0023): a {@link DrawingShape} of kind freeform whose path is
 * the dark modules. The shape is transparent around the code; put it on a light surface.
 */
public final class Barcode {
    private static final String[] CODE128_PATTERNS = {
        "212222", "222122", "222221", "121223", "121322", "131222", "122213", "122312", "132212", "221213",
        "221312", "231212", "112232", "122132", "122231", "113222", "123122", "123221", "223211", "221132",
        "221231", "213212", "223112", "312131", "311222", "321122", "321221", "312212", "322112", "322211",
        "212123", "212321", "232121", "111323", "131123", "131321", "112313", "132113", "132311", "211313",
        "231113", "231311", "112133", "112331", "132131", "113123", "113321", "133121", "313121", "211331",
        "231131", "213113", "213311", "213131", "311123", "311321", "331121", "312113", "312311", "332111",
        "314111", "221411", "431111", "111224", "111422", "121124", "121421", "141122", "141221", "112214",
        "112412", "122114", "122411", "142112", "142211", "241211", "221114", "413111", "241112", "134111",
        "111242", "121142", "121241", "114212", "124112", "124211", "411212", "421112", "421211", "212141",
        "214121", "412121", "111143", "111341", "131141", "114113", "114311", "411113", "411311", "113141",
        "114131", "311141", "411131", "211412", "211214", "211232", "2331112",
    };
    private static final String[] EAN_L = {
        "0001101", "0011001", "0010011", "0111101", "0100011", "0110001", "0101111", "0111011", "0110111", "0001011",
    };
    private static final String[] EAN_G = {
        "0100111", "0110011", "0011011", "0100001", "0011101", "0111001", "0000101", "0010001", "0001001", "0010111",
    };
    private static final String[] EAN_PARITY = {
        "LLLLLL", "LLGLGG", "LLGGLG", "LLGGGL", "LGLLGG", "LGGLLG", "LGGGLL", "LGLGLG", "LGLGGL", "LGGLGL",
    };

    private Barcode() {}

    /** Creates a barcode shape with the default sizes, black bars, the default quiet zone and medium QR error correction. */
    public static DrawingShape create(BarcodeSymbology symbology, String content) {
        return create(symbology, content, null, null, null, null, QrErrorCorrection.MEDIUM);
    }

    /**
     * Creates a barcode shape.
     *
     * @param content the content (EAN: digits only)
     * @param moduleWidth the width of the narrowest bar; 0.33 mm when null
     * @param height the height of the bars; 15 mm when null; ignored by a QR code, which is square
     * @param color the color of the bars; black when null
     * @param quietZoneModules the empty width around the code in modules; 10 left and right for a 1D code (no margin
     *     above and below), 4 on all sides for a QR code, when null
     * @param errorCorrection the error correction level of a QR code; ignored by the other symbologies
     * @return a shape whose alt text is the content
     * @throws IllegalArgumentException the content cannot be encoded or a size is not positive
     */
    public static DrawingShape create(BarcodeSymbology symbology, String content, Length moduleWidth, Length height,
        Color color, Integer quietZoneModules, QrErrorCorrection errorCorrection) {
        Objects.requireNonNull(content, "content");
        Objects.requireNonNull(symbology, "symbology");
        Length module = moduleWidth != null ? moduleWidth : Length.fromMillimeters(0.33);
        Length barHeight = height != null ? height : Length.fromMillimeters(15);
        int quiet = quietZoneModules != null ? quietZoneModules : (symbology == BarcodeSymbology.QR_CODE ? 4 : 10);
        if (module.points() <= 0 || barHeight.points() <= 0 || quiet < 0) {
            throw new IllegalArgumentException("Sizes must be positive.");
        }
        if (symbology == BarcodeSymbology.QR_CODE) {
            if (content.isEmpty() || errorCorrection == null) {
                throw new IllegalArgumentException("A QR code needs content and a known error correction level.");
            }
            return shape(QrEncoder.encode(content, errorCorrection), module, module, quiet, color, content, true);
        }
        boolean[] modules = switch (symbology) {
            case CODE128 -> encodeCode128(content);
            case EAN13 -> encodeEan(content, 13);
            case EAN8 -> encodeEan(content, 8);
            case QR_CODE -> throw new AssertionError();
        };
        // A 1D code is one row; its quiet zone is only on the sides.
        return shape(new boolean[][] {modules}, module, barHeight, quiet, color, content, false);
    }

    // Dark runs of every row become rectangles of one path (one fill, so no seams between rows).
    private static DrawingShape shape(boolean[][] rows, Length module, Length rowHeight, int quiet, Color color, String content,
        boolean quietVertical) {
        int width = rows[0].length;
        List<ShapePathStep> path = new ArrayList<>();
        double top = quietVertical ? quiet * module.points() : 0;
        for (int r = 0; r < rows.length; r++) {
            Length y0 = Length.fromPoints(top + r * rowHeight.points());
            Length y1 = Length.fromPoints(top + (r + 1) * rowHeight.points());
            for (int i = 0; i < width; ) {
                if (!rows[r][i]) {
                    i++;
                    continue;
                }
                int start = i;
                while (i < width && rows[r][i]) {
                    i++;
                }
                Length x0 = Length.fromPoints((quiet + start) * module.points());
                Length x1 = Length.fromPoints((quiet + i) * module.points());
                path.add(new ShapePathStep(ShapePathCommand.MOVE_TO, x0, y0));
                path.add(new ShapePathStep(ShapePathCommand.LINE_TO, x1, y0));
                path.add(new ShapePathStep(ShapePathCommand.LINE_TO, x1, y1));
                path.add(new ShapePathStep(ShapePathCommand.LINE_TO, x0, y1));
                path.add(new ShapePathStep(ShapePathCommand.CLOSE, Length.ZERO, Length.ZERO));
            }
        }
        Length height = Length.fromPoints(2 * top + rows.length * rowHeight.points());
        return new DrawingShape(ShapeKind.FREEFORM, Length.fromPoints((width + 2 * quiet) * module.points()), height, null, path)
            .withFill(color != null ? color : Color.BLACK).withAltText(content);
    }

    /**
     * The check digit of an EAN-13 or EAN-8 number without its check digit.
     *
     * @param digits the digits (7 or 12)
     * @return the check digit 0–9
     * @throws IllegalArgumentException the text is not 7 or 12 digits
     */
    public static int eanCheckDigit(String digits) {
        Objects.requireNonNull(digits, "digits");
        if ((digits.length() != 7 && digits.length() != 12) || !allDigits(digits)) {
            throw new IllegalArgumentException("Expected 7 or 12 digits.");
        }
        int sum = 0;
        for (int i = 0; i < digits.length(); i++) {
            // The digit next to the check digit weighs 3, then 1, 3, 1 ...
            sum += (digits.charAt(digits.length() - 1 - i) - '0') * (i % 2 == 0 ? 3 : 1);
        }
        return (10 - sum % 10) % 10;
    }

    /** Internal API: the Code 128 symbol values of the content, including start, check and stop (for tests). */
    public static List<Integer> code128Values(String content) {
        Objects.requireNonNull(content, "content");
        if (content.isEmpty() || content.chars().anyMatch(c -> c > 127)) {
            throw new IllegalArgumentException("Code 128 needs at least one character with code 0-127.");
        }
        List<Integer> values = new ArrayList<>();
        char set = '\0';
        for (int i = 0; i < content.length(); ) {
            int run = 0;
            while (i + run < content.length() && isDigit(content.charAt(i + run))) {
                run++;
            }
            if (run >= 4 || (i == 0 && run == content.length() && run >= 2)) {
                if (run % 2 == 1) {
                    // An odd run: its first digit goes into the current set so the rest pairs up.
                    if (set == '\0') {
                        set = 'B';
                        values.add(104);
                    }
                    values.add(content.charAt(i) - 32);
                    i++;
                    run--;
                }
                values.add(set == '\0' ? 105 : 99);
                set = 'C';
                for (int end = i + run; i < end; i += 2) {
                    values.add((content.charAt(i) - '0') * 10 + content.charAt(i + 1) - '0');
                }
                continue;
            }
            char c = content.charAt(i++);
            if (set == '\0' || set == 'C') {
                boolean start = set == '\0';
                set = c < 32 ? 'A' : 'B';
                values.add(start ? (set == 'A' ? 103 : 104) : (set == 'A' ? 101 : 100));
            }
            if (set == 'A' ? c >= 96 : c < 32) {
                values.add(98); // SHIFT: one character from the other set
                values.add(set == 'A' ? c - 32 : c + 64);
            } else {
                values.add(set == 'A' && c < 32 ? c + 64 : c - 32);
            }
        }
        int sum = values.get(0);
        for (int i = 1; i < values.size(); i++) {
            sum += i * values.get(i);
        }
        values.add(sum % 103);
        values.add(106);
        return values;
    }

    private static boolean[] encodeCode128(String content) {
        List<Boolean> modules = new ArrayList<>();
        for (int value : code128Values(content)) {
            boolean dark = true;
            for (char width : CODE128_PATTERNS[value].toCharArray()) {
                for (int k = 0; k < width - '0'; k++) {
                    modules.add(dark);
                }
                dark = !dark;
            }
        }
        boolean[] result = new boolean[modules.size()];
        for (int i = 0; i < result.length; i++) {
            result[i] = modules.get(i);
        }
        return result;
    }

    private static boolean[] encodeEan(String content, int length) {
        if (!allDigits(content) || content.length() != length && content.length() != length - 1) {
            throw new IllegalArgumentException("EAN-" + length + " needs " + (length - 1) + " or " + length + " digits.");
        }
        String body = content.substring(0, length - 1);
        int check = eanCheckDigit(body);
        if (content.length() == length && content.charAt(length - 1) - '0' != check) {
            throw new IllegalArgumentException("The check digit is wrong; expected " + check + ".");
        }
        String digits = body + (char) ('0' + check);
        StringBuilder bits = new StringBuilder("101");
        int half = length / 2;
        int skip = length == 13 ? 1 : 0;
        String parity = length == 13 ? EAN_PARITY[digits.charAt(0) - '0'] : "LLLL";
        for (int i = 0; i < half; i++) {
            int d = digits.charAt(skip + i) - '0';
            bits.append(parity.charAt(i) == 'L' ? EAN_L[d] : EAN_G[d]);
        }
        bits.append("01010");
        for (int i = 0; i < half; i++) {
            int d = digits.charAt(skip + half + i) - '0';
            for (char b : EAN_L[d].toCharArray()) {
                bits.append(b == '0' ? '1' : '0');
            }
        }
        bits.append("101");
        boolean[] result = new boolean[bits.length()];
        for (int i = 0; i < result.length; i++) {
            result[i] = bits.charAt(i) == '1';
        }
        return result;
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private static boolean allDigits(String text) {
        return text.chars().allMatch(c -> c >= '0' && c <= '9');
    }
}
