package com.maganati.reglet.odt;

import com.maganati.reglet.Block;
import com.maganati.reglet.DrawingShape;
import com.maganati.reglet.Footnote;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.Heading;
import com.maganati.reglet.Hyperlink;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.Inline;
import com.maganati.reglet.InlineImage;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.ResourceLimits;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.internal.Cancellation;
import com.maganati.reglet.internal.ImageGuard;
import com.maganati.reglet.internal.PlacedShape;
import com.maganati.reglet.internal.ShapeGroup;
import com.maganati.reglet.internal.ZipReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Registers images under {@code Pictures/} and declares them in the manifest. */
final class OdtImageResources {
    private OdtImageResources() {}

    /** File extension and media type of an image (SVG is supported natively by ODT). */
    record Media(String extension, String mediaType) {}

    static Map<ImageBlock, OdtImageResource> register(OdtPackageWriter packageWriter, PortableDocument document, ResourceLimits limits,
            Set<Block> sourceWrittenBlocks) {
        Map<ImageBlock, OdtImageResource> resources = new LinkedHashMap<>();
        // AF12: a preserved drawing references its source picture part by name. Generated images must not reuse such
        // a name, or the drawing would show another image.
        Set<String> reserved = sourceParts(document);
        int index = 0;
        for (ImageBlock image : enumerateImages(document)) {
            Cancellation.check();
            if (sourceWrittenBlocks.contains(image) || resources.containsKey(image)) {
                continue;
            }

            ImageGuard.check(image, limits);
            Media media = media(image.mediaType());
            String partName;
            do {
                index++;
                partName = "Pictures/image" + index + "." + media.extension();
            } while (reserved.contains(partName) || packageWriter.hasPart(partName));

            packageWriter.addBinaryPart(partName, media.mediaType(), image.rawData());
            resources.put(image, new OdtImageResource(partName, media.mediaType()));
        }
        return resources;
    }

    /** The entry names of the source package (a generated picture must avoid them). */
    private static Set<String> sourceParts(PortableDocument document) {
        Set<String> names = new HashSet<>();
        byte[] bytes = document.sourcePackage();
        if (bytes == null || bytes.length == 0) {
            return names;
        }
        try {
            for (ZipReader.Entry entry : new ZipReader(bytes).entries()) {
                names.add(entry.fullName());
            }
        } catch (IOException e) {
            // A damaged source package cannot be preserved anyway; generated names may collide.
        }
        return names;
    }

    static Media media(ImageMediaType type) {
        return switch (type) {
            case SVG -> new Media("svg", OdtNamespaces.SVG_CONTENT_TYPE);
            case PNG -> new Media("png", OdtNamespaces.PNG_CONTENT_TYPE);
            default -> new Media("jpeg", OdtNamespaces.JPEG_CONTENT_TYPE);
        };
    }

    static List<ImageBlock> enumerateImages(PortableDocument document) {
        List<ImageBlock> result = new ArrayList<>();
        for (Section section : document.sections()) {
            List<Block> blocks = new ArrayList<>(section.blocks());
            for (HeaderFooter band : OdtBands.of(section)) {
                blocks.addAll(band.blocks());
            }
            collect(blocks, result);
        }
        return result;
    }

    static List<ImageBlock> enumerateImages(List<? extends Block> blocks) {
        List<ImageBlock> result = new ArrayList<>();
        collect(blocks, result);
        return result;
    }

    private static void collect(List<? extends Block> blocks, List<ImageBlock> result) {
        for (Block block : blocks) {
            if (block instanceof ImageBlock image) {
                result.add(image);
            } else if (block instanceof Paragraph paragraph) {
                result.addAll(InlineImage.in(paragraph.inlines()));
                collectNotes(paragraph.inlines(), result);
            } else if (block instanceof Heading heading) {
                result.addAll(InlineImage.in(heading.inlines()));
                collectNotes(heading.inlines(), result);
            } else if (block instanceof ListBlock list) {
                for (ListItem item : list.items()) {
                    collect(item.blocks(), result);
                }
            } else if (block instanceof DrawingShape shape && shape.content() != null) {
                collect(shape.content(), result);
            } else if (block instanceof ShapeGroup group) {
                collect(group.shapes().stream().map(PlacedShape::shape).toList(), result);
            } else if (block instanceof TableBlock table) {
                for (TableRow row : table.rows()) {
                    for (TableCell cell : row.cells()) {
                        collect(cell.blocks(), result);
                    }
                }
            }
        }
    }

    private static void collectNotes(List<Inline> inlines, List<ImageBlock> result) {
        for (Inline inline : inlines) {
            if (inline instanceof Footnote note) {
                collect(note.blocks(), result);
            } else if (inline instanceof Hyperlink link) {
                collectNotes(link.inlines(), result);
            }
        }
    }
}
