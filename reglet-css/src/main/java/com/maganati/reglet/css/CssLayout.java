package com.maganati.reglet.css;

import com.maganati.reglet.Color;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.ResourceLimits;
import com.maganati.reglet.TextUnderlineStyle;
import com.maganati.reglet.internal.Cancellation;
import com.maganati.reglet.internal.NetChar;
import com.maganati.reglet.internal.NetMath;
import com.maganati.reglet.pdf.internal.FontMeasure;
import com.maganati.reglet.pdf.internal.PageDrawing;
import com.maganati.reglet.pdf.internal.PdfTag;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.IntSupplier;

/**
 * The block layout (CSS 2.1, 8, 9, 10, 13.3 and Appendix E): boxes stacked in one flow whose y runs through the pages, each page
 * holding the height of its page area. Margins collapse (siblings, parent and first or last child, empty boxes); a margin that
 * reaches over a page break is cut there; forced breaks, {@code break-inside: avoid}, orphans and widows move content to the
 * next page. Backgrounds and borders are drawn on every page a box covers, its top border on the first and its bottom border on
 * the last.
 *
 * <p>Each block formatting context keeps the floats placed in it; lines beside them are broken one by one to the width left
 * free, boxes that make their own context stand beside them, and {@code clear} moves below them. Floats and inline-blocks are
 * measured before they are placed (kept per box and width, so nested ones are measured once) and laid out once where they stand.
 *
 * <p>A relatively positioned box is laid out in the flow and its drawings moved on their page; absolute boxes are taken out of
 * the flow and laid out once their containing block (the nearest positioned ancestor, else the first page) is closed; fixed
 * boxes are laid out against the page area and drawn on every page. Every positioned box is a stacking context (shortcut: also
 * with {@code z-index: auto}), painted by {@code z-index} and tree order; {@code overflow} other than visible clips its content.
 * Offsets and clips are kept per stacking context and clip and applied to each drawing once, when the page is painted.
 *
 * <p>Tables, flex containers and grids are laid out by {@link CssTableLayout}, {@link CssFlexLayout} and {@link CssGridLayout}.
 */
final class CssLayout {
    static final double EPSILON = 1e-6;

    // Drawings of fixed boxes copied to the other pages, at most (a document of many pages and fixed boxes is bounded).
    private static final int MAX_FIXED_COPIES = 200_000;

    /** The paper and margins of the page at an index with a name (null for none). */
    @FunctionalInterface
    interface PageBoxes {
        CssPageBox at(int page, String name);
    }

    /** A laid out page: where it starts in the flow, and its paper. */
    private record Page(double start, CssPageBox box) {
        double end() {
            return start + box.areaHeight();
        }
    }

    /** The flow's area from a page on: its left edge and width (one entry per part of a split tree). */
    record Flow(int page, double left, double width) {}

    /** A box that started a page of another name, with the name and the area width of that page. */
    record NameChange(CssBlock box, String name, double width) {}

    /** A named place: the destination of an id ({@code set} null) or a string-set assignment (CSS GCPM 1.1), at a y on the paper. */
    record Place(int page, String name, double y, CssStringSet set) {}

    /** The drawings of the backgrounds and borders of a box. */
    record Background(int layer, int stack, int clip, List<CssOperation> operations) {}

    /** The name of the page a run of pages starts on. */
    private record PageName(int page, String name) {}

    /** A list marker that waits for a line, and the content edge it stands beside. */
    record Marker(CssMarker marker, double x) {}

    /** The markers waiting for the next line. */
    record Markers(List<Marker> outside, CssMarker inside) {}

    /** The size of an inline-block, and how far its baseline lies below its top margin edge. */
    record InlineBlockSize(double width, double height, double ascent) {}

    /** The height of content, with the baselines of its first and last line from its top (null without a line). */
    record Measured(double height, Double first, Double last) {}

    private record MeasureKey(CssBlock box, double width) {}

    /** A rectangle in flow coordinates: the padding box of a block or table, or a containing block. */
    record Area(double left, double top, double width, double bottom) {}

    /** A box whose top border edge is placed once the margins above it are resolved. */
    private static final class Frame {
        Double top;
    }

    /** The used horizontal sizes of a box, and a picture's height. */
    private record Horizontal(double marginLeft, double contentWidth, double imageHeight) {}

    /** A stacking context: the one it stands in, its {@code z-index}, and its offset; its index is the order of its box in the tree. */
    private static final class StackContext {
        final int parent;
        final int z;
        double dx;
        double dy;

        StackContext(int parent, Integer z) {
            this.parent = parent;
            this.z = z == null ? 0 : z;
        }
    }

    /** A clip: the one it stands in, the stacking context of its box (whose offset it follows) and its padding box in flow coordinates. */
    private static final class ClipArea {
        final int parent;
        final int stack;
        Area box = new Area(0, 0, 0, 0);

        ClipArea(int parent, int stack) {
            this.parent = parent;
            this.stack = stack;
        }
    }

    /** A box waiting for its containing block, with its static position and reserved stacking context. */
    private record Pending(CssBlock box, double x, double y, int stack) {}

    /** A containing block for absolute boxes and the boxes waiting for it. */
    private static final class Container {
        /** The clip inside the box (its own, with {@code overflow} other than visible): its absolute boxes are clipped by it. */
        int clip;
        private final Map<CssBlock, Integer> index = new HashMap<>();
        final List<Pending> pending = new ArrayList<>();

        /** Adds a box, or moves it when it is met again (a cell laid out anew). */
        void add(CssBlock box, double x, double y, IntSupplier stack) {
            var at = index.get(box);
            if (at != null) {
                pending.set(at, new Pending(box, x, y, pending.get(at).stack));
                return;
            }

            index.put(box, pending.size());
            pending.add(new Pending(box, x, y, stack.getAsInt()));
        }

        void truncate(int count) {
            for (var i = pending.size() - 1; i >= count; i--) {
                index.remove(pending.remove(i).box);
            }
        }
    }

    private final CssFonts fonts;
    final CssInlineLayout inline;
    final CssTableSizing sizing;
    private final CssTableLayout tables;
    private final CssFlexLayout flex;
    private final PageBoxes pageBoxes;
    private final Consumer<String> warn;

    // The pages laid out so far. Only added, or the last one replaced when a named box starts it (the pages after it are then
    // dropped and come again with the new name).
    private final List<Page> pages = new ArrayList<>();

    // CSS 2.1 Appendix E without positioned boxes: the page background, then the backgrounds and borders of all blocks in tree
    // order (each group filled once its box's height is known), then those of floats and inline-blocks and what is inside them
    // (layer 1), then the content (text, images, markers).
    private final List<CssOperation> canvas = new ArrayList<>();
    final List<Background> backgrounds = new ArrayList<>();
    final List<CssOperation> content = new ArrayList<>();
    final List<Place> places = new ArrayList<>();
    private final List<Flow> flows = new ArrayList<>();

    /** The boxes that started a page of another name, in layout order. */
    final List<NameChange> nameChanges = new ArrayList<>();

    private final List<Frame> waiting = new ArrayList<>();

    /** The flow position. */
    double y;
    private double positive;
    private double negative;
    boolean breakPending;
    private final List<Marker> markers = new ArrayList<>();
    private CssMarker insideMarker;
    private int lastPage;

    /** Inside a table cell: forced page breaks do not apply (CSS 2.1, 13.3.1 allows breaks between rows only). */
    int cellDepth;

    // How many of those levels are flex items in the flow: in them forced page breaks do apply.
    private int flexItemDepth;

    /** The floats of the current block formatting context. */
    CssFloats floats = new CssFloats();

    // 0 for blocks in the flow, 1 while a float or inline-block is laid out (their backgrounds paint above the flow's).
    private int layer;

    /** Inside a measurement: floats are placed by their measured size and inline-blocks are not drawn. */
    int measuring;
    private final Map<MeasureKey, Measured> measured = new HashMap<>();

    /** The baselines of the first and last line drawn, for the baseline of an inline-block (CSS 2.1, 10.8.1). */
    Double firstBaseline;
    Double lastBaseline;

    private final List<StackContext> stacks = new ArrayList<>(List.of(new StackContext(-1, 0)));
    private final List<ClipArea> clips = new ArrayList<>(List.of(new ClipArea(-1, 0)));
    private final List<Container> containers = new ArrayList<>();
    private final Container fixed = new Container();
    private int stack;
    private int clip;

    /** Inside a repeated table header: its absolute boxes are not noted again. */
    int repeating;
    private double pageLeft;
    private double pageWidth;

    /** The padding box of the block or table laid out last, for the absolute boxes it holds. */
    Area paddingBox = new Area(0, 0, 0, 0);

    // The name of the page each named run of pages starts on (CSS Paged Media 7.1), in page order.
    private final List<PageName> pageNames = new ArrayList<>();

    // The page name of the box being laid out (its own or its ancestor's), and that of the pages being filled.
    private String pageName;
    private String flowName;

    CssLayout(CssFonts fonts, PageBoxes pageBoxes, Consumer<String> warn) {
        this.fonts = fonts;
        this.pageBoxes = pageBoxes;
        this.warn = warn;
        pages.add(new Page(0, pageBoxes.at(0, null)));
        inline = new CssInlineLayout(fonts, this);
        sizing = new CssTableSizing(inline);
        tables = new CssTableLayout(this);
        flex = new CssFlexLayout(this);
    }

    /** The drawings in painting order, without those clipped away on pages the document does not have. */
    List<CssOperation> operations() {
        var all = new ArrayList<>(canvas);
        all.addAll(painted());
        all.removeIf(operation -> operation.page() > lastPage);
        return all;
    }

    /** The destinations of ids, in layout order. */
    List<Place> bookmarks() {
        return places.stream().filter(place -> place.set == null).map(place -> new Place(Math.min(place.page, lastPage), place.name, place.y, null)).toList();
    }

    /** The string-set assignments with their page and y on the paper. */
    List<CssMarginBoxes.PlacedString> strings() {
        return places.stream().filter(place -> place.set != null).map(place -> new CssMarginBoxes.PlacedString(Math.min(place.page, lastPage), place.y, place.set)).toList();
    }

    /** The paper and margins of a laid out page. */
    CssPageBox pageBox(int page) {
        return pageAt(page).box;
    }

    int pageCount() {
        return lastPage + 1;
    }

    /** Where the flow ended: the height of what was laid out. */
    double height() {
        return y;
    }

    /** What a layout pass changes, to go back to and lay out again (a box or row moved to the next page). */
    record Snapshot(int backgrounds, int content, int places, int lastPage, Markers markers, int floats, Container container, int pending, int fixed, int pageNames,
        PageName lastName, String flowName, int currentPage, Page current, int nameChanges) {}

    Snapshot save() {
        var container = containers.isEmpty() ? null : containers.get(containers.size() - 1);
        var page = page(y);
        return new Snapshot(backgrounds.size(), content.size(), places.size(), lastPage, markers(), floats.boxes.size(),
            container, container == null ? 0 : container.pending.size(), fixed.pending.size(), pageNames.size(), pageNames.isEmpty() ? null : pageNames.get(pageNames.size() - 1), flowName,
            page, pageAt(page), nameChanges.size());
    }

    void restore(Snapshot snapshot) {
        truncate(backgrounds, snapshot.backgrounds);
        truncate(content, snapshot.content);
        truncate(places, snapshot.places);
        lastPage = snapshot.lastPage;
        setMarkers(snapshot.markers);
        positive = 0;
        negative = 0;
        floats.truncate(snapshot.floats);
        if (snapshot.container != null) {
            snapshot.container.truncate(snapshot.pending);
        }

        fixed.truncate(snapshot.fixed);

        // Names are only added, or the last one replaced on the same page.
        truncate(pageNames, snapshot.pageNames);
        if (snapshot.pageNames > 0) {
            pageNames.set(pageNames.size() - 1, snapshot.lastName);
        }

        flowName = snapshot.flowName;
        truncate(nameChanges, snapshot.nameChanges);

        // Only the page being filled can have been named since; the pages after it come again with the restored name.
        if (snapshot.currentPage < pages.size()) {
            truncate(pages, snapshot.currentPage + 1);
            pages.set(snapshot.currentPage, snapshot.current);
        }
    }

    static void truncate(List<?> list, int count) {
        list.subList(count, list.size()).clear();
    }

    Markers markers() {
        return new Markers(List.copyOf(markers), insideMarker);
    }

    void setMarkers(Markers value) {
        markers.clear();
        markers.addAll(value.outside);
        insideMarker = value.inside;
    }

    private void dropMarkers() {
        markers.clear();
        insideMarker = null;
    }

    /** Lays out the root box in a page area of width {@code width} starting at {@code left}. */
    void layout(CssBlock root, double left, double width) {
        layout(List.of(new CssSegments.Part(root, null)), left, width);
    }

    /**
     * Lays out the parts of a split box tree one after the other in one flow: the first in a page area of width {@code width}
     * starting at {@code left}, each other one on a new page of its name in the area of that page.
     */
    void layout(List<CssSegments.Part> parts, double left, double width) {
        pageLeft = left;
        pageWidth = width;
        flows.add(new Flow(0, left, width));
        var initial = pushContainer();
        for (var i = 0; i < parts.size(); i++) {
            if (i > 0) {
                // The page the part starts on, named as its first box names it.
                forcedBreak();
                skipDrawnPages();
                var page = page(y);
                var box = pageBoxes.at(page, parts.get(i).name());
                left = box.left();
                width = box.areaWidth();
                flows.add(new Flow(page, left, width));
            }

            block(parts.get(i).box(), left, width);
            resolve();
        }

        // The page holds the floats that reach below the content.
        y = Math.max(y, floats.bottom("both"));
        use(endPage(y));

        // Boxes positioned against the first page, then those fixed on every page.
        // shortcut: absolute boxes without a positioned ancestor take the first page's area also in a later part of a split tree,
        // off by the difference of the left margins there; a containing block per part when it matters.
        popContainer(initial, new Area(pageLeft, 0, pageWidth, pageHeight(0)));
        layoutFixed();
    }

    /** The left edge and width of the flow on a page. */
    Flow flow(int page) {
        var flow = flows.get(0);
        for (var next : flows) {
            flow = next.page <= page ? next : flow;
        }

        return flow;
    }

    /** Moves a page start past the pages already drawn on (a float or absolute box reaching onto them). */
    private void skipDrawnPages() {
        while (y > EPSILON && page(y) <= lastPage) {
            y = nextPageStart(y);
        }
    }

    /** The name of each page (lower case), null for an unnamed one. */
    String[] pageNames() {
        var names = new String[pageCount()];
        var next = 0;
        String name = null;
        for (var page = 0; page < names.length; page++) {
            while (next < pageNames.size() && pageNames.get(next).page <= page) {
                name = pageNames.get(next++).name;
            }

            names[page] = name;
        }

        return names;
    }

    /**
     * The page name a box starts with (css-page-3, 7.1): its own, else that of its first child in the flow (a top caption of a
     * table), so a wrapper with padding around a named first child does not stay behind on the page before.
     */
    static String startName(CssBlock box) {
        for (var current = box; current != null;) {
            if (current.style.page != null) {
                return current.style.page;
            }

            current = current.table != null ? current.table.captions.stream().filter(caption -> !caption.style.captionBottom).findFirst().orElse(null)
                : current.inlines == null ? current.children.stream().filter(child -> !child.style.outOfFlow() && child.style.floating.equals("none")).findFirst().orElse(null)
                : null;
        }

        return null;
    }

    /**
     * A box in the flow whose page name differs from that of the pages being filled starts a page of that name: {@code name} is
     * the one the box starts with, {@code own} that of the box itself, which the boxes in it take unless they have their own.
     */
    private void namePage(CssBlock box, String name, String own) {
        pageName = own;
        if (Objects.equals(name, flowName)) {
            return;
        }

        // A float or absolute box from before may already reach onto the next page: the named page starts after it.
        forcedBreak();
        skipDrawnPages();
        flowName = name;
        var page = page(y);
        var paper = pageBoxes.at(page, name);
        nameChanges.add(new NameChange(box, name, paper.areaWidth()));
        if (!pageNames.isEmpty() && pageNames.get(pageNames.size() - 1).page >= page) {
            pageNames.remove(pageNames.size() - 1);
        }

        pageNames.add(new PageName(page, name));

        // The page takes the paper of its name; the pages after it, looked at ahead, come again.
        ensurePage(page);
        if (page < pages.size()) {
            truncate(pages, page + 1);
            pages.set(page, new Page(pages.get(page).start, paper));
        }
    }

    void anchor(CssBlock box, double top) {
        anchor(box, top, atPageStart(top));
    }

    /**
     * The named destination of a box with an id and its string-set assignments, where the box starts. An assignment of a box that
     * starts its page stands at the top of the page area; those of a repeated table header are not taken again.
     */
    void anchor(CssBlock box, double top, boolean startsPage) {
        var named = box.id != null && !box.id.isEmpty();
        if (!named && box.strings == null) {
            return;
        }

        var page = page(top);
        use(page);
        if (named) {
            places.add(new Place(page, box.id, paperY(top, page), null));
        }

        if (repeating == 0 && box.strings != null) {
            for (var set : box.strings) {
                places.add(new Place(page, set.name(), startsPage ? pageBox(page).top() : paperY(top, page), set));
            }
        }
    }

    /**
     * Lays out the pages before a page (with the name of the pages being filled) when they are not yet. Beyond the page limit no
     * page is kept: those after it repeat the last one, and placing anything there fails ({@link #use}).
     */
    private void ensurePage(int page) {
        while (pages.size() <= page && pages.size() <= ResourceLimits.DEFAULT.maxPages()) {
            pages.add(new Page(pages.get(pages.size() - 1).end(), pageBoxes.at(pages.size(), flowName)));
        }
    }

    private Page pageAt(int page) {
        ensurePage(page);
        if (page < pages.size()) {
            return pages.get(page);
        }

        var last = pages.get(pages.size() - 1);
        return new Page(last.start + (page - pages.size() + 1) * last.box.areaHeight(), last.box);
    }

    double pageStart(int page) {
        return pageAt(page).start;
    }

    double pageHeight(int page) {
        return pageAt(page).box.areaHeight();
    }

    /** The height of the page area the flow position is on. */
    double currentPageHeight() {
        return pageHeight(page(y));
    }

    /** The page a flow position is on: the last one starting at or before it. */
    int page(double at) {
        if (!(at + EPSILON >= 0)) {
            return 0;
        }

        while (pages.size() <= ResourceLimits.DEFAULT.maxPages() && pages.get(pages.size() - 1).end() <= at + EPSILON) {
            ensurePage(pages.size());
        }

        var last = pages.get(pages.size() - 1);
        if (last.end() <= at + EPSILON) {
            return pages.size() - 1 + (int) Math.min(Integer.MAX_VALUE / 2, Math.floor((at + EPSILON - last.start) / last.box.areaHeight()));
        }

        var low = 0;
        var high = pages.size() - 1;
        while (low < high) {
            var middle = (low + high + 1) / 2;
            if (pages.get(middle).start <= at + EPSILON) {
                low = middle;
            } else {
                high = middle - 1;
            }
        }

        return low;
    }

    /** The page an end position belongs to: one that falls on a page break ends the page before it. */
    int endPage(double at) {
        return page(at - 2 * EPSILON);
    }

    boolean atPageStart(double at) {
        return at - pageStart(page(at)) < EPSILON;
    }

    double nextPageStart(double at) {
        return pageStart(page(at) + 1);
    }

    /** Whether a height fits on the page after the one a flow position is on (where it moves to). */
    boolean fitsNextPage(double height, double at) {
        return height <= pageHeight(page(at) + 1);
    }

    /** Whether something of a height at a position crosses a page break it would not cross at the top of the next page. */
    boolean moves(double height, double at) {
        return fitsNextPage(height, at) && page(at) != endPage(at + height) && !atPageStart(at);
    }

    /** The height on the paper (from its top) of a flow position on its page. */
    private double paperY(double at, int page) {
        return pageBox(page).top() + (at - pageStart(page));
    }

    /** The PDF y (from the bottom of the paper) of a flow position on its page. */
    double pdfY(double at, int page) {
        return pageBox(page).height() - paperY(at, page);
    }

    void use(int page) {
        if (page > lastPage) {
            if (page >= ResourceLimits.DEFAULT.maxPages()) {
                throw new DocumentValidationException("The HTML document lays out to too many pages.", "html");
            }

            lastPage = page;
        }
    }

    /** A place for the background and borders of a box, filled once its height is known. */
    List<CssOperation> slot() {
        var slot = new ArrayList<CssOperation>();
        backgrounds.add(new Background(layer, stack, clip, slot));
        return slot;
    }

    private void draw(int page, Consumer<PageDrawing> draw) {
        use(page);

        // A repeated table header is a pagination artifact: its content is tagged once, where it first stands.
        content.add(new CssOperation(page, repeating > 0 ? CssOperation.artifact(draw) : draw, stack, clip));
    }

    void margin(double margin) {
        if (margin >= 0) {
            positive = Math.max(positive, margin);
        } else {
            negative = Math.min(negative, margin);
        }
    }

    /**
     * Places the collapsed margins: the boxes waiting for their top get it. A margin that reaches over a page break ends there, so
     * the content after it starts at the top of the next page.
     */
    void resolve() {
        placeFrames();
    }

    private List<Frame> placeFrames() {
        var before = y;
        var after = before + positive + negative;
        var start = pageStart(page(before));
        if (after < start) {
            after = start;
        } else if (page(after) > page(before) && !atPageStart(after)) {
            after = nextPageStart(before);
        }

        y = after;
        positive = 0;
        negative = 0;
        var placed = List.copyOf(waiting);
        waiting.clear();
        for (var frame : placed) {
            frame.top = y;
        }

        return placed;
    }

    boolean forcedBreaks() {
        return cellDepth == flexItemDepth;
    }

    /** Starts a new page, dropping the margins before the break. */
    private void forcedBreak() {
        breakPending = false;
        if (y <= EPSILON) {
            return;
        }

        if (!atPageStart(y)) {
            y = nextPageStart(y);
        }

        positive = 0;
        negative = 0;
    }

    private void flowBlock(CssBlock box, double containingLeft, double containingWidth) {
        Cancellation.check();
        var style = box.style;
        if (forcedBreaks() && (breakPending || flex.breaks(box).before())) {
            forcedBreak();
        }

        if (!style.clear.equals("none") && floats.bottom(style.clear) > y + EPSILON) {
            // Clearance: the box starts below the floats (shortcut: its top margin is taken into the clearance).
            resolve();
            y = Math.max(y, floats.bottom(style.clear));
        }

        Flow room = null;
        if ((box.table != null || box.image != null || style.ownContext()) && floats.bottom("both") > y + Math.max(0, positive) + EPSILON) {
            // A table, picture or box with its own context does not overlap floats: it stands beside them or below.
            resolve();
            room = new Flow(0, containingLeft, containingWidth);
            var beside = beside(needed(box, containingWidth), containingLeft, containingWidth);
            containingLeft = beside.from();
            containingWidth = beside.width();
        }

        if (box.table != null) {
            tables.table(box, containingLeft, containingWidth, room, false);
            return;
        }

        // Horizontal: CSS 2.1, 10.3.3, and 10.3.4 for a replaced element.
        var edges = CssEdges.of(style, containingWidth);
        var topEdge = edges.top();
        var bottomEdge = edges.bottom();
        var horizontal = horizontal(box, containingWidth, currentPageHeight() - style.border[0].used() - style.border[2].used()
            - style.padding[0].resolve(containingWidth) - style.padding[2].resolve(containingWidth),
            style.border[3].used() + style.border[1].used() + style.padding[3].resolve(containingWidth) + style.padding[1].resolve(containingWidth));
        var contentWidth = horizontal.contentWidth;
        var borderBoxLeft = containingLeft + horizontal.marginLeft;
        var contentLeft = borderBoxLeft + style.border[3].used() + style.padding[3].resolve(containingWidth);
        var borderBoxWidth = contentWidth + style.border[3].used() + style.border[1].used() + style.padding[3].resolve(containingWidth) + style.padding[1].resolve(containingWidth);

        // Vertical start: the top margin collapses with the margins before it unless a border or padding stands between.
        var flowBefore = y;
        margin(style.margin[0].resolve(containingWidth));
        var frame = new Frame();
        var hasTopEdge = style.border[0].used() > 0 || style.padding[0].resolve(containingWidth) > 0 || box.image != null || box.continued;
        if (box.image != null) {
            // A replaced box does not break: it moves to the next page whole.
            resolve();
            var total = topEdge + horizontal.imageHeight + style.padding[2].resolve(containingWidth) + style.border[2].used();
            if (moves(total, y)) {
                y = nextPageStart(y);
            }

            frame.top = y;
        } else if (style.avoidBreakInside || hasTopEdge) {
            // shortcut: a box that avoids breaks inside resolves its top margin first, so its first child's margin no longer
            // collapses through it.
            resolve();
            frame.top = y;
        } else {
            waiting.add(frame);
        }

        var start = save();

        // overflow other than visible clips what is inside to the padding box.
        var clips = !style.overflow.equals("visible") && box.image == null;
        var outerClip = clip;
        var pagesBefore = lastPage;
        List<CssOperation> slot;
        double bottom;
        while (true) {
            slot = slot();
            mark(box.marker, contentLeft);
            clip = clips ? newClip() : clip;
            if (clips && style.relative()) {
                containers.get(containers.size() - 1).clip = clip;
            }

            boxContent(box, contentLeft, contentWidth, horizontal.imageHeight, hasTopEdge ? topEdge : 0);
            bottom = close(box, frame, hasTopEdge, topEdge, bottomEdge, containingWidth);
            var top = frame.top;
            if (start == null || !style.avoidBreakInside || page(top) == endPage(bottom) || !fitsNextPage(bottom - top, top) || atPageStart(top)) {
                break;
            }

            // Laid out again, once, from the top of the next page.
            restore(start);
            start = null;
            y = nextPageStart(top);
            frame.top = y;
            clip = outerClip;
        }

        if (box.marker != null && (markers.removeIf(item -> item.marker == box.marker) | insideMarker == box.marker)) {
            // A list item without a line: its marker stands at its top.
            insideMarker = insideMarker == box.marker ? null : insideMarker;
            drawMarker(box.marker, contentLeft, frame.top + inline.strut(box.marker.style).top());
        }

        // Nothing but margins before it on its page: it starts the page (for string(name, start)).
        anchor(box, frame.top, atPageStart(flowBefore) || page(frame.top) > page(flowBefore));
        paddingBox = new Area(borderBoxLeft + style.border[3].used(), frame.top + style.border[0].used(), borderBoxWidth - style.border[3].used() - style.border[1].used(),
            bottom - style.border[2].used());
        if (clips) {
            this.clips.get(clip).box = paddingBox;
            clip = outerClip;
            dropClippedPages(pagesBefore, bottom);
        }

        paint(slot, style, borderBoxLeft, frame.top, borderBoxWidth, bottom);
        if (forcedBreaks() && (style.itemContainer() ? flex.breaks(box).after() : style.breakAfter == CssBreak.PAGE)) {
            breakPending = true;
        }
    }

    /**
     * A list item's marker waits for the first line inside the item: an outside marker beside it (the markers of items that start
     * with another item all stand at that line), an inside marker opening it.
     */
    private void mark(CssMarker marker, double contentLeft) {
        if (marker != null && marker.inside) {
            insideMarker = marker;
        } else if (marker != null) {
            markers.add(new Marker(marker, contentLeft));
        }
    }

    /** The used width, left margin and, for a replaced element, height of a box. */
    private static Horizontal horizontal(CssBlock box, double containingWidth, double pageHeight, double edges) {
        var style = box.style;
        var left = style.margin[3];
        var right = style.margin[1];
        var adjust = style.borderBox ? edges : 0;
        var max = style.maxWidth.isNone() ? Double.POSITIVE_INFINITY : style.maxWidth.resolve(containingWidth) - adjust;
        var min = style.minWidth.resolve(containingWidth) - adjust;
        var imageHeight = 0.0;
        double width;
        if (box.image != null) {
            var size = CssImageSize.resolve(box.image, style, containingWidth, pageHeight);
            width = Math.max(Math.min(size.width(), max), min);
            imageHeight = size.height();
        } else if (!style.width.isAuto()) {
            width = Math.max(Math.min(style.width.resolve(containingWidth) - adjust, max), min);
        } else {
            var marginLeft = left.resolve(containingWidth);
            var auto = containingWidth - marginLeft - right.resolve(containingWidth) - edges;
            width = Math.max(0, Math.max(Math.min(auto, max), min));
            if (!(width < auto && (left.isAuto() || right.isAuto()))) {
                return new Horizontal(marginLeft, width, 0);
            }
        }

        width = Math.max(0, width);
        return new Horizontal(autoMarginLeft(left, right, containingWidth - width - edges, containingWidth), width, imageHeight);
    }

    /** The left margin of a block in the room its width leaves. */
    static double autoMarginLeft(CssLength left, CssLength right, double free, double containingWidth) {
        return !left.isAuto() ? left.resolve(containingWidth) : Math.max(0, right.isAuto() ? free / 2 : free - right.resolve(containingWidth));
    }

    private void boxContent(CssBlock box, double contentLeft, double contentWidth, double imageHeight, double topEdge) {
        if (!box.style.ownContext()) {
            content(box, contentLeft, contentWidth, imageHeight, topEdge);
            return;
        }

        // overflow other than visible, or display: flow-root: a context of its own that holds its floats.
        var outer = floats;
        floats = new CssFloats();
        content(box, contentLeft, contentWidth, imageHeight, topEdge);
        resolve();
        y = Math.max(y, floats.bottom("both"));
        floats = outer;
    }

    private void content(CssBlock box, double contentLeft, double contentWidth, double imageHeight, double topEdge) {
        y += topEdge;
        if (box.image != null) {
            var page = page(y);
            drawImage(page, box.image, contentLeft, pdfY(y + imageHeight, page), contentWidth, imageHeight, box.tag);
            y += imageHeight;
        } else if (box.inlines != null) {
            lines(box, contentLeft, contentWidth);
        } else if (box.style.itemContainer()) {
            flex.items(box, contentLeft, contentWidth);
        } else {
            for (var child : box.children) {
                block(child, contentLeft, contentWidth);
            }
        }
    }

    /**
     * Ends a box: its height, padding and border at the bottom, and the margin that follows it. Returns the bottom of its border
     * box.
     */
    private double close(CssBlock box, Frame frame, boolean hasTopEdge, double topEdge, double bottomEdge, double containingWidth) {
        var style = box.style;

        // A replaced box is as high as its picture, which already took the CSS height into account.
        var sized = box.image == null;
        var adjust = style.borderBox ? topEdge + bottomEdge : 0;
        var height = sized && style.height.isPoints() ? (Double) (style.height.value() - adjust) : null;
        var minHeight = sized && style.minHeight.isPoints() ? style.minHeight.value() - adjust : 0;
        var maxHeight = sized && style.maxHeight.isPoints() ? style.maxHeight.value() - adjust : Double.POSITIVE_INFINITY;
        var hasBottomEdge = bottomEdge > 0 || (height != null && height > 0) || minHeight > 0;
        var empty = false;
        if (hasBottomEdge) {
            resolve();
        } else if (frame.top == null) {
            // An empty box: its margins collapse through it.
            waiting.remove(frame);
            frame.top = y + positive + negative;
            empty = true;
        }

        var contentTop = frame.top + (hasTopEdge ? topEdge : 0);
        var contentHeight = height != null ? Math.max(0, height) : Math.max(0, y - contentTop);
        contentHeight = Math.max(Math.min(contentHeight, maxHeight), minHeight);
        if (!empty && (hasBottomEdge || height != null || contentHeight < y - contentTop)) {
            y = contentTop + contentHeight + bottomEdge;
        }

        use(endPage(y));
        margin(style.margin[2].resolve(containingWidth));
        return y;
    }

    private void lines(CssBlock box, double contentLeft, double contentWidth) {
        if (CssInlineLayout.hasFloats(box) || floats.bottom("both") > y + Math.max(0, positive) + EPSILON) {
            floatLines(box, contentLeft, contentWidth);
            return;
        }

        var lines = inline.lines(box, contentWidth, insideMarker);
        if (lines.isEmpty()) {
            return;
        }

        insideMarker = null;
        var frames = placeFrames();
        var positions = positions(lines, box.style);
        if (positions[0] > y + EPSILON) {
            // The first line moved to the next page; the boxes that start with it move along.
            for (var frame : frames) {
                frame.top = positions[0];
            }
        }

        for (var i = 0; i < positions.length; i++) {
            var line = lines.get(i);
            var baseline = positions[i] + line.top;
            drawMarkers(baseline);
            drawLine(line, page(positions[i]), contentLeft, baseline);
        }

        y = positions[positions.length - 1] + lines.get(positions.length - 1).height();
    }

    /** The tops of the lines in the flow: a line that would cross a page break starts the next page, keeping orphans and widows. */
    private double[] positions(List<CssLine> lines, CssStyle style) {
        var count = lines.size();
        var positions = new double[count];
        var at = y;
        var firstOnPage = 0;
        var startedAtTop = atPageStart(at);
        var i = 0;
        while (i < count) {
            var height = lines.get(i).height();
            var moves = moves(height, at);

            // A line that starts a page exactly where the one before ended is a break as well.
            var falls = !moves && i > firstOnPage && atPageStart(at) && page(at) > page(positions[i - 1]);
            if (moves || falls) {
                var breakAt = i;
                if (firstOnPage == 0 && !startedAtTop && i < style.orphans) {
                    breakAt = 0;
                } else if (count - i < style.widows) {
                    var earlier = count - style.widows;
                    if (earlier > firstOnPage && (firstOnPage > 0 || startedAtTop || earlier >= style.orphans)) {
                        breakAt = earlier;
                    }
                }

                firstOnPage = breakAt;
                startedAtTop = true;
                if (breakAt < i || moves) {
                    at = nextPageStart(breakAt < i ? positions[breakAt] : at);
                    i = breakAt;
                    continue;
                }
            }

            positions[i] = at;
            at += height;
            i++;
        }

        return positions;
    }

    /** An inline element's stretch on a line. */
    private static final class SpanBox {
        final CssSpan span;
        double left;
        double right;

        /** The link element of this line's part of a link. */
        final PdfTag link;

        SpanBox(CssSpan span, double left, double right, PdfTag link) {
            this.span = span;
            this.left = left;
            this.right = right;
            this.link = link;
        }
    }

    private void drawLine(CssLine line, int page, double contentLeft, double baseline) {
        var x = contentLeft + line.left;
        for (var atom : line.atoms) {
            atom.x = x;
            x += atom.width + atom.extra;
        }

        var pdfBaseline = pdfY(baseline, page);
        var hidden = !line.atoms.isEmpty() && line.atoms.stream().allMatch(atom -> atom.style.hidden);

        // Backgrounds of inline elements behind the text, the outer element first.
        var spans = new ArrayList<SpanBox>();
        var known = new IdentityHashMap<CssSpan, SpanBox>();
        for (var atom : line.atoms) {
            var right = atom.x + atom.width + (atom.kind == CssAtom.Kind.SPACE ? atom.extra : 0);
            for (var span = atom.span; span != null; span = span.parent) {
                var box = known.get(span);
                if (box == null) {
                    // The link of its first atom here (a link split by a block has one in each).
                    var link = atom.tag;
                    while (link != null && !link.role().equals("Link")) {
                        link = link.parent();
                    }

                    box = new SpanBox(span, atom.x, right, link);
                    known.put(span, box);
                    spans.add(box);
                } else {
                    box.left = Math.min(box.left, atom.x);
                    box.right = Math.max(box.right, right);
                }
            }
        }

        // A trailing space does not stretch a background or link.
        var lastContent = line.lastContent(true);
        var contentRight = lastContent >= 0 ? line.atoms.get(lastContent).x + line.atoms.get(lastContent).width : x;
        spans.sort(Comparator.comparingInt(box -> box.span.depth));
        for (var box : spans) {
            var span = box.span;
            var left = box.left;
            var right = Math.min(box.right, contentRight);
            if (right <= left) {
                continue;
            }

            var size = span.style.fontSize;
            var background = span.style.background;
            if (background != null && !span.style.hidden) {
                var metrics = fonts.handle(span.style).metrics();
                var ascent = metrics.ascentEm() * size;
                var descent = metrics.descentEm() * size;
                var bottom = pdfBaseline + span.style.baselineShift - descent;
                draw(page, CssOperation.artifact(renderer -> renderer.fillRectangle(left, bottom, right - left, ascent + descent, background)));
            }

            if (span.link != null && (span.parent == null || !span.link.equals(span.parent.link))) {
                draw(page, renderer -> renderer.addLinkAnnotation(span.link, left, right, pdfBaseline, size, box.link));
            }
        }

        for (var atom : line.atoms) {
            switch (atom.kind) {
                case ANCHOR -> {
                    if (atom.set == null || repeating == 0) {
                        places.add(new Place(page, atom.text, pageBox(page).height() - pdfBaseline - line.top, atom.set));
                    }
                }
                case IMAGE -> {
                    if (!atom.style.hidden) {
                        drawImage(page, atom.image, atom.x, pdfBaseline + atom.style.baselineShift, atom.width, atom.imageHeight, atom.tag);
                    }
                }
                case BULLET -> {
                    if (!atom.style.hidden) {
                        drawBullet(page, atom.text, atom.style, atom.x, pdfBaseline);
                    }
                }
                case INLINE_BLOCK -> {
                    if (measuring == 0) {
                        // Its margin box rises from the baseline by the atom's height.
                        var edges = CssEdges.of(atom.box.style, atom.containing);
                        var width = Math.max(0, atom.width - edges.horizontal() - edges.margins());
                        layoutOwnBox(atom.box, atom.x, baseline - atom.top, width, atom.containing, edges, 1, null, false, 0);
                    }
                }
                default -> {}
            }
        }

        if (!hidden) {
            drawText(line, page, pdfBaseline);
        }

        firstBaseline = firstBaseline == null ? (Double) baseline : firstBaseline;
        lastBaseline = baseline;
    }

    private static boolean isText(CssAtom atom) {
        return atom.kind == CssAtom.Kind.WORD || atom.kind == CssAtom.Kind.SPACE;
    }

    /** The words and spaces of a line as runs of one style, with their decorations. */
    private void drawText(CssLine line, int page, double pdfBaseline) {
        var end = line.lastContent(true);
        var i = 0;
        while (i <= end) {
            var atom = line.atoms.get(i);
            if (!isText(atom) || atom.style.hidden) {
                i++;
                continue;
            }

            // A run: atoms of the same style up to a justified space or one widened by word-spacing, which ends it (drawn, so
            // extracted text keeps the space; the PDF's word spacing does not reach the two-byte codes of embedded fonts).
            var style = atom.style;
            var text = new StringBuilder(atom.text);
            var last = atom;
            for (i++; i <= end; i++) {
                var next = line.atoms.get(i);
                if (!isText(next) || next.style != style || next.tag != atom.tag || last.extra != 0 || (last.kind == CssAtom.Kind.SPACE && style.wordSpacing != 0)) {
                    break;
                }

                text.append(next.text);
                last = next;
            }

            var baseline = pdfBaseline + style.baselineShift;
            var content = text.toString();
            if (!NetChar.isNullOrWhiteSpace(content)) {
                write(page, style, content, atom.x, baseline, style.letterSpacing, atom.tag, atom.key);
            }

            decorate(page, style, atom.font, atom.x, last.x + last.width + (last.kind == CssAtom.Kind.SPACE ? last.extra : 0), baseline);
        }
    }

    private void write(int page, CssStyle style, String text, double x, double baseline, double spacing, PdfTag tag, long key) {
        // The measuring handle has no resource on the page: the page's own catalog draws.
        var font = fonts.canvasFont(style);
        var size = style.fontSize;
        var color = style.color;
        draw(page, tagged(tag, key, renderer -> renderer.writeLine(font, text, size, color, x, baseline, spacing)));
    }

    private void decorate(int page, CssStyle style, FontMeasure font, double left, double right, double baseline) {
        if (style.decorations == 0 || right <= left) {
            return;
        }

        var size = style.fontSize;
        rule(page, style, CssStyle.UNDERLINE, left, right, baseline - size * 0.1);
        rule(page, style, CssStyle.LINE_THROUGH, left, right, baseline + size * 0.3);
        rule(page, style, CssStyle.OVERLINE, left, right, baseline + font.metrics().ascentEm() * size);
    }

    private void rule(int page, CssStyle style, int decoration, double left, double right, double at) {
        if ((style.decorations & decoration) != 0) {
            var thickness = Math.max(style.fontSize * 0.05, 0.5);
            var color = style.color;
            draw(page, CssOperation.artifact(renderer -> renderer.drawRule(color, left, right, at, thickness, TextUnderlineStyle.SINGLE)));
        }
    }

    /** A picture: the content of its figure element, or an artifact without one (an empty {@code alt}). */
    private void drawImage(int page, CssImage image, double x, double bottom, double width, double height, PdfTag tag) {
        if (width <= 0 || height <= 0) {
            return;
        }

        draw(page, tagged(tag, tag == null ? 0 : tag.key(), renderer -> {
            if (image.type() == ImageMediaType.SVG) {
                renderer.drawSvg(image.data(), x, bottom, width, height, message -> warn.accept("HTML to PDF: " + message));
            } else {
                renderer.drawImage(new ImageBlock(image.data(), image.type()), width, height, x, bottom);
            }
        }));
    }

    /** The drawing of content: marked as its element's, or as an artifact without one. */
    private static Consumer<PageDrawing> tagged(PdfTag tag, long key, Consumer<PageDrawing> draw) {
        return tag == null ? CssOperation.artifact(draw) : page -> {
            page.beginTagged(tag, key);
            draw.accept(page);
            page.endTagged();
        };
    }

    private void drawMarkers(double baseline) {
        for (var marker : markers) {
            drawMarker(marker.marker, marker.x, baseline);
        }

        markers.clear();
    }

    /** An outside marker: a bullet left of the first line, or the marker text ending at the content edge. */
    private void drawMarker(CssMarker marker, double contentLeft, double baseline) {
        var style = marker.style;
        if (style.hidden) {
            return;
        }

        var page = endPage(baseline);
        var pdfBaseline = pdfY(baseline, page);
        var font = fonts.handle(style);
        var space = font.measure(" ", style.fontSize);
        if (CssMarkers.isBullet(marker.type)) {
            drawBullet(page, marker.type, style, contentLeft - space - style.fontSize * 0.55, pdfBaseline);
            return;
        }

        // The marker ends one space before the content; the space is drawn so extracted text keeps it.
        var text = CssMarkers.text(marker.type, marker.ordinal);
        write(page, style, text + " ", contentLeft - space - font.measure(text, style.fontSize), pdfBaseline, 0, marker.tag, marker.tag == null ? 0 : marker.tag.key());
    }

    private void drawBullet(int page, String type, CssStyle style, double left, double pdfBaseline) {
        var size = style.fontSize * 0.35;
        var bottom = pdfBaseline + style.fontSize * 0.3 - size / 2;
        var color = style.color;
        draw(page, CssOperation.artifact(renderer -> {
            switch (type) {
                case "square" -> renderer.fillRectangle(left, bottom, size, size, color);
                case "circle" -> renderer.strokeRoundedRectangle(left + size * 0.08, bottom + size * 0.08, size * 0.84, size * 0.84, size, size * 0.16, color);
                default -> renderer.fillRoundedRectangle(left, bottom, size, size, size / 2, color);
            }
        }));
    }

    /** The background and borders of a box, slice by slice over the pages it covers. */
    void paint(List<CssOperation> slot, CssStyle style, double left, double top, double width, double bottom) {
        var hasBorder = Arrays.stream(style.border).anyMatch(CssBorder::visible);
        var background = style.background;
        if (style.hidden || (background == null && !hasBorder) || width <= 0 || (bottom - top <= EPSILON && !hasBorder)) {
            return;
        }

        var borders = style.border.clone();
        var first = page(top);
        var last = Math.max(first, endPage(bottom));
        for (var page = first; page <= last; page++) {
            use(page);
            var pdfTop = pdfY(Math.max(top, pageStart(page)), page);
            var pdfBottom = pdfY(Math.min(bottom, pageStart(page + 1)), page);
            var radius = first == last ? style.borderRadius : 0;
            var drawTop = page == first;
            var drawBottom = page == last;
            if (background != null) {
                slot.add(new CssOperation(page, CssOperation.artifact(renderer -> renderer.fillRoundedRectangle(left, pdfBottom, width, pdfTop - pdfBottom, radius, background))));
            }

            if (hasBorder) {
                slot.add(new CssOperation(page, CssOperation.artifact(renderer -> borders(renderer, borders, left, pdfBottom, width, pdfTop - pdfBottom, radius, drawTop, drawBottom))));
            }
        }
    }

    private static void borders(PageDrawing page, CssBorder[] borders, double x, double y, double width, double height, double radius, boolean top, boolean bottom) {
        var one = borders[0];
        if (Arrays.stream(borders).allMatch(one::equals) && top && bottom && radius > 0 && one.style() == CssBorder.Style.SOLID) {
            var w = one.used();
            page.strokeRoundedRectangle(x + w / 2, y + w / 2, width - w, height - w, Math.max(0, radius - w / 2), w, one.color() == null ? Color.BLACK : one.color());
            return;
        }

        // Top, right, bottom, left as bands inside the border box.
        if (top) {
            side(page, one, x, y + height - one.used(), width, one.used(), true);
        }

        side(page, borders[1], x + width - borders[1].used(), y, borders[1].used(), height, false);
        if (bottom) {
            side(page, borders[2], x, y, width, borders[2].used(), true);
        }

        side(page, borders[3], x, y, borders[3].used(), height, false);
    }

    static void side(PageDrawing page, CssBorder border, double x, double y, double width, double height, boolean horizontal) {
        if (!border.visible() || width <= 0 || height <= 0) {
            return;
        }

        var color = border.color() == null ? Color.BLACK : border.color();
        var broken = border.style() == CssBorder.Style.DASHED ? TextUnderlineStyle.DASHED : border.style() == CssBorder.Style.DOTTED ? TextUnderlineStyle.DOTTED : null;
        if (broken != null) {
            if (horizontal) {
                page.drawLine(x, y + height / 2, x + width, y + height / 2, color, height, broken);
            } else {
                page.drawLine(x + width / 2, y, x + width / 2, y + height, color, width, broken);
            }
        } else if (border.style() != CssBorder.Style.DOUBLE || border.used() < 3 * CssValues.PIXEL) {
            page.fillRectangle(x, y, width, height, color);
        } else if (horizontal) {
            page.fillRectangle(x, y, width, height / 3, color);
            page.fillRectangle(x, y + height * 2 / 3, width, height / 3, color);
        } else {
            page.fillRectangle(x, y, width / 3, height, color);
            page.fillRectangle(x + width * 2 / 3, y, width / 3, height, color);
        }
    }

    /** The background of the root or body element covers every page (CSS 2.1, 14.2, as a PDF converter prints backgrounds). */
    void paintCanvas(Color background) {
        for (var page = 0; page <= lastPage; page++) {
            // The whole paper, against the move of the page's drawings to its left margin.
            var paper = pageBox(page);
            var x = flow(page).left - paper.left();
            canvas.add(new CssOperation(page, CssOperation.artifact(renderer -> renderer.fillRectangle(x, 0, paper.width(), paper.height(), background))));
        }
    }

    // Floats and inline-blocks (CSS 2.1, 9.5, 10.3.5, 10.3.9).

    /**
     * Where a box that may not overlap floats (a table, a picture, a box with its own context) fits: moves the flow position down
     * until {@code needed} is free beside them, and returns that stretch.
     */
    CssFloats.Space beside(double needed, double left, double width) {
        while (true) {
            var space = floats.space(y, 1, left, width);
            var below = space.width() >= needed - EPSILON ? null : floats.nextBottom(y, 1);
            if (below == null) {
                return space;
            }

            y = below;
        }
    }

    /** The narrowest margin box a box that stands beside floats needs: its width if given, else its narrowest content. */
    double needed(CssBlock box, double containingWidth) {
        var style = box.style;
        var edges = CssEdges.of(style, containingWidth);
        if (box.image != null) {
            return CssImageSize.resolve(box.image, style, containingWidth, currentPageHeight()).width() + edges.horizontal() + edges.margins();
        }

        if (!style.width.isAuto() && !style.width.isNone()) {
            return style.width.resolve(containingWidth) + (style.borderBox ? 0 : edges.horizontal()) + edges.margins();
        }

        return sizing.intrinsic(box).min() + edges.horizontal() + edges.margins();
    }

    /** The narrowest and widest margin box of a float or inline-block, for the widths of what holds it. */
    CssWidths outerIntrinsic(CssBlock box) {
        var style = box.style;
        var edges = style.border[1].used() + style.border[3].used() + CssTableSizing.fixed(style.padding[1]) + CssTableSizing.fixed(style.padding[3]);
        var margins = Math.max(0, CssTableSizing.fixed(style.margin[1])) + Math.max(0, CssTableSizing.fixed(style.margin[3]));
        if (box.image != null) {
            var width = CssImageSize.resolve(box.image, style, 0, Double.POSITIVE_INFINITY).width() + edges + margins;
            return new CssWidths(width, width);
        }

        if (style.width.isPoints()) {
            var width = style.width.value() + (style.borderBox ? 0 : edges) + margins;
            return new CssWidths(width, width);
        }

        var widths = sizing.intrinsic(box);
        return new CssWidths(widths.min() + edges + margins, widths.max() + edges + margins);
    }

    /** The content width of a float or inline-block: its width if given, else shrink-to-fit (CSS 2.1, 10.3.5). */
    double shrinkWidth(CssBlock box, double containingWidth, CssEdges edges) {
        var style = box.style;
        var adjust = style.borderBox ? edges.horizontal() : 0;
        double width;
        if (!style.width.isAuto() && !style.width.isNone()) {
            width = style.width.resolve(containingWidth) - adjust;
        } else {
            var widths = sizing.intrinsic(box);
            width = Math.min(Math.max(widths.min(), containingWidth - edges.horizontal() - edges.margins()), widths.max());
        }

        if (!style.maxWidth.isNone()) {
            width = Math.min(width, style.maxWidth.resolve(containingWidth) - adjust);
        }

        return Math.max(0, Math.max(width, style.minWidth.resolve(containingWidth) - adjust));
    }

    /** A box's content laid out at a width; measured once per box and width. */
    Measured measureContent(CssBlock box, double contentWidth) {
        var key = new MeasureKey(box, NetMath.round(contentWidth, 3));
        var known = measured.get(key);
        if (known != null) {
            return known;
        }

        var state = save();
        var before = y;
        var first = firstBaseline;
        var last = lastBaseline;
        firstBaseline = null;
        lastBaseline = null;

        // List markers waiting for a line stay outside (restore puts them back).
        dropMarkers();
        measuring++;
        var height = contained(box, 0, contentWidth, 0, false);
        var result = new Measured(height, firstBaseline, lastBaseline);
        measuring--;
        restore(state);
        y = before;
        firstBaseline = first;
        lastBaseline = last;
        measured.put(key, result);
        return result;
    }

    /** The content height of a float or inline-block at a content width: a picture's, its CSS height, or its measured content. */
    double contentHeight(CssBlock box, double contentWidth, double containingWidth, CssEdges edges) {
        var style = box.style;
        if (box.image != null) {
            return CssImageSize.resolve(box.image, style, containingWidth, currentPageHeight()).height();
        }

        var adjust = style.borderBox ? edges.vertical() : 0;
        var height = style.height.isPoints() ? style.height.value() - adjust : measureContent(box, contentWidth).height;
        if (style.minHeight.isPoints()) {
            height = Math.max(height, style.minHeight.value() - adjust);
        }

        return Math.max(0, height);
    }

    /**
     * The outer width and height of an inline-block on a line of the given width, and its baseline: its last line's (an inline
     * table's first row's), or its bottom margin edge without a line or with {@code overflow} other than visible (CSS 2.1, 10.8.1).
     */
    InlineBlockSize inlineBlockSize(CssBlock box, double lineWidth) {
        var edges = CssEdges.of(box.style, lineWidth);
        var width = shrinkWidth(box, lineWidth, edges);
        var height = contentHeight(box, width, lineWidth, edges) + edges.vertical() + edges.marginTop() + edges.marginBottom();
        var ascent = height;
        if ((!box.style.ownContext() || box.style.itemContainer()) && box.image == null) {
            var content = measureContent(box, width);
            var baseline = box.children.size() == 1 && box.children.get(0).table != null ? content.first : content.last;
            if (baseline != null) {
                ascent = Math.min(height, edges.marginTop() + edges.top() + baseline);
            }
        }

        return new InlineBlockSize(width + edges.horizontal() + edges.margins(), height, ascent);
    }

    /**
     * Lays out a float, inline-block, flex item or absolute box whose margin box stands at ({@code left}, {@code top}): its
     * background and borders above the flow's (in {@code layer}), its content a context of its own. Returns the height of its
     * margin box.
     *
     * @param fixedHeight the height its content is held to, or null
     * @param breaks whether forced page breaks apply in it (a flex item in the flow)
     * @param growth for a flex item: the part of its height its content takes by moving down at page breaks
     */
    double layoutOwnBox(CssBlock box, double left, double top, double contentWidth, double containingWidth, CssEdges edges, int layer, Double fixedHeight, boolean breaks,
        double growth) {
        var style = box.style;
        var outerLayer = this.layer;
        this.layer = layer;

        // List markers waiting for a line wait for the flow's next line, not for one inside this box.
        var outerMarkers = markers();
        dropMarkers();
        var slot = slot();
        var contentTop = top + edges.marginTop() + edges.top();
        var contentLeft = left + edges.marginLeft() + edges.left();

        // A list item as a flex item keeps its marker (floats and inline-blocks have none).
        mark(box.marker, contentLeft);
        double height;
        if (box.image != null) {
            height = CssImageSize.resolve(box.image, style, containingWidth, currentPageHeight()).height();
            var page = page(contentTop);
            if (!style.hidden) {
                drawImage(page, box.image, contentLeft, pdfY(contentTop + height, page), contentWidth, height, box.tag);
            }
        } else {
            // An absolute box holds the absolute boxes inside it; overflow other than visible clips its content.
            var container = style.outOfFlow() ? pushContainer() : null;
            var outerClip = clip;
            var pagesBefore = lastPage;
            var clips = !style.overflow.equals("visible");
            clip = clips ? newClip() : clip;
            if (container != null) {
                container.clip = clip;
            }

            // A flex or grid container stretched or flexed to a height lays its items out in it (css-flexbox-1, 9.8).
            flex.give(style.itemContainer() ? fixedHeight : null, style.itemContainer() ? growth : 0);
            height = contained(box, contentLeft, contentWidth, contentTop, breaks);
            flex.give(null, 0);
            var adjust = style.borderBox ? edges.vertical() : 0;
            if (fixedHeight != null) {
                height = fixedHeight;
            } else if (style.height.isPoints()) {
                height = Math.max(0, style.height.value() - adjust);
            } else if (style.minHeight.isPoints()) {
                height = Math.max(height, style.minHeight.value() - adjust);
            }

            var padding = new Area(contentLeft - edges.left() + style.border[3].used(), contentTop - edges.top() + style.border[0].used(),
                contentWidth + edges.horizontal() - style.border[1].used() - style.border[3].used(), contentTop + height + edges.bottom() - style.border[2].used());
            if (clips) {
                this.clips.get(clip).box = padding;
            }

            clip = outerClip;
            if (container != null) {
                popContainer(container, padding);
            }

            if (clips) {
                dropClippedPages(pagesBefore, padding.bottom);
            }
        }

        if (box.marker != null && (insideMarker == box.marker || markers.stream().anyMatch(item -> item.marker == box.marker))) {
            drawMarker(box.marker, contentLeft, contentTop + inline.strut(box.marker.style).top());
        }

        paint(slot, style, left + edges.marginLeft(), top + edges.marginTop(), contentWidth + edges.horizontal(), contentTop + height + edges.bottom());
        this.layer = outerLayer;
        setMarkers(outerMarkers);
        anchor(box, top);
        return height + edges.vertical() + edges.marginTop() + edges.marginBottom();
    }

    /**
     * Places a float met at {@code top} (CSS 2.1, 9.5.1): as high as it fits, not above earlier floats, at the left or right of
     * what the floats before it leave free; a float that fits on a page and would cross a page break moves to the next page.
     */
    private void placeFloat(CssBlock box, double top, double left, double width) {
        var style = box.style;
        var edges = CssEdges.of(style, width);
        var contentWidth = box.image != null ? CssImageSize.resolve(box.image, style, width, currentPageHeight()).width() : shrinkWidth(box, width, edges);
        var outerWidth = contentWidth + edges.horizontal() + edges.margins();
        var outerHeight = contentHeight(box, contentWidth, width, edges) + edges.vertical() + edges.marginTop() + edges.marginBottom();
        var onLeft = style.floating.equals("left");

        // Not above an earlier float: their tops only grow, so the last one's is the highest.
        var at = floats.boxes.isEmpty() ? top : Math.max(top, floats.boxes.get(floats.boxes.size() - 1).top());
        if (!style.clear.equals("none")) {
            at = Math.max(at, floats.bottom(style.clear));
        }

        CssFloats.Space space;
        while (true) {
            if (moves(outerHeight, at)) {
                at = nextPageStart(at);
                continue;
            }

            space = floats.space(at, outerHeight, left, width);
            var below = space.width() >= outerWidth - EPSILON ? null : floats.nextBottom(at, outerHeight);
            if (below == null) {
                break;
            }

            at = below;
        }

        var x = onLeft ? space.from() : Math.max(space.from(), space.to() - outerWidth);
        if (measuring == 0) {
            outerHeight = layoutOwnBox(box, x, at, contentWidth, width, edges, 1, null, false, 0);
        }

        floats.add(new CssFloats.Box(onLeft, x, x + outerWidth, at, at + outerHeight));
        use(endPage(at + outerHeight));
    }

    /**
     * Content laid out in a block formatting context of its own (a table cell, a float, an inline-block): margins stay inside,
     * forced page breaks do not apply (but with {@code breaks}, in a flex item in the flow), and its floats are held in it.
     * Returns its height; the flow position is kept.
     */
    double contained(CssBlock block, double left, double width, double top, boolean breaks) {
        var outerY = y;
        var outerPositive = positive;
        var outerNegative = negative;
        var outerBreak = breakPending;
        var outerFloats = floats;
        var outerWaiting = List.copyOf(waiting);
        var outerDepth = flexItemDepth;
        waiting.clear();
        positive = 0;
        negative = 0;
        breakPending = false;
        floats = new CssFloats();
        flexItemDepth += breaks && forcedBreaks() ? 1 : 0;
        cellDepth++;
        y = top;
        content(block, left, width, 0, 0);
        resolve();
        y = Math.max(y, floats.bottom("both"));
        var height = Math.max(0, y - top);
        cellDepth--;
        flexItemDepth = outerDepth;
        waiting.clear();
        waiting.addAll(outerWaiting);
        y = outerY;
        positive = outerPositive;
        negative = outerNegative;
        breakPending = outerBreak;
        floats = outerFloats;
        return height;
    }

    /**
     * The lines of a block beside floats, broken one by one to the width the floats leave at each line: floats met in the text are
     * placed at the top of their line (before its content) or of the next one; a line too wide for the room beside the floats
     * moves below them; a forced break with {@code clear} moves below the floats. Shortcut: orphans and widows do not apply here.
     */
    private void floatLines(CssBlock box, double contentLeft, double contentWidth) {
        // Floats before any line stand where the next content would: below the margins waiting above, which stay waiting until a
        // line comes (a block of floats alone takes no room, so they collapse with what follows).
        List<Frame> placed = null;
        var style = box.style;
        var atoms = inline.prepare(box, contentWidth, insideMarker);
        insideMarker = null;
        var indent = style.textIndent.resolve(contentWidth);
        var strut = inline.strut(style);
        var guess = strut.top() + strut.bottom();
        var at = y + positive + negative;
        var first = true;
        var position = new CssInlineLayout.Position();
        var later = new ArrayList<CssAtom>();
        while (true) {
            Cancellation.check();
            for (var floating : later) {
                outOfFlow(floating, at, contentLeft, contentWidth);
            }

            later.clear();

            // Floats before the line's first content stand at its top; leading collapsible spaces go anyway.
            while (position.index < atoms.size()) {
                var leading = atoms.get(position.index);
                if (leading.outside()) {
                    outOfFlow(leading, at, contentLeft, contentWidth);
                } else if (leading.kind != CssAtom.Kind.SPACE || !leading.collapsible) {
                    break;
                }

                position.index++;
            }

            if (position.index >= atoms.size()) {
                break;
            }

            if (placed == null) {
                placed = placeFrames();
                at = y;
            }

            var space = floats.space(at, guess, contentLeft, contentWidth);
            var limit = space.width() - (first ? indent : 0);
            var save = position.index;
            var line = inline.next(atoms, position, limit);
            if (line == null) {
                break;
            }

            var used = 0.0;
            for (var atom : line.atoms) {
                used += atom.kind == CssAtom.Kind.SPACE ? 0 : atom.width;
            }

            var below = line.hasContent && used > limit + EPSILON ? floats.nextBottom(at, guess) : null;
            if (below != null) {
                // Not even its first piece fits beside the floats: the line goes below them.
                position.index = save;
                at = below;
                continue;
            }

            var last = line.forced || atoms.subList(position.index, atoms.size()).stream()
                .allMatch(atom -> atom.outside() || atom.kind == CssAtom.Kind.ANCHOR || (atom.kind == CssAtom.Kind.SPACE && atom.collapsible));
            inline.place(line, style, space.width(), first && line.hasContent, last);
            if (!line.forced && !line.hasContent) {
                // Anchors alone take no room: they stand where the next line would.
                line.top = 0;
                line.bottom = 0;
            }

            if (moves(line.height(), at)) {
                position.index = save;
                at = nextPageStart(at);
                if (first) {
                    // The first line moved to the next page; the boxes that start with it move along.
                    for (var frame : placed) {
                        frame.top = at;
                    }
                }

                continue;
            }

            var baseline = at + line.top;
            drawMarkers(baseline);
            drawLine(line, page(at), space.from(), baseline);
            at += line.height();
            if (line.forced && !line.clear.equals("none")) {
                at = Math.max(at, floats.bottom(line.clear));
            }

            later.addAll(line.floats);
            first &= !line.hasContent;
        }

        for (var floating : later) {
            outOfFlow(floating, at, contentLeft, contentWidth);
        }

        if (placed != null) {
            y = at;
        }
    }

    // Positioning (CSS 2.1, 9.3, 9.6, 9.9, 10.3.7, 10.6.4, 11.1.1, Appendix E).

    private int newStack(int parent, Integer z) {
        stacks.add(new StackContext(parent, z));
        return stacks.size() - 1;
    }

    /** A new clip inside the current one, its box set once known. */
    private int newClip() {
        clips.add(new ClipArea(clip, stack));
        return clips.size() - 1;
    }

    /** Content clipped away below a box's bottom takes no pages: the last page is the box's, or the one used before it. */
    private void dropClippedPages(int pagesBefore, double bottom) {
        lastPage = Math.max(pagesBefore, Math.min(lastPage, endPage(bottom)));
    }

    private Container pushContainer() {
        var container = new Container();
        container.clip = clip;
        containers.add(container);
        return container;
    }

    /** Ends a containing block: the absolute boxes waiting for it are laid out against its padding box. */
    private void popContainer(Container container, Area box) {
        containers.remove(containers.size() - 1);
        if (measuring > 0) {
            return;
        }

        for (var item : container.pending) {
            layoutAbsolute(item, box, item.y, container.clip);
        }
    }

    /**
     * A box in the flow: a relatively positioned one is laid out in a stacking context of its own and is the containing block of
     * the absolute boxes inside it; its drawings are moved by its offsets afterwards.
     */
    void block(CssBlock box, double containingLeft, double containingWidth) {
        var outerName = pageName;
        if (cellDepth == 0 && measuring == 0) {
            var start = startName(box);
            namePage(box, start != null ? start : pageName, box.style.page != null ? box.style.page : pageName);
        }

        positionedBlock(box, containingLeft, containingWidth);
        pageName = outerName;
    }

    private void positionedBlock(CssBlock box, double containingLeft, double containingWidth) {
        var style = box.style;
        if (!style.relative()) {
            flowBlock(box, containingLeft, containingWidth);
            return;
        }

        var outer = stack;
        stack = newStack(stack, style.zIndex);
        var own = stacks.get(stack);
        var container = pushContainer();
        var placesBefore = places.size();
        flowBlock(box, containingLeft, containingWidth);
        var pagesBefore = lastPage;
        var area = paddingBox;
        popContainer(container, area);
        if (!style.overflow.equals("visible") && box.table == null) {
            dropClippedPages(pagesBefore, area.bottom);
        }

        stack = outer;

        // A sticky box keeps its place: a printed page does not scroll.
        if (style.position.equals("sticky")) {
            return;
        }

        // Percentages of top and bottom resolve against a height the containing block does not know yet: 0 (shortcut).
        own.dx = !style.inset[3].isAuto() ? style.inset[3].resolve(containingWidth) : -style.inset[1].resolve(containingWidth);
        own.dy = !style.inset[0].isAuto() ? CssTableSizing.fixed(style.inset[0]) : -CssTableSizing.fixed(style.inset[2]);
        for (var i = placesBefore; i < places.size(); i++) {
            var place = places.get(i);
            places.set(i, new Place(place.page, place.name, place.y + own.dy, place.set));
        }
    }

    /** A float, or an absolute or fixed box, met in the text at {@code top}. */
    private void outOfFlow(CssAtom atom, double top, double left, double width) {
        if (atom.kind == CssAtom.Kind.FLOAT) {
            placeFloat(atom.box, top, left, width);
        } else if (measuring == 0 && repeating == 0) {
            // Noted at its static position, to be laid out when its containing block closes.
            var box = atom.box;
            var onPage = box.style.position.equals("fixed");
            var parent = onPage ? 0 : stack;
            (onPage ? fixed : containers.get(containers.size() - 1)).add(box, left, top, () -> newStack(parent, box.style.zIndex));
        }
    }

    /**
     * Lays out an absolute box against its containing block (CSS 2.1, 10.3.7, 10.6.4): left and right, else the static position; a
     * width if given, else what left and right leave, else shrink-to-fit; top and bottom likewise. It is a block formatting
     * context and the containing block of the absolute boxes inside it.
     */
    private void layoutAbsolute(Pending item, Area block, double staticY, int clip) {
        var box = item.box;
        var style = box.style;
        var blockWidth = block.width;
        var blockHeight = block.bottom - block.top;
        var edges = CssEdges.of(style, blockWidth);
        var top = style.inset[0];
        var right = style.inset[1];
        var bottom = style.inset[2];
        var left = style.inset[3];
        double contentWidth;
        if (box.image != null) {
            contentWidth = CssImageSize.resolve(box.image, style, blockWidth, currentPageHeight()).width();
        } else if (style.width.isAuto() && !left.isAuto() && !right.isAuto()) {
            contentWidth = Math.max(0, blockWidth - left.resolve(blockWidth) - right.resolve(blockWidth) - edges.horizontal() - edges.margins());
        } else {
            contentWidth = shrinkWidth(box, blockWidth - left.resolve(blockWidth) - right.resolve(blockWidth), edges);
        }

        Double height = null;
        if (box.image == null && style.height.isPercent()) {
            height = Math.max(0, style.height.resolve(blockHeight) - (style.borderBox ? edges.vertical() : 0));
        } else if (box.image == null && !style.height.isPoints() && !top.isAuto() && !bottom.isAuto()) {
            height = Math.max(0, blockHeight - top.resolve(blockHeight) - bottom.resolve(blockHeight) - edges.vertical() - edges.marginTop() - edges.marginBottom());
        }

        var outerWidth = contentWidth + edges.horizontal() + edges.margins();
        var x = !left.isAuto() ? block.left + left.resolve(blockWidth)
            : !right.isAuto() ? block.left + blockWidth - right.resolve(blockWidth) - outerWidth
            : item.x;

        // left, width and right all given: auto margins share what is left (10.3.7; auto margins counted 0 above).
        if (!left.isAuto() && !right.isAuto() && (box.image != null || !style.width.isAuto())) {
            x += autoMargin(style.margin[3], style.margin[1], blockWidth - left.resolve(blockWidth) - right.resolve(blockWidth) - outerWidth);
        }

        var at = staticY;
        var known = box.image != null || style.height.isPoints() || style.height.isPercent();
        if (!top.isAuto()) {
            at = block.top + top.resolve(blockHeight);

            // top, height and bottom all given: auto margins share what is left (10.6.4).
            if (!bottom.isAuto() && known) {
                at += autoMargin(style.margin[0], style.margin[2], blockHeight - top.resolve(blockHeight) - bottom.resolve(blockHeight)
                    - outerHeight(box, height, contentWidth, blockWidth, edges));
            }
        } else if (!bottom.isAuto()) {
            at = block.top + blockHeight - bottom.resolve(blockHeight) - outerHeight(box, height, contentWidth, blockWidth, edges);
        }

        var outerStack = stack;
        var outerClip = this.clip;
        stack = item.stack;
        this.clip = clip;
        layoutOwnBox(box, x, Math.max(0, at), contentWidth, blockWidth, edges, 0, height, false, 0);
        stack = outerStack;
        this.clip = outerClip;
    }

    private double outerHeight(CssBlock box, Double height, double contentWidth, double containingWidth, CssEdges edges) {
        return (height != null ? height : contentHeight(box, contentWidth, containingWidth, edges)) + edges.vertical() + edges.marginTop() + edges.marginBottom();
    }

    /** How far auto margins move a box in the room left beside it: half each when both are auto, all of it for the first alone. */
    private static double autoMargin(CssLength first, CssLength second, double free) {
        return !first.isAuto() ? 0 : second.isAuto() ? Math.max(0, free / 2) : free;
    }

    /**
     * The fixed boxes, laid out against the page area of the first page and drawn on every page, as browsers print them; what
     * reaches past the first page is left out.
     */
    private void layoutFixed() {
        if (fixed.pending.isEmpty()) {
            return;
        }

        var pagesBefore = lastPage;
        var backgroundsBefore = backgrounds.size();
        var contentBefore = content.size();

        // A fixed box inside a fixed box is noted while they are laid out: it comes after them.
        for (var i = 0; i < fixed.pending.size(); i++) {
            var item = fixed.pending.get(i);
            layoutAbsolute(item, new Area(pageLeft, 0, pageWidth, pageHeight(0)), item.y - pageStart(page(item.y)), 0);
        }

        lastPage = pagesBefore;
        var copies = 0;
        for (var background : backgrounds.subList(backgroundsBefore, backgrounds.size())) {
            copies = repeat(background.operations, copies);
        }

        copies = repeat(content.subList(contentBefore, content.size()), copies);
        if (copies >= MAX_FIXED_COPIES) {
            warn.accept("HTML to PDF: fixed boxes are drawn on the first pages only (too many drawings to repeat).");
        }
    }

    /** Copies the first page's drawings among the operations to the other pages; returns the copies made so far. */
    private int repeat(List<CssOperation> operations, int copies) {
        var result = new ArrayList<CssOperation>();
        var areaTop = pageBox(0).height() - pageBox(0).top();
        for (var operation : operations) {
            if (operation.page() != 0) {
                continue;
            }

            result.add(operation);

            // The copies are pagination artifacts: the box's content is tagged once, on the first page. On a page with other paper
            // they keep their place to the top of the page area.
            for (var page = 1; page <= lastPage && copies < MAX_FIXED_COPIES; page++, copies++) {
                var shift = pageBox(page).height() - pageBox(page).top() - areaTop;

                // Laid out against the first page's area; the page moves its drawings from its own flow's left edge.
                var shiftX = flow(page).left - pageLeft;
                result.add(operation.withPage(page).withDraw(CssOperation.artifact(moved(operation.draw(), shiftX, shift))));
            }
        }

        operations.clear();
        operations.addAll(result);
        return copies;
    }

    private static Consumer<PageDrawing> moved(Consumer<PageDrawing> draw, double dx, double dy) {
        return dx == 0 && dy == 0 ? draw : page -> {
            page.beginTranslation(dx, dy);
            draw.accept(page);
            page.endTranslation();
        };
    }

    /** The drawings of a stacking context in their layers, and the contexts inside it. */
    private static final class StackLayers {
        final List<CssOperation> lower = new ArrayList<>();
        final List<CssOperation> upper = new ArrayList<>();
        final List<CssOperation> text = new ArrayList<>();
        final List<Integer> children = new ArrayList<>();
        double dx;
        double dy;
    }

    /**
     * The drawings in painting order (CSS 2.1, Appendix E): in each stacking context, those with a negative z-index, then the
     * backgrounds of the blocks, of floats and inline-blocks, the content, then the positioned boxes by z-index and tree order;
     * each drawing moved by the offsets of its contexts and clipped by its clips.
     */
    private List<CssOperation> painted() {
        var contexts = new ArrayList<StackLayers>();
        for (var i = 0; i < stacks.size(); i++) {
            var layers = new StackLayers();
            contexts.add(layers);
            if (i > 0) {
                // Offsets add up through the contexts (a parent's is known before its children, which come later in the list).
                var context = stacks.get(i);
                var parent = contexts.get(context.parent);
                parent.children.add(i);
                layers.dx = parent.dx + context.dx;
                layers.dy = parent.dy + context.dy;
            }
        }

        for (var background : backgrounds) {
            var layers = contexts.get(background.stack);
            for (var operation : background.operations) {
                (background.layer == 0 ? layers.lower : layers.upper).add(new CssOperation(operation.page(), operation.draw(), background.stack, background.clip));
            }
        }

        for (var operation : content) {
            contexts.get(operation.stack()).text.add(operation);
        }

        // A context is met twice: first its children with a negative z-index are painted, then its own drawings and the others.
        // Its second visit is the complement of its index.
        var result = new ArrayList<CssOperation>();
        var pending = new ArrayDeque<Integer>();
        pending.push(0);
        while (!pending.isEmpty()) {
            var next = pending.pop();
            var second = next < 0;
            var index = second ? ~next : next;
            var layers = contexts.get(index);
            var children = new ArrayList<>(layers.children);
            children.sort(Comparator.comparingInt(child -> stacks.get(child).z));
            Collections.reverse(children);
            if (!second) {
                pending.push(~index);
            } else {
                for (var operations : List.of(layers.lower, layers.upper, layers.text)) {
                    for (var operation : operations) {
                        result.add(placed(operation, contexts));
                    }
                }
            }

            for (var child : children) {
                if (stacks.get(child).z < 0 != second) {
                    pending.push(child);
                }
            }
        }

        return result;
    }

    /** A drawing with the offset of its stacking context and the clip of its clips on its page. */
    private CssOperation placed(CssOperation operation, List<StackLayers> contexts) {
        var page = operation.page();
        var clipped = operation.clip() > 0;
        var left = Double.NEGATIVE_INFINITY;
        var bottom = Double.NEGATIVE_INFINITY;
        var right = Double.POSITIVE_INFINITY;
        var top = Double.POSITIVE_INFINITY;
        for (var c = operation.clip(); c > 0; c = clips.get(c).parent) {
            // The clip's padding box on this page, moved with its own box.
            var area = clips.get(c);
            var offset = contexts.get(area.stack);
            var areaTop = Math.max(area.box.top, pageStart(page));
            var areaBottom = Math.min(area.box.bottom, pageStart(page + 1));
            left = Math.max(left, area.box.left + offset.dx);
            bottom = Math.max(bottom, pdfY(Math.max(areaTop, areaBottom), page) - offset.dy);
            right = Math.min(right, area.box.left + area.box.width + offset.dx);
            top = Math.min(top, pdfY(areaTop, page) - offset.dy);
        }

        var own = contexts.get(operation.stack());
        var draw = moved(operation.draw(), own.dx, own.dy == 0 ? 0 : -own.dy);
        if (!clipped) {
            return operation.withDraw(draw);
        }

        var x = left;
        var y0 = bottom;
        var width = Math.max(0, right - left);
        var height = Math.max(0, top - bottom);
        return operation.withDraw(renderer -> {
            renderer.beginClip(x, y0, width, height);
            draw.accept(renderer);
            renderer.endClip();
        });
    }
}
