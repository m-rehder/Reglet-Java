package com.maganati.reglet.imaging;

import com.maganati.reglet.WriteWarning;
import java.util.List;

/**
 * Pages of a document drawn as PNG images, with what the PDF writer reported while laying them out.
 *
 * @param pages the pages drawn, in order
 * @param warnings the PDF writer's warnings (content it could not lay out); each page lists what its image left out
 */
public record DocumentPageImages(List<PdfPageImage> pages, List<WriteWarning> warnings) {}
