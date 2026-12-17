package com.maganati.reglet.pdf.internal;

import com.maganati.reglet.DocumentValidationException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Recursive PDF object parser with two-token lookahead for {@code N G R} references. */
public final class PdfObjectParser {
    /**
     * Maximum nesting of arrays and dictionaries. Real files stay far below it; a hostile file with millions of
     * {@code [} would otherwise overflow the stack.
     */
    public static final int MAX_NESTING_DEPTH = 256;

    private final PdfLexer lexer;
    private final List<PdfToken> lookahead = new ArrayList<>();
    private int depth;

    public PdfObjectParser(PdfLexer lexer) {
        this.lexer = lexer;
    }

    public int position() {
        return lexer.position();
    }

    public void resetTo(int position) {
        lookahead.clear();
        lexer.reset(position);
    }

    public PdfValue parseValue() {
        if (depth >= MAX_NESTING_DEPTH) {
            throw new DocumentValidationException("PDF arrays or dictionaries are nested deeper than " + MAX_NESTING_DEPTH + " levels.");
        }
        depth++;
        try {
            return parseValueCore();
        } finally {
            depth--;
        }
    }

    private PdfValue parseValueCore() {
        PdfToken token = peek(0);
        switch (token.kind()) {
            case INTEGER: {
                if (peek(1).kind() == PdfTokenKind.INTEGER && peek(2).kind() == PdfTokenKind.KEYWORD && "R".equals(peek(2).text())) {
                    if (token.integer() < 0 || token.integer() > Integer.MAX_VALUE) {
                        throw new DocumentValidationException("Invalid PDF object number " + token.integer() + ".");
                    }
                    advance();
                    advance();
                    advance();
                    return new PdfReference((int) token.integer());
                }
                advance();
                return new PdfInteger(token.integer());
            }
            case REAL:
                advance();
                return new PdfReal(token.real());
            case STRING:
                advance();
                return new PdfString(token.bytes());
            case NAME:
                advance();
                return new PdfName(token.text());
            case ARRAY_OPEN: {
                advance();
                List<PdfValue> items = new ArrayList<>();
                while (peek(0).kind() != PdfTokenKind.ARRAY_CLOSE) {
                    if (peek(0).kind() == PdfTokenKind.END_OF_FILE) {
                        throw new DocumentValidationException("PDF array is not closed.");
                    }
                    items.add(parseValue());
                }
                advance();
                return new PdfArray(items);
            }
            case DICTIONARY_OPEN: {
                advance();
                Map<String, PdfValue> entries = new LinkedHashMap<>();
                while (peek(0).kind() != PdfTokenKind.DICTIONARY_CLOSE) {
                    if (peek(0).kind() == PdfTokenKind.END_OF_FILE) {
                        throw new DocumentValidationException("PDF dictionary is not closed.");
                    }
                    if (!(parseValue() instanceof PdfName key)) {
                        throw new DocumentValidationException("PDF dictionary key must be a name.");
                    }
                    entries.put(key.name(), parseValue());
                }
                advance();
                return new PdfDictionary(entries);
            }
            case KEYWORD:
                if ("true".equals(token.text())) {
                    advance();
                    return new PdfBoolean(true);
                }
                if ("false".equals(token.text())) {
                    advance();
                    return new PdfBoolean(false);
                }
                if ("null".equals(token.text())) {
                    advance();
                    return PdfValue.NULL;
                }
                break;
            default:
                break;
        }
        throw new DocumentValidationException("Unexpected PDF token '" + (token.text() != null ? token.text() : kindName(token.kind())) + "'.");
    }

    /** The C# enum name ({@code ArrayClose}) for the error text. */
    private static String kindName(PdfTokenKind kind) {
        StringBuilder name = new StringBuilder();
        for (String part : kind.name().split("_")) {
            name.append(part.charAt(0)).append(part.substring(1).toLowerCase(java.util.Locale.ROOT));
        }
        return name.toString();
    }

    public PdfToken peek(int index) {
        while (lookahead.size() <= index) {
            lookahead.add(lexer.next());
        }
        return lookahead.get(index);
    }

    public PdfToken advance() {
        PdfToken token = peek(0);
        lookahead.remove(0);
        return token;
    }
}
