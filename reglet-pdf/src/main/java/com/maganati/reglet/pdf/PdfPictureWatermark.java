package com.maganati.reglet.pdf;

import com.maganati.reglet.Length;

/** The embedded image of a picture watermark (OF-B09): resource name, natural size in points and requested size. */
record PdfPictureWatermark(String resourceName, double naturalWidth, double naturalHeight, Length width, Length height, double offsetX, double offsetY) {}
