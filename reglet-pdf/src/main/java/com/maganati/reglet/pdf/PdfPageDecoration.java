package com.maganati.reglet.pdf;

import com.maganati.reglet.PageTemplate;
import com.maganati.reglet.internal.UnsupportedFeatureHandler;

/** Page-wide design elements from the page template (phase S, S04) and the reporter for unsupported content. */
record PdfPageDecoration(PageTemplate template, String watermarkExtGState, String pictureWatermarkExtGState, PdfPictureWatermark pictureWatermark,
        UnsupportedFeatureHandler handler) {}
