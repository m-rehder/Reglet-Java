package com.maganati.reglet.pdf;

record PdfToken(PdfTokenKind kind, long integer, double real, byte[] bytes, String text, int end) {}
