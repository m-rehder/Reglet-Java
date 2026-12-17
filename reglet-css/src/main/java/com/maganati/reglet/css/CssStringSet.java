package com.maganati.reglet.css;

/** A {@code string-set} assignment (CSS GCPM 1.1): the string's name, its value and its place in document order. */
record CssStringSet(String name, String value, int order) {}
