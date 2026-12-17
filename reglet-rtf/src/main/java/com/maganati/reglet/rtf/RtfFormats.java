package com.maganati.reglet.rtf;

import com.maganati.reglet.BorderStyle;
import com.maganati.reglet.LineNumberRestart;
import com.maganati.reglet.ListNumberFormat;
import com.maganati.reglet.SectionStartType;
import com.maganati.reglet.TabStop;
import com.maganati.reglet.TextAlignment;
import com.maganati.reglet.TextBaseline;
import com.maganati.reglet.TextEffects;
import com.maganati.reglet.TextStrikethrough;
import com.maganati.reglet.TextUnderlineStyle;
import java.util.List;
import java.util.Objects;

/** The formatting states of the RTF reader. They are copied before a change, so a state may be shared. */
final class RtfFormats {
    private RtfFormats() {}

    record Border(BorderStyle style, int width, int color) {
        static final Border EMPTY = new Border(BorderStyle.NONE, 0, 0);

        static boolean isDrawn(Border border) {
            return border != null && border.style() != BorderStyle.NONE;
        }
    }

    /** Character formatting as RTF states it: sizes in half points, colours and fonts by number. */
    static final class CharFormat implements Cloneable {
        static final CharFormat PLAIN = new CharFormat();

        int font = -1;
        int size;
        boolean bold;
        boolean italic;
        TextUnderlineStyle underline = TextUnderlineStyle.NONE;
        int underlineColor;
        TextStrikethrough strike = TextStrikethrough.NONE;
        TextBaseline baseline = TextBaseline.NORMAL;
        boolean caps;
        boolean smallCaps;
        boolean hidden;
        TextEffects effects = TextEffects.NONE;
        int color;
        int background;
        int highlight;
        int spacing;
        int scale;
        int position;
        int kerning;
        Border border;
        boolean revised;
        boolean deleted;
        int revisionAuthor;
        long revisionDate;
        int deletionAuthor;
        long deletionDate;

        CharFormat copy() {
            try {
                return (CharFormat) clone();
            } catch (CloneNotSupportedException exception) {
                throw new AssertionError(exception);
            }
        }

        boolean sameAs(CharFormat other) {
            return this == other || (font == other.font && size == other.size && bold == other.bold && italic == other.italic && underline == other.underline
                    && underlineColor == other.underlineColor && strike == other.strike && baseline == other.baseline && caps == other.caps && smallCaps == other.smallCaps
                    && hidden == other.hidden && effects.equals(other.effects) && color == other.color && background == other.background && highlight == other.highlight
                    && spacing == other.spacing && scale == other.scale && position == other.position && kerning == other.kerning && Objects.equals(border, other.border)
                    && revised == other.revised && deleted == other.deleted && revisionAuthor == other.revisionAuthor && revisionDate == other.revisionDate
                    && deletionAuthor == other.deletionAuthor && deletionDate == other.deletionDate);
        }
    }

    /** Paragraph formatting as RTF states it, in twips. */
    static final class ParaFormat implements Cloneable {
        static final ParaFormat EMPTY = new ParaFormat();

        TextAlignment alignment = TextAlignment.LEFT;
        int left;
        int right;
        int first;
        int before;
        int after;
        int line;
        boolean lineMultiple;
        boolean keepNext;
        boolean keep;
        boolean pageBreakBefore;
        Boolean widows;
        List<TabStop> tabs;
        Border top;
        Border leftBorder;
        Border bottom;
        Border rightBorder;
        int background;
        boolean inTable;
        int depth;
        int list;
        int level;
        int outline;
        int style;
        boolean rightToLeft;

        ParaFormat copy() {
            try {
                return (ParaFormat) clone();
            } catch (CloneNotSupportedException exception) {
                throw new AssertionError(exception);
            }
        }
    }

    /** The page RTF assumes when the file names none: Letter with Word's margins. */
    static final class PageSetup implements Cloneable {
        int width = 12240;
        int height = 15840;
        int left = 1800;
        int right = 1800;
        int top = 1440;
        int bottom = 1440;
        boolean landscape;
        SectionStartType start = SectionStartType.NEXT_PAGE;
        int headerDistance;
        int footerDistance;
        boolean pageRestart;
        int pageStart;
        ListNumberFormat pageFormat;
        int columns;
        int lineCountBy;
        int lineDistance;
        int lineStart;
        LineNumberRestart lineRestart = LineNumberRestart.NEW_PAGE;
        boolean titlePage;

        PageSetup copy() {
            try {
                return (PageSetup) clone();
            } catch (CloneNotSupportedException exception) {
                throw new AssertionError(exception);
            }
        }
    }

    /** The older lists ({@code \pn}) of Word 6 and WordPad. */
    static final class OldList {
        boolean active;
        boolean bullet;
        boolean continues;
        int level;
        ListNumberFormat format = ListNumberFormat.DECIMAL;
        int start;
    }
}
