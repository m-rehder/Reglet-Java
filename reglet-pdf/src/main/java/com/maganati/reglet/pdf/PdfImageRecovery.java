package com.maganati.reglet.pdf;

import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.ReadWarning;
import com.maganati.reglet.UnsupportedFeatureException;
import com.maganati.reglet.internal.ImageMetadata;
import com.maganati.reglet.internal.ImageMetadataReader;
import com.maganati.reglet.internal.PngEncoder;
import com.maganati.reglet.pdf.internal.PdfArray;
import com.maganati.reglet.pdf.internal.PdfDictionary;
import com.maganati.reglet.pdf.internal.PdfFile;
import com.maganati.reglet.pdf.internal.PdfStreamValue;
import com.maganati.reglet.pdf.internal.PdfValue;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Recovers the image XObjects of a page as PNG or JPEG image blocks (ADR-0033). */
final class PdfImageRecovery {

    private PdfImageRecovery() {}

    static ImageBlock decode(PdfFile file, PdfStreamValue stream, List<ReadWarning> warnings) {
        try {
            PdfDictionary dictionary = stream.dictionary();
            List<String> filters = filterNames(file, dictionary.get("Filter"));
            if (filters.equals(List.of("DCTDecode")) || filters.equals(List.of("DCT"))) {
                ImageMetadata meta = ImageMetadataReader.read(stream.raw(), ImageMediaType.JPEG);
                if (meta.components() == 1 || meta.components() == 3) {
                    return new ImageBlock(stream.raw(), ImageMediaType.JPEG);
                }
                return skip(warnings, "a JPEG image that is neither gray nor RGB");
            }
            Double bits = file.number(dictionary.get("BitsPerComponent"));
            Double width = file.number(dictionary.get("Width"));
            Double height = file.number(dictionary.get("Height"));
            if (bits == null || bits != 8 || width == null || height == null || width < 1 || height < 1 || width * height > 50_000_000) {
                return skip(warnings, "an image that is not 8 bits per component");
            }
            Integer components = components(file, dictionary.get("ColorSpace"));
            if (components == null || filters.stream().anyMatch(name -> name.equals("DCTDecode") || name.equals("DCT") || name.equals("JPXDecode")
                    || name.equals("JBIG2Decode") || name.equals("CCITTFaxDecode"))) {
                return skip(warnings, "an image with an unsupported color space or filter");
            }
            byte[] samples = file.decodeStream(stream);
            int w = (int) (double) width;
            int h = (int) (double) height;
            if (samples.length < w * h * components) {
                return skip(warnings, "an image whose data is shorter than its size");
            }
            byte[] alpha = null;
            PdfStreamValue mask = file.stream(dictionary.get("SMask"));
            if (mask != null && Objects.equals(file.number(mask.dictionary().get("Width")), width) && Objects.equals(file.number(mask.dictionary().get("Height")), height)
                    && Objects.equals(file.number(mask.dictionary().get("BitsPerComponent")), 8.0)) {
                alpha = file.decodeStream(mask);
                if (alpha.length < w * h) {
                    alpha = null;
                }
            }
            return new ImageBlock(PngEncoder.encode(w, h, components, samples, alpha), ImageMediaType.PNG);
        } catch (UnsupportedFeatureException | IllegalArgumentException exception) {
            return skip(warnings, "an image that cannot be decoded");
        }
    }

    private static ImageBlock skip(List<ReadWarning> warnings, String what) {
        String message = "PDF: " + what + " is not recovered.";
        if (warnings.stream().noneMatch(warning -> warning.message().equals(message))) {
            warnings.add(new ReadWarning(message));
        }
        return null;
    }

    private static List<String> filterNames(PdfFile file, PdfValue value) {
        List<String> names = new ArrayList<>();
        String single = file.name(value);
        PdfArray array = single == null ? file.array(value) : null;
        if (single != null) {
            names.add(single);
        } else if (array != null) {
            for (PdfValue item : array.items()) {
                String name = file.name(item);
                if (name != null) {
                    names.add(name);
                }
            }
        }
        return names;
    }

    private static Integer components(PdfFile file, PdfValue colorSpace) {
        String name = file.name(colorSpace);
        if (name != null) {
            return switch (name) {
                case "DeviceGray", "G", "CalGray" -> 1;
                case "DeviceRGB", "RGB", "CalRGB" -> 3;
                default -> null;
            };
        }
        PdfArray array = file.array(colorSpace);
        if (array != null && array.items().size() >= 2 && "ICCBased".equals(file.name(array.items().get(0)))) {
            PdfStreamValue profile = file.stream(array.items().get(1));
            Double n = profile != null ? file.number(profile.dictionary().get("N")) : null;
            if (n != null && (n == 1 || n == 3)) {
                return (int) (double) n;
            }
        }
        return null;
    }
}
