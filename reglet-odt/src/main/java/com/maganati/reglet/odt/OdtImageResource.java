package com.maganati.reglet.odt;

/** An embedded image in the ODT package; the style name may be renamed to avoid a source style. */
final class OdtImageResource {
    private final String partName;
    private final String mediaType;
    String styleName;

    OdtImageResource(String partName, String mediaType) {
        this.partName = partName;
        this.mediaType = mediaType;
        this.styleName = "PDImage_" + partName.substring(partName.lastIndexOf('/') + 1).replace('.', '_');
    }

    String partName() {
        return partName;
    }

    String mediaType() {
        return mediaType;
    }
}
