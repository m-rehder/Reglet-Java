package com.maganati.reglet.docx;

import com.maganati.reglet.Block;
import com.maganati.reglet.DocumentTemplate;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.Inline;
import com.maganati.reglet.ResourceLimits;
import com.maganati.reglet.TemplateContent;
import com.maganati.reglet.TemplateContentKind;
import com.maganati.reglet.TemplateRegionRow;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.internal.FieldCasing;
import com.maganati.reglet.internal.NetChar;
import com.maganati.reglet.internal.NetFormat;
import com.maganati.reglet.internal.NetText;
import com.maganati.reglet.internal.RunFormat;
import com.maganati.reglet.internal.TemplateBlockConditions;
import com.maganati.reglet.internal.TemplateLiteralValues;
import com.maganati.reglet.internal.TemplatePlaceholders;
import com.maganati.reglet.internal.TemplateRegionExpander;
import com.maganati.reglet.internal.TemplateTextBudget;
import com.maganati.reglet.internal.TemplateTextCuts;
import com.maganati.reglet.internal.UnsupportedFeatureHandler;
import com.maganati.reglet.internal.XmlFragment;
import com.maganati.reglet.internal.XmlText;
import com.maganati.reglet.internal.xml.XDocument;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XName;
import com.maganati.reglet.internal.xml.XNamespace;
import com.maganati.reglet.internal.xml.XNode;
import com.maganati.reglet.internal.xml.XText;
import com.maganati.reglet.internal.xml.XmlWriter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Binds the {@code {{Name}}} placeholders in the loaded {@code word/document.xml} of a DOCX template. Inline content
 * replaces the placeholder text within its paragraph, block content replaces the whole paragraph. Paragraph and run
 * properties at the placeholder are adopted as the basis of the inserted content so that the template's styles stay.
 */
final class DocxTemplateBinder {
    private static final String WML = DocxConstants.WORDPROCESSING_ML;
    private static final XNamespace W = XNamespace.get(WML);
    private static final XNamespace XML = XNamespace.XML;
    private static final XNamespace WP = XNamespace.get(DocxConstants.DRAWING_WORDPROCESSING_NAMESPACE);

    // The MERGEFIELD instruction: the head, then any number of switches, then the end (.NET collects the captures of a
    // repeated group; Java matches the switches one after the other).
    private static final Pattern MERGE_FIELD_HEAD = Pattern.compile("^\\s*MERGEFIELD\\s+(?:\"([^\"]+)\"|([^\\s\\\\]+))",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern MERGE_FIELD_SWITCH = Pattern.compile(
            "\\G(?:\\s+\\\\\\*\\s+(?<format>[A-Za-z]+)"
            + "|\\s+\\\\b\\s*(?:\"(?<before1>[^\"]*)\"|(?<before2>[^\\s\\\\\"]+))"
            + "|\\s+\\\\f\\s*(?:\"(?<after1>[^\"]*)\"|(?<after2>[^\\s\\\\\"]+))"
            + "|\\s+\\\\#\\s*(?:\"(?<number1>[^\"]*)\"|(?<number2>[^\\s\\\\\"]+))"
            + "|\\s+\\\\(?<flag>[vh]))",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern TRAILING_SPACE = Pattern.compile("\\G\\s*$");

    /** Word formatting switches that only protect the result's formatting. */
    private static final Set<String> MERGE_FIELD_NO_OPS = Set.of("MERGEFORMAT", "CHARFORMAT");

    /** Word formatting switches that change the case of the result. */
    private static final Set<String> MERGE_FIELD_CASING = Set.of("UPPER", "LOWER", "CAPS", "FIRSTCAP");

    /** A native Word mail-merge region marker ({@code MERGEFIELD TableStart:Name}). */
    private static final Pattern NATIVE_REGION = Pattern.compile(
            "^\\s*MERGEFIELD\\s+(?<kind>TableStart|TableEnd)\\s*:\\s*(?:\"(?<name1>[^\"]+)\"|(?<name2>[^\\s\\\\]+))",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /** Order of the child elements in {@code w:pPr} (CT_PPr) for merging. */
    private static final List<String> PARAGRAPH_PROPERTY_ORDER = List.of(
            "pStyle", "keepNext", "keepLines", "pageBreakBefore", "framePr", "widowControl", "numPr",
            "suppressLineNumbers", "pBdr", "shd", "tabs", "suppressAutoHyphens", "kinsoku", "wordWrap",
            "overflowPunct", "topLinePunct", "autoSpaceDE", "autoSpaceDN", "bidi", "adjustRightInd",
            "snapToGrid", "spacing", "ind", "contextualSpacing", "mirrorIndents", "suppressOverlap",
            "jc", "textDirection", "textAlignment", "textboxTightWrap", "outlineLvl", "divId", "cnfStyle",
            "rPr", "sectPr", "pPrChange");

    /** Order of the child elements in {@code w:rPr} (CT_RPr) for merging. */
    private static final List<String> RUN_PROPERTY_ORDER = List.of(
            "rStyle", "rFonts", "b", "bCs", "i", "iCs", "caps", "smallCaps", "strike", "dstrike", "outline",
            "shadow", "emboss", "imprint", "noProof", "snapToGrid", "vanish", "webHidden", "color", "spacing",
            "w", "kern", "position", "sz", "szCs", "highlight", "u", "effect", "bdr", "shd", "fitText",
            "vertAlign", "rtl", "cs", "em", "lang", "eastAsianLayout", "specVanish", "oMath");

    /** Namespaces of the WordprocessingML fragments. */
    static final XmlFragment.Namespace[] FRAGMENT_NAMESPACES = {
        new XmlFragment.Namespace("w", DocxConstants.WORDPROCESSING_ML),
        new XmlFragment.Namespace("r", DocxConstants.RELATIONSHIPS),
        new XmlFragment.Namespace("wp", DocxConstants.DRAWING_WORDPROCESSING_NAMESPACE),
        new XmlFragment.Namespace("a", DocxConstants.DRAWING_MAIN_NAMESPACE),
        new XmlFragment.Namespace("pic", DocxConstants.DRAWING_PICTURE_NAMESPACE),
    };

    private final DocxWriteContext context;
    private final long contentWidth;
    private final UnsupportedFeatureHandler handler;
    private final Map<String, Boolean> conditions;
    private final Map<String, List<Map<String, String>>> repeats;
    private final Map<String, List<TemplateRegionRow>> regions;
    private final Set<String> reported = new HashSet<>();
    private final TemplateLiteralValues literalValues = new TemplateLiteralValues();
    private final TemplateTextBudget budget;
    private final String language;
    private final ResourceLimits limits;
    private final Set<String> bookmarkNames = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
    private final Set<String> duplicateBookmarkNames = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
    private final Map<String, Integer> bookmarkSuffixes = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

    private final Set<Integer> safeFootnoteIds;
    private final Set<Integer> safeEndnoteIds;
    private final Set<Integer> safeCommentIds;

    /** A note that an additional clone needs: endnote flag, source id and new id. */
    record NoteClone(boolean endnote, int sourceId, int newId) {}

    /** A comment that an additional clone needs: source id and new id. */
    record CommentClone(int sourceId, int newId) {}

    /** Notes that an additional clone needs. */
    final List<NoteClone> noteClones = new ArrayList<>();

    /** Comments that an additional clone needs. */
    final List<CommentClone> commentClones = new ArrayList<>();

    DocxTemplateBinder(DocxWriteContext context, long contentWidth, UnsupportedFeatureHandler handler, Map<String, Boolean> conditions,
            Map<String, List<Map<String, String>>> repeats, Map<String, List<TemplateRegionRow>> regions, ResourceLimits limits,
            Set<Integer> safeFootnoteIds, Set<Integer> safeEndnoteIds, Set<Integer> safeCommentIds, String language) {
        this.language = language;
        this.context = context;
        this.contentWidth = contentWidth;
        this.handler = handler;
        this.conditions = conditions;
        this.repeats = repeats;
        this.regions = regions;
        this.limits = limits;
        this.budget = new TemplateTextBudget(limits.maxTemplateCharacters());
        this.safeFootnoteIds = safeFootnoteIds != null ? safeFootnoteIds : Set.of();
        this.safeEndnoteIds = safeEndnoteIds != null ? safeEndnoteIds : Set.of();
        this.safeCommentIds = safeCommentIds != null ? safeCommentIds : Set.of();
    }

    private static XName w(String name) {
        return W.name(name);
    }

    private static String wattr(XElement element, String name) {
        return element != null ? element.attributeValue(w(name)) : null;
    }

    /** Replaces all bound placeholders. Returns the names that were actually replaced. */
    Set<String> bind(XDocument document, Map<String, TemplateContent> bindings) {
        return bind(body(document), bindings);
    }

    Set<String> bind(XElement body, Map<String, TemplateContent> bindings) {
        for (XElement bookmark : body.descendants(w("bookmarkStart"))) {
            String name = bookmark.attributeValue(w("name"));
            if (name != null && !bookmarkNames.add(name)) {
                duplicateBookmarkNames.add(name);
            }
        }
        Set<String> found = new HashSet<>();
        joinSplitPlaceholders(body);
        convertNativeRegions(body);
        if (!regions.isEmpty()) {
            new TemplateRegionExpander(regions, bindings, DocxTemplateBinder::isRegionElement, element -> element.name().equals(w("tc")),
                    DocxTemplateBinder::regionText, DocxTemplateBinder::allRegionText, this::unsafeToClone, this::prepareAdditionalClone,
                    this::protectValue, literalValues::restoredLength, this::report, limits, region -> !bookmarksPaired(region), null).expand(body);
        }
        expandRepeats(body);
        expandBlockConditions(body);
        removeEmptyTablesAndCloseCells(body);

        // snapshot: inserted blocks are not bound again.
        List<XElement> paragraphs = new ArrayList<>();
        for (XElement paragraph : body.descendants(w("p"))) {
            if (!TemplateRegionExpander.isProtected(paragraph)) {
                paragraphs.add(paragraph);
            }
        }
        for (XElement paragraph : paragraphs) {
            Set<XElement> original = Collections.newSetFromMap(new IdentityHashMap<>());
            original.addAll(paragraph.descendantsAndSelf());
            bindParagraph(paragraph, bindings, found);
            if (paragraph.parent() != null) {
                bindMergeFields(paragraph, bindings, found, original);
            }
        }

        for (XElement text : new ArrayList<>(body.descendants(w("t")))) {
            String restored = literalValues.restore(text.value());
            if (!restored.equals(text.value())) {
                // A value may hold line breaks and tabs, which w:t cannot carry.
                text.replaceWith(XmlFragment.write(writer -> DocxPackageBuilder.writeText(writer, restored, context.xmlBehavior, false), FRAGMENT_NAMESPACES));
            }
        }
        return found;
    }

    private record NativeField(String name, boolean start, XElement paragraph, List<XElement> runs) {}

    private record NativeRegion(String name, boolean start) {}

    /**
     * Converts native Word mail-merge region markers ({@code MERGEFIELD TableStart:Name} and {@code TableEnd:Name}) into
     * the standalone {@code {{Repeat:Name}}}/{@code {{EndRepeat}}} markers the region expander understands.
     */
    private void convertNativeRegions(XElement body) {
        if (regions.isEmpty()) {
            return;
        }

        List<NativeField> fields = nativeFields(body);
        Map<String, int[]> counts = new HashMap<>();
        for (NativeField field : fields) {
            int[] count = counts.computeIfAbsent(field.name(), k -> new int[2]);
            count[field.start() ? 0 : 1]++;
        }
        for (NativeField field : fields) {
            int[] count = counts.get(field.name());
            if (!hasRegionData(field.name())) {
                report("DOCX: the native Word region '" + field.name() + "' has no data; it is left unchanged.");
            } else if (count[0] != count[1]) {
                report("DOCX: the native Word region '" + field.name() + "' has no matching TableStart or TableEnd; it is left unchanged.");
            } else {
                convertNativeRegion(field.paragraph(), field.name(), field.start(), field.runs());
            }
        }
    }

    /** The native region markers in the body, simple fields first. */
    private List<NativeField> nativeFields(XElement body) {
        List<NativeField> result = new ArrayList<>();
        for (XElement field : body.descendants(w("fldSimple"))) {
            NativeRegion region = tryNativeRegion(field.attributeValue(w("instr")));
            XElement parent = field.parent();
            if (region == null || parent == null) {
                continue;
            }

            if (!parent.name().equals(w("p"))) {
                report("DOCX: the native Word region '" + region.name() + "' is not inside a paragraph; it is left unchanged.");
                continue;
            }
            result.add(new NativeField(region.name(), region.start(), parent, List.of(field)));
        }

        for (XElement paragraph : body.descendants(w("p"))) {
            List<XElement> elements = paragraph.elements();
            for (int index = 0; index < elements.size(); index++) {
                if (!isFieldMarker(elements.get(index), "begin")) {
                    continue;
                }

                StringBuilder instruction = new StringBuilder();
                boolean separated = false;
                int end = index + 1;
                for (; end < elements.size(); end++) {
                    XElement run = elements.get(end);
                    if (isFieldMarker(run, "end")) {
                        break;
                    }

                    if (isFieldMarker(run, "separate") && !separated) {
                        separated = true;
                        continue;
                    }

                    XName allowed = separated ? w("t") : w("instrText");
                    if (!run.name().equals(w("r")) || run.elements().stream().anyMatch(child -> !child.name().equals(w("rPr")) && !child.name().equals(allowed))) {
                        break;
                    }

                    if (!separated) {
                        for (XElement text : run.elements(w("instrText"))) {
                            instruction.append(text.value());
                        }
                    }
                }

                NativeRegion region = end < elements.size() && isFieldMarker(elements.get(end), "end") ? tryNativeRegion(instruction.toString()) : null;
                if (region != null) {
                    result.add(new NativeField(region.name(), region.start(), paragraph, new ArrayList<>(elements.subList(index, end + 1))));
                }
                index = end;
            }
        }
        return result;
    }

    private void convertNativeRegion(XElement paragraph, String name, boolean start, List<XElement> fieldRuns) {
        String marker = start ? "{{Repeat:" + name + "}}" : "{{EndRepeat}}";
        XElement row = null;
        for (XElement ancestor : paragraph.ancestors()) {
            if (ancestor.name().equals(w("tr"))) {
                row = ancestor;
                break;
            }
        }
        if (row != null) {
            for (XElement run : fieldRuns) {
                run.remove();
            }

            if (start) {
                row.addBeforeSelf(createMarkerRow(marker));
            } else {
                row.addAfterSelf(createMarkerRow(marker));
            }
            return;
        }

        String remaining = remainingText(paragraph, fieldRuns);
        if (!NetChar.isNullOrWhiteSpace(remaining)) {
            report("DOCX: the native Word region '" + name + "' shares its paragraph with other text; it is left unchanged.");
            return;
        }

        for (XElement run : fieldRuns) {
            run.remove();
        }

        XElement properties = paragraph.element(w("pPr"));
        paragraph.removeNodes();
        if (properties != null) {
            paragraph.add(properties);
        }
        paragraph.add(new XElement(w("r"), new XElement(w("t"), marker)));
    }

    private static String remainingText(XElement paragraph, List<XElement> fieldRuns) {
        Set<XElement> excluded = Collections.newSetFromMap(new IdentityHashMap<>());
        for (XElement element : fieldRuns) {
            excluded.addAll(element.descendantsAndSelf(w("t")));
        }

        StringBuilder text = new StringBuilder();
        for (XElement t : paragraph.descendants(w("t"))) {
            if (!excluded.contains(t)) {
                text.append(t.value());
            }
        }
        return text.toString();
    }

    private static XElement createMarkerRow(String marker) {
        return new XElement(w("tr"), new XElement(w("tc"), new XElement(w("p"), new XElement(w("r"), new XElement(w("t"), marker)))));
    }

    private static NativeRegion tryNativeRegion(String instruction) {
        if (instruction == null) {
            return null;
        }

        Matcher match = NATIVE_REGION.matcher(instruction);
        if (!match.find()) {
            return null;
        }

        boolean start = match.group("kind").equalsIgnoreCase("TableStart");
        String name = NetText.trim(match.group("name1") != null ? match.group("name1") : match.group("name2"));
        return name.isEmpty() ? null : new NativeRegion(name, start);
    }

    private boolean hasRegionData(String name) {
        return containsRegion(regions, name);
    }

    private static boolean containsRegion(Map<String, List<TemplateRegionRow>> groups, String name) {
        for (Map.Entry<String, List<TemplateRegionRow>> entry : groups.entrySet()) {
            if (entry.getKey().equals(name)) {
                return true;
            }
            for (TemplateRegionRow row : entry.getValue()) {
                if (containsRegion(row.regions(), name)) {
                    return true;
                }
            }
        }
        return false;
    }

    private void bindMergeFields(XElement paragraph, Map<String, TemplateContent> bindings, Set<String> found, Set<XElement> original) {
        for (XElement field : new ArrayList<>(paragraph.descendants(w("fldSimple")))) {
            if (!original.contains(field)) {
                continue;
            }
            if (field.ancestors().stream().anyMatch(node -> node.name().equals(w("del")) || node.name().equals(w("moveFrom")))) {
                continue;
            }
            if (field.descendants().stream().anyMatch(node -> node.name().equals(w("fldSimple")) || node.name().equals(w("fldChar")))) {
                String instr = field.attributeValue(w("instr"));
                if (instr != null && instr.toUpperCase(Locale.ROOT).contains("MERGEFIELD")) {
                    String nestedName = mergeFieldName(instr);
                    report(nestedName != null
                            ? "DOCX: the MERGEFIELD '" + nestedName + "' contains another field and remains unchanged."
                            : "DOCX: a MERGEFIELD that contains another field remains unchanged.");
                }
                continue;
            }
            MergeBinding binding = tryMergeField(field.attributeValue(w("instr")), bindings);
            if (binding == null) {
                continue;
            }
            List<XElement> runs = field.descendants(w("r"));
            XElement baseProperties = runs.isEmpty() ? null : runs.get(0).element(w("rPr"));
            field.replaceWith(generateInlines(binding.content().inlines(), baseProperties));
            found.add(binding.name());
        }

        List<XElement> elements = paragraph.elements();
        for (int i = 0; i < elements.size(); i++) {
            XElement begin = elements.get(i);
            if (!original.contains(begin) || !isFieldMarker(begin, "begin")) {
                continue;
            }
            StringBuilder instruction = new StringBuilder();
            XElement resultProperties = null;
            boolean separated = false;
            int depth = 0;
            int end = i + 1;
            for (; end < elements.size(); end++) {
                XElement run = elements.get(end);
                if (!original.contains(run)) {
                    break;
                }
                if (isFieldMarker(run, "begin")) {
                    depth++;
                    continue;
                }

                if (isFieldMarker(run, "end")) {
                    if (depth == 0) {
                        break;
                    }
                    depth--;
                    continue;
                }

                if (depth > 0) {
                    continue;
                }
                if (isFieldMarker(run, "separate") && !separated) {
                    separated = true;
                    continue;
                }
                XName allowed = separated ? w("t") : w("instrText");
                if (!run.name().equals(w("r")) || run.elements().stream().anyMatch(child -> !child.name().equals(w("rPr")) && !child.name().equals(allowed))) {
                    break;
                }
                if (separated) {
                    if (resultProperties == null) {
                        resultProperties = run.element(w("rPr"));
                    }
                } else {
                    for (XElement text : run.elements(w("instrText"))) {
                        instruction.append(text.value());
                    }
                }
            }
            if (end >= elements.size() || !original.contains(elements.get(end)) || !isFieldMarker(elements.get(end), "end")) {
                continue;
            }
            MergeBinding binding = tryMergeField(instruction.toString(), bindings);
            if (binding != null) {
                begin.addBeforeSelf(generateInlines(binding.content().inlines(), resultProperties));
                for (int index = i; index <= end; index++) {
                    elements.get(index).remove();
                }
                found.add(binding.name());
                i = end;
            }
            // A field that was not bound stays; a nested MERGEFIELD is visited by a later iteration.
        }

        StringBuilder remainingInstruction = new StringBuilder();
        for (XElement text : paragraph.descendants(w("instrText"))) {
            if (original.contains(text)) {
                remainingInstruction.append(text.value());
            }
        }
        if (remainingInstruction.toString().toUpperCase(Locale.ROOT).contains("MERGEFIELD")) {
            String remainingName = mergeFieldName(remainingInstruction.toString());
            report(remainingName != null
                    ? "DOCX: the MERGEFIELD '" + remainingName + "' remains unchanged because it is unbound or unsupported."
                    : "DOCX: an unbound or unsupported MERGEFIELD remains unchanged.");
        }
    }

    private static boolean isFieldMarker(XElement run, String type) {
        if (!run.name().equals(w("r"))) {
            return false;
        }
        int count = 0;
        for (XElement child : run.elements()) {
            if (!child.name().equals(w("rPr"))) {
                count++;
            }
        }
        XElement fldChar = run.element(w("fldChar"));
        return count == 1 && fldChar != null && type.equals(fldChar.attributeValue(w("fldCharType")));
    }

    /** The parsed switches of a MERGEFIELD instruction (the captures .NET collects per group). */
    private record MergeSwitches(String name, List<String> formats, List<String> before, List<String> after, List<String> numbers) {}

    private static MergeSwitches parseMergeField(String instruction) {
        Matcher head = MERGE_FIELD_HEAD.matcher(instruction);
        if (!head.find()) {
            return null;
        }
        List<String> formats = new ArrayList<>();
        List<String> before = new ArrayList<>();
        List<String> after = new ArrayList<>();
        List<String> numbers = new ArrayList<>();
        int position = head.end();
        Matcher switches = MERGE_FIELD_SWITCH.matcher(instruction);
        while (switches.find(position)) {
            if (switches.group("format") != null) {
                formats.add(switches.group("format"));
            } else if (switches.group("before1") != null || switches.group("before2") != null) {
                before.add(switches.group("before1") != null ? switches.group("before1") : switches.group("before2"));
            } else if (switches.group("after1") != null || switches.group("after2") != null) {
                after.add(switches.group("after1") != null ? switches.group("after1") : switches.group("after2"));
            } else if (switches.group("number1") != null || switches.group("number2") != null) {
                numbers.add(switches.group("number1") != null ? switches.group("number1") : switches.group("number2"));
            }
            position = switches.end();
        }
        // shortcut: .NET backtracks into a switch to let the end match; the switches end at white space or a quote here, so the greedy walk finds the same split.
        if (!TRAILING_SPACE.matcher(instruction).region(position, instruction.length()).find()) {
            return null;
        }
        return new MergeSwitches(head.group(1) != null ? head.group(1) : head.group(2), formats, before, after, numbers);
    }

    private record MergeBinding(String name, TemplateContent content) {}

    private MergeBinding tryMergeField(String instruction, Map<String, TemplateContent> bindings) {
        if (instruction == null || !DocxPackageBuilder.startsWithIgnoreCase(trimStart(instruction), "MERGEFIELD")) {
            return null;
        }
        MergeSwitches match = parseMergeField(instruction);
        if (match == null) {
            String malformedName = mergeFieldName(instruction);
            report(malformedName != null
                    ? "DOCX: the MERGEFIELD '" + malformedName + "' is malformed or uses an unsupported switch and remains unchanged."
                    : "DOCX: a MERGEFIELD instruction is malformed or uses an unsupported switch and remains unchanged.");
            return null;
        }
        String name = match.name();
        List<Map.Entry<String, TemplateContent>> matches = new ArrayList<>();
        for (Map.Entry<String, TemplateContent> binding : bindings.entrySet()) {
            if (binding.getKey().equalsIgnoreCase(name)) {
                matches.add(binding);
            }
        }
        if (matches.size() != 1 || matches.get(0).getValue().kind() != TemplateContentKind.INLINE) {
            report("DOCX: MERGEFIELD '" + name + "' has no unique inline binding and remains unchanged.");
            return null;
        }
        name = matches.get(0).getKey();
        TemplateContent content = matches.get(0).getValue();
        List<String> formats = new ArrayList<>();
        for (String format : match.formats()) {
            formats.add(format.toUpperCase(Locale.ROOT));
        }
        List<String> casing = new ArrayList<>();
        for (String format : formats) {
            if (MERGE_FIELD_CASING.contains(format)) {
                casing.add(format);
            }
        }
        List<String> numbers = match.numbers();
        boolean hasAffix = !match.before().isEmpty() || !match.after().isEmpty();
        boolean nonText = content.inlines().stream().anyMatch(inline -> !(inline instanceof TextRun));
        if (formats.stream().anyMatch(value -> !MERGE_FIELD_NO_OPS.contains(value) && !MERGE_FIELD_CASING.contains(value))
                || casing.size() > 1
                || match.before().size() > 1 || match.after().size() > 1
                || numbers.size() > 1
                || (hasAffix && (!casing.isEmpty() || !numbers.isEmpty()))
                || (!casing.isEmpty() && !numbers.isEmpty())
                || ((hasAffix || !casing.isEmpty() || !numbers.isEmpty()) && nonText)) {
            report("DOCX: MERGEFIELD '" + name + "' has unsupported formatting (" + unsupportedMergeFieldFormatting(match, content) + ") and remains unchanged.");
            return null;
        }
        if (numbers.size() == 1) {
            TemplateContent formatted = tryFormatMergeNumber(content, numbers.get(0), language);
            if (formatted == null) {
                report("DOCX: MERGEFIELD '" + name + "' has a numeric picture '" + numbers.get(0) + "' that cannot be applied; it remains unchanged.");
                return null;
            }
            content = formatted;
        }
        if (!casing.isEmpty()) {
            List<Inline> cased = new ArrayList<>();
            for (Inline inline : content.inlines()) {
                TextRun run = (TextRun) inline;
                String text = switch (casing.get(0)) {
                    case "UPPER" -> run.text().toUpperCase(Locale.ROOT);
                    case "CAPS" -> FieldCasing.caps(run.text());
                    case "LOWER" -> run.text().toLowerCase(Locale.ROOT);
                    case "FIRSTCAP" -> FieldCasing.firstCap(run.text());
                    default -> run.text();
                };
                cased.add(RunFormat.of(run).toRun(text, run.characterStyleName()));
            }
            content = TemplateContent.fromInlines(cased);
        }
        if (hasAffix && content.inlines().stream().anyMatch(inline -> !((TextRun) inline).text().isEmpty())) {
            List<Inline> inlines = new ArrayList<>();
            if (!match.before().isEmpty()) {
                inlines.add(new TextRun(match.before().get(match.before().size() - 1)));
            }
            inlines.addAll(content.inlines());
            if (!match.after().isEmpty()) {
                inlines.add(new TextRun(match.after().get(match.after().size() - 1)));
            }
            content = TemplateContent.fromInlines(inlines);
        }
        return new MergeBinding(name, content);
    }

    /** Applies a Word {@code \#} numeric picture to the text of an inline binding; null when it cannot. */
    private static TemplateContent tryFormatMergeNumber(TemplateContent content, String picture, String language) {
        StringBuilder text = new StringBuilder();
        TextRun baseRun = null;
        for (Inline inline : content.inlines()) {
            if (inline instanceof TextRun run) {
                text.append(run.text());
                if (baseRun == null) {
                    baseRun = run;
                }
            }
        }
        String formatted = DocxMergeNumber.tryFormat(text.toString(), picture, language);
        if (formatted == null) {
            return null;
        }
        return TemplateContent.fromInline(baseRun == null ? new TextRun(formatted) : RunFormat.of(baseRun).toRun(formatted, baseRun.characterStyleName()));
    }

    /** {@code string.TrimStart()}: drops leading white space as {@code char.IsWhiteSpace} defines it. */
    private static String trimStart(String text) {
        int start = 0;
        while (start < text.length() && NetChar.isWhiteSpace(text.charAt(start))) {
            start++;
        }
        return text.substring(start);
    }

    /** The field name of a {@code MERGEFIELD} instruction, for concrete diagnostics. */
    private static String mergeFieldName(String instruction) {
        if (instruction == null) {
            return null;
        }

        String text = trimStart(instruction);
        String keyword = "MERGEFIELD";
        if (!DocxPackageBuilder.startsWithIgnoreCase(text, keyword)) {
            return null;
        }

        text = trimStart(text.substring(keyword.length()));
        if (text.isEmpty()) {
            return null;
        }

        if (text.charAt(0) == '"') {
            int closing = text.indexOf('"', 1);
            return closing > 1 ? text.substring(1, closing) : null;
        }

        int end = 0;
        while (end < text.length() && !NetChar.isWhiteSpace(text.charAt(end)) && text.charAt(end) != '\\') {
            end++;
        }
        return end > 0 ? text.substring(0, end) : null;
    }

    /** Names the concrete reason a {@code MERGEFIELD} combination is not supported. */
    private static String unsupportedMergeFieldFormatting(MergeSwitches match, TemplateContent content) {
        List<String> reasons = new ArrayList<>();
        List<String> switches = new ArrayList<>();
        for (String format : match.formats()) {
            switches.add(format.toUpperCase(Locale.ROOT));
        }
        Set<String> unsupported = new LinkedHashSet<>();
        for (String value : switches) {
            if (!MERGE_FIELD_NO_OPS.contains(value) && !MERGE_FIELD_CASING.contains(value)) {
                unsupported.add(value);
            }
        }
        if (!unsupported.isEmpty()) {
            List<String> named = new ArrayList<>();
            for (String value : unsupported) {
                named.add("\\* " + value);
            }
            reasons.add("unsupported switch " + String.join(", ", named));
        }

        long casing = switches.stream().filter(MERGE_FIELD_CASING::contains).count();
        if (casing > 1) {
            reasons.add("conflicting casing switches");
        }

        int numbers = match.numbers().size();
        if (numbers > 1) {
            reasons.add("repeated \\# picture");
        }

        boolean hasAffix = !match.before().isEmpty() || !match.after().isEmpty();
        if (match.before().size() > 1 || match.after().size() > 1) {
            reasons.add("repeated \\b/\\f text");
        }

        if (hasAffix && (casing > 0 || numbers > 0)) {
            reasons.add("\\b/\\f combined with a casing or numeric switch");
        }

        if (casing > 0 && numbers > 0) {
            reasons.add("a casing switch combined with a numeric picture");
        }

        if ((hasAffix || casing > 0 || numbers > 0) && content.inlines().stream().anyMatch(inline -> !(inline instanceof TextRun))) {
            reasons.add("a switch combined with formatted or non-text content");
        }

        return !reasons.isEmpty() ? String.join("; ", reasons) : "an unsupported combination";
    }

    private static boolean isRegionElement(XElement element) {
        return element.name().equals(w("p")) || element.name().equals(w("tr"));
    }

    private static XElement firstAncestor(XElement element, XName name) {
        for (XElement ancestor : element.ancestors()) {
            if (ancestor.name().equals(name)) {
                return ancestor;
            }
        }
        return null;
    }

    private static List<XText> textNodesOf(XElement text) {
        List<XText> result = new ArrayList<>();
        for (XNode node : text.nodes()) {
            if (node instanceof XText xText) {
                result.add(xText);
            }
        }
        return result;
    }

    private static List<XText> regionText(XElement element) {
        List<XText> result = new ArrayList<>();
        for (XElement text : element.descendants(w("t"))) {
            if (!element.name().equals(w("tr")) || firstAncestor(text, w("tr")) == element) {
                result.addAll(textNodesOf(text));
            }
        }
        return result;
    }

    private static List<XText> allRegionText(XElement element) {
        List<XText> result = new ArrayList<>();
        for (XElement text : element.descendants(w("t"))) {
            result.addAll(textNodesOf(text));
        }
        return result;
    }

    private static final Set<String> UNSAFE_ELEMENTS = Set.of("sectPr", "pict", "object", "altChunk", "customXml", "subDoc");

    /**
     * Whether a block or row must not be duplicated (OF-D03). Self-contained content is copied; a data-bound content
     * control, a section and a few legacy objects are not.
     */
    private boolean unsafeToClone(XElement element, Boolean marker) {
        if (!fieldsComplete(element)) {
            return true;
        }
        for (XElement node : element.descendantsAndSelf()) {
            if (node.name().equals(w("sdt")) && node.element(w("sdtPr")) != null && node.element(w("sdtPr")).element(w("dataBinding")) != null) {
                return true;
            }
            if (node.name().namespace().equals(W) && UNSAFE_ELEMENTS.contains(node.name().localName())) {
                return true;
            }
            if (node.attribute(XML.name("id")) != null) {
                return true;
            }
            if ((node.name().equals(w("bookmarkStart")) || node.name().equals(w("bookmarkEnd"))) && marker) {
                return true;
            }
        }
        return false;
    }

    /** Whether all bookmark ranges in the cloned content are complete and unique (OF-D03). */
    private boolean bookmarksPaired(List<XElement> elements) {
        Map<String, String> starts = new HashMap<>();
        Set<String> ends = new HashSet<>();
        for (XElement element : elements) {
            for (XElement node : element.descendantsAndSelf()) {
                if (node.name().equals(w("bookmarkStart"))) {
                    String id = node.attributeValue(w("id"));
                    String name = node.attributeValue(w("name"));
                    if (id == null || name == null || name.isEmpty() || duplicateBookmarkNames.contains(name) || starts.putIfAbsent(id, name) != null) {
                        return false;
                    }
                } else if (node.name().equals(w("bookmarkEnd"))) {
                    String id = node.attributeValue(w("id"));
                    if (id == null || !ends.add(id)) {
                        return false;
                    }
                }
            }
        }
        return starts.size() == ends.size() && ends.containsAll(starts.keySet());
    }

    /** Whether every complex field begins and ends inside the element (OF-D03). */
    private static boolean fieldsComplete(XElement element) {
        int depth = 0;
        for (XElement marker : element.descendantsAndSelf(w("fldChar"))) {
            String type = marker.attributeValue(w("fldCharType"));
            if ("begin".equals(type)) {
                depth++;
            } else if ("end".equals(type)) {
                depth--;
            }
            if (depth < 0) {
                return false;
            }
        }
        return depth == 0;
    }

    private static boolean isRevision(XElement node) {
        if (!node.name().namespace().equals(W)) {
            return false;
        }
        String local = node.name().localName();
        return local.equals("ins") || local.equals("del") || local.equals("moveFrom") || local.equals("moveTo") || local.endsWith("Change");
    }

    private void prepareAdditionalClone(XElement clone) {
        removeParagraphIds(clone);
        Map<String, String> renamed = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (XElement start : clone.descendantsAndSelf(w("bookmarkStart"))) {
            String oldId = start.attributeValue(w("id"));
            String oldName = start.attributeValue(w("name"));
            String newName = uniqueBookmarkName(oldName);
            String id = Integer.toString(context.nextBookmarkId());
            List<XElement> matchingEnds = new ArrayList<>();
            for (XElement end : clone.descendants(w("bookmarkEnd"))) {
                if (oldId.equals(end.attributeValue(w("id")))) {
                    matchingEnds.add(end);
                }
            }
            if (matchingEnds.size() != 1) {
                throw new IllegalStateException("Sequence contains no or more than one matching element");
            }
            matchingEnds.get(0).setAttributeValue(w("id"), id);
            start.setAttributeValue(w("id"), id);
            start.setAttributeValue(w("name"), newName);
            if (renamed.putIfAbsent(oldName, newName) != null) {
                throw new IllegalArgumentException("An item with the same key has already been added. Key: " + oldName);
            }
        }
        for (XElement link : clone.descendantsAndSelf(w("hyperlink"))) {
            String anchor = link.attributeValue(w("anchor"));
            if (anchor != null && renamed.containsKey(anchor)) {
                link.setAttributeValue(w("anchor"), renamed.get(anchor));
            }
        }
        for (XElement node : clone.descendantsAndSelf()) {
            if (node.name().equals(WP.name("docPr")) || node.name().localName().equals("cNvPr")) {
                node.setAttributeValue(XName.of("id"), Integer.toString(context.nextDrawingId()));
            }
        }
        for (XElement contentControl : clone.descendantsAndSelf(w("sdt"))) {
            XElement sdtPr = contentControl.element(w("sdtPr"));
            XElement id = sdtPr != null ? sdtPr.element(w("id")) : null;
            if (id != null) {
                id.setAttributeValue(w("val"), Integer.toString(context.nextSdtId()));
            }
        }
        for (XElement revision : clone.descendantsAndSelf()) {
            if (isRevision(revision) && revision.attribute(w("id")) != null) {
                revision.setAttributeValue(w("id"), Integer.toString(context.nextRevisionId()));
            }
        }
        for (XElement reference : clone.descendantsAndSelf()) {
            if (!reference.name().equals(w("footnoteReference")) && !reference.name().equals(w("endnoteReference"))) {
                continue;
            }

            boolean endnote = reference.name().equals(w("endnoteReference"));
            Integer sourceId = NetFormat.tryParseInt(reference.attributeValue(w("id")));
            if (sourceId == null) {
                continue;
            }

            Set<Integer> safe = endnote ? safeEndnoteIds : safeFootnoteIds;
            if (!safe.contains(sourceId)) {
                report("DOCX: the note '" + sourceId + "' in a repeated region contains content that cannot be duplicated; the reference remains shared.");
                continue;
            }

            int newId = endnote ? context.nextEndnoteId() : context.nextFootnoteId();
            reference.setAttributeValue(w("id"), Integer.toString(newId));
            noteClones.add(new NoteClone(endnote, sourceId, newId));
        }

        Map<Integer, Integer> commentIds = new HashMap<>();
        for (XElement node : new ArrayList<>(clone.descendants())) {
            if (!node.name().equals(w("commentReference")) && !node.name().equals(w("commentRangeStart")) && !node.name().equals(w("commentRangeEnd"))) {
                continue;
            }
            Integer sourceId = NetFormat.tryParseInt(node.attributeValue(w("id")));
            if (sourceId == null) {
                continue;
            }

            if (!safeCommentIds.contains(sourceId)) {
                report("DOCX: the comment '" + sourceId + "' in a repeated region cannot be duplicated; it remains shared.");
                continue;
            }

            Integer newId = commentIds.get(sourceId);
            if (newId == null) {
                newId = context.nextCommentId();
                commentIds.put(sourceId, newId);
                commentClones.add(new CommentClone(sourceId, newId));
            }
            node.setAttributeValue(w("id"), Integer.toString(newId));
        }
    }

    private String uniqueBookmarkName(String original) {
        int number = bookmarkSuffixes.getOrDefault(original, 2);
        while (number < Integer.MAX_VALUE) {
            String suffix = "_" + (number++);
            int length = Math.min(original.length(), 40 - suffix.length());
            if (length > 0 && Character.isHighSurrogate(original.charAt(length - 1))) {
                length--;
            }
            String candidate = original.substring(0, length) + suffix;
            if (bookmarkNames.add(candidate)) {
                bookmarkSuffixes.put(original, number);
                return candidate;
            }
        }
        throw new DocumentValidationException("DOCX: no bookmark name is available.");
    }

    private static void removeParagraphIds(XElement clone) {
        XNamespace word2010 = XNamespace.get(DocxConstants.WORD2010_NAMESPACE);
        for (XElement paragraph : clone.descendantsAndSelf(w("p"))) {
            removeAttribute(paragraph, word2010.name("paraId"));
            removeAttribute(paragraph, word2010.name("textId"));
        }
    }

    private static void removeAttribute(XElement element, XName name) {
        if (element.attribute(name) != null) {
            element.attribute(name).remove();
        }
    }

    /** Joins placeholders that Word split over several runs, so rows and markers are found. */
    private static void joinSplitPlaceholders(XElement body) {
        for (XElement paragraph : body.descendants(w("p"))) {
            List<XElement> nodes = paragraph.descendants(w("t"));
            if (nodes.size() < 2) {
                continue;
            }

            String[] values = new String[nodes.size()];
            for (int i = 0; i < values.length; i++) {
                values[i] = nodes.get(i).value();
            }
            if (!TemplatePlaceholders.joinSplitPlaceholders(values)) {
                continue;
            }

            for (int index = 0; index < nodes.size(); index++) {
                if (!nodes.get(index).value().equals(values[index])) {
                    nodes.get(index).setValue(values[index]);
                    nodes.get(index).setAttributeValue(XML.name("space"), "preserve");
                }
            }
        }
    }

    /** Repeats the table row containing a row-repeat placeholder (AB03). */
    private void expandRepeats(XElement body) {
        for (Map.Entry<String, List<Map<String, String>>> repeat : repeats.entrySet()) {
            String placeholder = repeat.getKey();
            List<Map<String, String>> rows = repeat.getValue();
            String marker = DocumentTemplate.marker(placeholder);
            for (XElement row : new ArrayList<>(body.descendants(w("tr")))) {
                if (TemplateRegionExpander.containsProtected(row)) {
                    continue;
                }

                boolean hasMarker = false;
                for (XElement text : row.descendants(w("t"))) {
                    if (firstAncestor(text, w("tr")) == row && text.value().contains(marker)) {
                        hasMarker = true;
                        break;
                    }
                }
                if (!hasMarker) {
                    continue;
                }

                if (rows.size() > 1 && (unsafeToClone(row, false) || !bookmarksPaired(List.of(row)))) {
                    report("DOCX: repeated row '" + placeholder + "' contains content that cannot safely be duplicated; it is left unchanged.");
                    TemplateRegionExpander.protect(row);
                    continue;
                }

                List<XElement> clones = new ArrayList<>();
                for (Map<String, String> data : rows) {
                    clones.add(cloneRow(row, marker, data));
                }
                for (int i = 1; i < clones.size(); i++) {
                    prepareAdditionalClone(clones.get(i));
                }
                row.replaceWith(clones);
            }
        }
    }

    /** Makes a data value safe for XML and keeps it opaque until binding has finished. */
    private String protectValue(String value) {
        return literalValues.protect(XmlText.clean(value, context.xmlBehavior));
    }

    private XElement cloneRow(XElement row, String marker, Map<String, String> data) {
        budget.charge(TemplateTextBudget.sizeOf(row));
        Map<String, String> ordinal = new HashMap<>(data); // placeholder names are ordinal
        XElement clone = new XElement(row);
        for (XElement text : new ArrayList<>(clone.descendants(w("t")))) {
            long before = literalValues.restoredLength(text.value());
            text.setValue(TemplatePlaceholders.replaceFields(text.value(), marker, ordinal, this::protectValue));
            budget.charge(Math.max(0, literalValues.restoredLength(text.value()) - before));
            text.setAttributeValue(XML.name("space"), "preserve");
        }
        return clone;
    }

    /** Appends blocks at the end of the body (before the closing {@code w:sectPr}). */
    void append(XDocument document, List<Block> blocks) {
        if (blocks.isEmpty()) {
            return;
        }

        XElement body = body(document);
        List<XElement> generated = generateBlocks(blocks, null, null);
        if (generated.isEmpty()) {
            return;
        }

        List<XElement> sectPrs = body.elements(w("sectPr"));
        XElement sectionProperties = sectPrs.isEmpty() ? null : sectPrs.get(sectPrs.size() - 1);
        if (sectionProperties != null) {
            for (XElement element : generated) {
                sectionProperties.addBeforeSelf(element);
            }
        } else {
            body.add(generated);
        }
    }

    private static XElement body(XDocument document) {
        XElement body = document.root() != null ? document.root().element(w("body")) : null;
        if (body == null) {
            throw new DocumentValidationException("The DOCX template contains no w:body.");
        }
        return body;
    }

    private record Operation(int start, int end, String name) {}

    /** Binds the placeholders of a paragraph. */
    private void bindParagraph(XElement paragraph, Map<String, TemplateContent> bindings, Set<String> found) {
        List<XElement> textNodes = paragraph.descendants(w("t"));
        if (textNodes.isEmpty()) {
            return;
        }

        List<String> values = new ArrayList<>();
        StringBuilder builder = new StringBuilder();
        for (XElement node : textNodes) {
            values.add(node.value());
            builder.append(node.value());
        }
        TemplateTextCuts cuts = new TemplateTextCuts(values);
        String text = builder.toString();
        reportUnsetConditions(text);
        TemplatePlaceholders.Resolution resolution = TemplatePlaceholders.resolve(text, conditions);
        List<TemplatePlaceholders.Range> deletions = resolution.deletions();
        List<TemplatePlaceholders.Match> matches = resolution.placeholders();
        if (deletions.isEmpty() && matches.isEmpty()) {
            return;
        }

        // whole-paragraph placeholder: exactly one placeholder and otherwise only whitespace.
        if (deletions.isEmpty() && matches.size() == 1) {
            TemplatePlaceholders.Match match = matches.get(0);
            TemplateContent content = bindings.get(match.name());
            if (NetChar.isNullOrWhiteSpace(text.substring(0, match.start())) && NetChar.isNullOrWhiteSpace(text.substring(match.end()))
                    && content != null && content.kind() == TemplateContentKind.BLOCK) {
                replaceParagraph(paragraph, content.blocks());
                found.add(match.name());
                return;
            }
        }

        // Inline and conditional deletions from right to left so that the offsets remain valid.
        List<Operation> operations = new ArrayList<>();
        for (TemplatePlaceholders.Range deletion : deletions) {
            operations.add(new Operation(deletion.start(), deletion.end(), null));
        }
        for (TemplatePlaceholders.Match match : matches) {
            operations.add(new Operation(match.start(), match.end(), match.name()));
        }
        // shortcut: .NET's List.Sort is unstable, this sort is stable; they differ only for equal starts, which a deletion and a placeholder never share.
        operations.sort(Comparator.comparingInt(Operation::start).reversed());

        for (Operation operation : operations) {
            if (operation.name() == null) {
                replaceInline(textNodes, cuts, operation.start(), operation.end(), List.of());
                continue;
            }

            TemplateContent content = bindings.get(operation.name());
            if (content == null) {
                report("DOCX: placeholder '{{" + operation.name() + "}}' is unbound and remains.");
                continue;
            }

            if (content.kind() == TemplateContentKind.BLOCK) {
                report("DOCX: placeholder '{{" + operation.name() + "}}' shares a paragraph with other text; block content is omitted.");
                continue;
            }

            replaceInline(textNodes, cuts, operation.start(), operation.end(), content.inlines());
            found.add(operation.name());
        }

        cuts.apply((index, value) -> {
            textNodes.get(index).setValue(value);
            if (needsSpacePreservation(value)) {
                textNodes.get(index).setAttributeValue(XML.name("space"), "preserve"); // a cut can leave a space at the end
            }
        });
    }

    private void replaceParagraph(XElement paragraph, List<Block> blocks) {
        XElement paragraphProperties = paragraph.element(w("pPr"));
        List<XElement> runs = paragraph.descendants(w("r"));
        XElement runProperties = runs.isEmpty() ? null : runs.get(0).element(w("rPr"));
        List<XElement> generated = generateBlocks(blocks, paragraphProperties, runProperties);

        // A paragraph with a section break (pPr/sectPr) is preserved; the content before it.
        if (paragraphProperties != null && paragraphProperties.element(w("sectPr")) != null) {
            for (XElement element : generated) {
                element.remove();
                paragraph.addBeforeSelf(element);
            }

            for (XElement textNode : paragraph.descendants(w("t"))) {
                textNode.setValue("");
            }

            report("DOCX: a section break in the template paragraph is preserved; the content is placed before it.");
            return;
        }

        XElement parent = paragraph.parent();
        if (parent == null) {
            throw new DocumentValidationException("DOCX: placeholder paragraph without a parent element.");
        }

        for (XElement element : generated) {
            element.remove();
            paragraph.addBeforeSelf(element);
        }

        // A table cell must end with a paragraph.
        if (parent.name().equals(w("tc")) && (generated.isEmpty() || !generated.get(generated.size() - 1).name().equals(w("p")))) {
            paragraph.addBeforeSelf(new XElement(w("p")));
        }

        paragraph.remove();
    }

    private void replaceInline(List<XElement> textNodes, TemplateTextCuts cuts, int start, int end, List<Inline> inlines) {
        TemplateTextCuts.Cut cut = cuts.cut(start, end);
        XElement anchorRun = textNodes.get(cut.first()).parent();
        XElement baseRunProperties = anchorRun.element(w("rPr"));

        XElement insertAfter = anchorRun;
        for (XElement run : generateInlines(inlines, baseRunProperties)) {
            // Assigned nodes would be cloned on insertion; detach them first.
            run.remove();
            insertAfter.addAfterSelf(run);
            insertAfter = run;
        }

        if (!cut.suffix().isEmpty()) {
            insertAfter.addAfterSelf(createTextRun(baseRunProperties, cut.suffix()));
        }
    }

    private static List<XElement> elementsOf(List<XNode> nodes) {
        List<XElement> result = new ArrayList<>();
        for (XNode node : nodes) {
            if (node instanceof XElement element) {
                result.add(element);
            }
        }
        return result;
    }

    private long sizeOf(List<XElement> fragment) {
        long total = 0;
        for (XElement element : fragment) {
            total += TemplateTextBudget.sizeOf(element);
        }
        return total;
    }

    private List<XElement> generateInlines(List<Inline> inlines, XElement baseRunProperties) {
        List<XElement> fragment = elementsOf(XmlFragment.write(writer -> {
            for (Inline inline : inlines) {
                DocxPackageBuilder.writeInline(writer, inline, context);
            }
        }, FRAGMENT_NAMESPACES));
        budget.charge(sizeOf(fragment));

        for (XElement run : fragment) {
            if (run.name().equals(w("r"))) {
                mergeProperties(run, baseRunProperties, RUN_PROPERTY_ORDER, "rPr", true);
            }
        }
        return fragment;
    }

    private List<XElement> generateBlocks(List<Block> blocks, XElement baseParagraphProperties, XElement baseRunProperties) {
        Consumer<XmlWriter> write = writer -> {
            for (Block block : blocks) {
                DocxPackageBuilder.writeBlock(writer, block, contentWidth, context);
            }
        };
        List<XElement> fragment = elementsOf(XmlFragment.write(write, FRAGMENT_NAMESPACES));
        budget.charge(sizeOf(fragment));

        for (XElement element : fragment) {
            if (element.name().equals(w("p"))) {
                mergeProperties(element, baseParagraphProperties, PARAGRAPH_PROPERTY_ORDER, "pPr", true);
                if (baseRunProperties != null) {
                    for (XElement run : element.elements(w("r"))) {
                        mergeProperties(run, baseRunProperties, RUN_PROPERTY_ORDER, "rPr", true);
                    }
                }
            }
            // table cells do not inherit the template's paragraph style.
        }
        return fragment;
    }

    private static XElement createTextRun(XElement baseRunProperties, String text) {
        XElement run = new XElement(w("r"));
        if (baseRunProperties != null) {
            run.add(new XElement(baseRunProperties));
        }

        XElement textElement = new XElement(w("t"), text);
        if (needsSpacePreservation(text)) {
            textElement.setAttributeValue(XML.name("space"), "preserve");
        }
        run.add(textElement);
        return run;
    }

    private static boolean needsSpacePreservation(String text) {
        if (text.isEmpty()) {
            return false;
        }
        if (NetChar.isWhiteSpace(text.charAt(0)) || NetChar.isWhiteSpace(text.charAt(text.length() - 1))) {
            return true;
        }
        return text.indexOf('\t') >= 0 || text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0;
    }

    /**
     * Merges elements of a property group ({@code pPr}/{@code rPr}): the base supplies missing properties, the
     * generated content wins, and the order follows the schema (CT_PPr/CT_RPr).
     */
    private static void mergeProperties(XElement element, XElement baseProperties, List<String> order, String containerName, boolean addFirst) {
        if (baseProperties == null) {
            return;
        }

        XElement container = element.element(w(containerName));
        if (container == null) {
            container = new XElement(w(containerName));
            if (addFirst) {
                element.addFirst(container);
            } else {
                element.add(container);
            }
            container = element.element(w(containerName));
        }

        for (XElement property : baseProperties.elements()) {
            if (container.elements(property.name()).isEmpty()) {
                container.add(new XElement(property));
            }
        }

        List<XElement> ordered = new ArrayList<>(container.elements());
        ordered.sort(Comparator.comparingInt(child -> orderOf(order, child.name().localName())));
        container.removeNodes();
        container.add(ordered);
    }

    private static int orderOf(List<String> order, String localName) {
        int index = order.indexOf(localName);
        return index < 0 ? Integer.MAX_VALUE : index;
    }

    private void expandBlockConditions(XElement container) {
        TemplateBlockConditions.apply(
                new ArrayList<>(container.elements()),
                DocxTemplateBinder::textOf,
                element -> element.name().equals(w("p")),
                (element, text) -> {
                    if (element.name().equals(w("tbl"))) {
                        expandBlockConditionsInTable(element);
                    } else if (element.name().equals(w("p")) && text.equals("{{EndIf}}")) {
                        report("DOCX: {{EndIf}} without a matching {{If}} is ignored.");
                    }
                    return false;
                },
                this::reportUnclosedCondition,
                this::conditionValue,
                null,
                this::keepSectionBreak);
    }

    private void expandBlockConditionsInTable(XElement table) {
        TemplateBlockConditions.apply(
                new ArrayList<>(table.elements(w("tr"))),
                DocxTemplateBinder::textOf,
                row -> true,
                (row, text) -> {
                    for (XElement cell : row.elements(w("tc"))) {
                        expandBlockConditions(cell);
                    }
                    return false;
                },
                this::reportUnclosedCondition,
                this::conditionValue,
                null,
                null);
    }

    /** A section break inside a removed condition stays: its removal would merge two sections. */
    private boolean keepSectionBreak(XElement element) {
        XElement pPr = element.element(w("pPr"));
        if (pPr == null || pPr.element(w("sectPr")) == null) {
            return false;
        }

        for (XNode node : new ArrayList<>(element.nodes())) {
            if (!(node instanceof XElement child) || !child.name().equals(w("pPr"))) {
                node.remove();
            }
        }
        report("DOCX: a section break inside a removed condition is kept.");
        return true;
    }

    /** Removes tables without rows; a table cell has to end with a paragraph (ECMA-376). */
    private void removeEmptyTablesAndCloseCells(XElement body) {
        Set<XElement> empty = Collections.newSetFromMap(new IdentityHashMap<>());
        for (XElement table : body.descendants(w("tbl"))) {
            if (table.descendants(w("tr")).isEmpty()) {
                empty.add(table);
            }
        }
        if (!empty.isEmpty()) {
            TemplateBlockConditions.remove(empty);
            report("DOCX: a table without rows after binding is removed.");
        }

        for (XElement cell : body.descendants(w("tc"))) {
            List<XElement> children = cell.elements();
            XName last = children.isEmpty() ? null : children.get(children.size() - 1).name();
            if (!w("p").equals(last) && !w("sdt").equals(last)) {
                cell.add(new XElement(w("p")));
            }
        }
    }

    private void reportUnclosedCondition(String condition) {
        report("DOCX: condition '{{If:" + condition + "}}' is not closed; the marker is ignored.");
    }

    private boolean conditionValue(String condition) {
        Boolean value = conditions.get(condition);
        if (value != null) {
            return value;
        }

        if (reported.add("condition:" + condition)) {
            report("DOCX: condition '{{If:" + condition + "}}' is not set; false is used.");
        }
        return false;
    }

    private static String textOf(XElement element) {
        StringBuilder text = new StringBuilder();
        for (XElement t : element.descendants(w("t"))) {
            text.append(t.value());
        }
        return text.toString();
    }

    private void reportUnsetConditions(String text) {
        for (TemplatePlaceholders.Match match : TemplatePlaceholders.find(text)) {
            String name = match.name();
            if (!name.startsWith("If:") && !name.startsWith("If ")) {
                continue;
            }

            String condition = NetText.trim(name.substring(3));
            if (!condition.isEmpty() && !conditions.containsKey(condition) && reported.add("condition:" + condition)) {
                report("DOCX: condition '{{If:" + condition + "}}' is not set; false is used.");
            }
        }
    }

    private void report(String message) {
        if (reported.add(message)) {
            handler.report(message);
        }
    }
}
