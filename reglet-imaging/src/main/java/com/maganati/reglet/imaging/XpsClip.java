package com.maganati.reglet.imaging;

/** A clip of the XPS page: its geometry in device units, inside the clips before it. */
record XpsClip(XpsClip parent, String data, int depth) {}
