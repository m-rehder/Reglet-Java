package com.maganati.reglet.examples;

import com.sun.source.doctree.DocCommentTree;
import com.sun.source.doctree.DocTree;
import com.sun.source.doctree.EntityTree;
import com.sun.source.doctree.LinkTree;
import com.sun.source.doctree.LiteralTree;
import com.sun.source.doctree.TextTree;
import com.sun.source.util.DocTrees;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.ModuleElement;
import javax.lang.model.element.PackageElement;
import javax.lang.model.element.RecordComponentElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.TypeParameterElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Elements;
import jdk.javadoc.doclet.Doclet;
import jdk.javadoc.doclet.DocletEnvironment;
import jdk.javadoc.doclet.Reporter;

/**
 * A doclet that writes a compact, grep-friendly Markdown reference of the public API: one line per member, with its Java
 * signature and the first paragraph of its Javadoc (the Java counterpart of the .NET tool {@code tools/ApiReference}).
 * {@link ApiReferenceTest} runs it and compares the result with {@code docs/api-reference.md}.
 */
public final class ApiReference implements Doclet {
    /** The modules in the order of the reference, with their Maven names. */
    static final List<String[]> MODULES = List.of(
        new String[] {"reglet", "com.maganati.reglet"},
        new String[] {"reglet-core", "com.maganati.reglet.core"},
        new String[] {"reglet-docx", "com.maganati.reglet.docx"},
        new String[] {"reglet-odt", "com.maganati.reglet.odt"},
        new String[] {"reglet-markdown", "com.maganati.reglet.markdown"},
        new String[] {"reglet-rtf", "com.maganati.reglet.rtf"},
        new String[] {"reglet-doc", "com.maganati.reglet.doc"},
        new String[] {"reglet-pdf", "com.maganati.reglet.pdf"},
        new String[] {"reglet-imaging", "com.maganati.reglet.imaging"},
        new String[] {"reglet-css", "com.maganati.reglet.css"},
        new String[] {"reglet-html", "com.maganati.reglet.html"},
        new String[] {"reglet-fonts", "com.maganati.reglet.fonts"},
        new String[] {"reglet-hyphenation", "com.maganati.reglet.hyphenation"},
        new String[] {"reglet-xlsx", "com.maganati.reglet.xlsx"},
        new String[] {"reglet-ods", "com.maganati.reglet.ods"},
        new String[] {"reglet-validation", "com.maganati.reglet.validation"});

    private static final String HEADER = """
        # Reglet API reference

        Generated from the public API and its Javadoc; do not edit by hand. Regenerate with
        `mvn -o test -pl reglet-examples -am -Dtest=ApiReferenceTest -Dsurefire.failIfNoSpecifiedTests=false -Dapi.write=true`.

        Layout, so that it can be searched line by line: `## <module>`, `### <package>`,
        `#### <type>` with its declaration, then one line per member: `- <signature> — <summary>`.
        Members inherited from a base type are listed under that base type; record components are in the
        declaration and read with an accessor of the same name. Start with `DocumentWriter` (write a
        `PortableDocument` as DOCX/ODT/PDF/HTML) and `DocumentReader` (read one); build documents with
        `PortableDocument.create()` (a `PortableDocumentBuilder`). Properties are read with `x()` and changed with
        `withX(value)`, which returns a copy. Lengths are `Length` values (see docs/units.md).
        Examples: docs/examples.md; guide: docs/guide.md.
        """;

    private String output;
    private DocTrees trees;
    private Elements elements;
    private int count;

    @Override
    public void init(Locale locale, Reporter reporter) {}

    @Override
    public String getName() {
        return "ApiReference";
    }

    @Override
    public Set<? extends Option> getSupportedOptions() {
        return Set.of(new Option() {
            @Override
            public int getArgumentCount() {
                return 1;
            }

            @Override
            public String getDescription() {
                return "the Markdown file to write";
            }

            @Override
            public Kind getKind() {
                return Kind.STANDARD;
            }

            @Override
            public List<String> getNames() {
                return List.of("--output");
            }

            @Override
            public String getParameters() {
                return "<file>";
            }

            @Override
            public boolean process(String option, List<String> arguments) {
                output = arguments.get(0);
                return true;
            }
        });
    }

    @Override
    public SourceVersion getSupportedSourceVersion() {
        return SourceVersion.latest();
    }

    @Override
    public boolean run(DocletEnvironment environment) {
        trees = environment.getDocTrees();
        elements = environment.getElementUtils();
        StringBuilder text = new StringBuilder(HEADER);
        for (String[] module : MODULES) {
            ModuleElement element = elements.getModuleElement(module[1]);
            text.append("\n## ").append(module[0]).append('\n');
            List<PackageElement> packages = element.getEnclosedElements().stream()
                .map(PackageElement.class::cast)
                .filter(environment::isIncluded)
                .filter(ApiReference::isPublicPackage)
                .sorted(Comparator.comparing(p -> p.getQualifiedName().toString()))
                .toList();
            for (PackageElement pkg : packages) {
                text.append("\n### ").append(pkg.getQualifiedName()).append('\n');
                List<TypeElement> types = new ArrayList<>();
                pkg.getEnclosedElements().stream().map(TypeElement.class::cast).forEach(type -> collect(type, types));
                types.sort(Comparator.comparing(ApiReference::displayName));
                for (TypeElement type : types) {
                    writeType(type, text);
                }
            }
        }
        try {
            Files.writeString(Path.of(output), text.toString(), StandardCharsets.UTF_8);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
        return true;
    }

    /** Packages a module exports to everyone; the internal ones are exported only to its sibling modules. */
    private static boolean isPublicPackage(PackageElement pkg) {
        ModuleElement module = (ModuleElement) pkg.getEnclosingElement();
        return module.getDirectives().stream()
            .filter(directive -> directive instanceof ModuleElement.ExportsDirective)
            .map(ModuleElement.ExportsDirective.class::cast)
            .anyMatch(exports -> exports.getPackage().equals(pkg) && exports.getTargetModules() == null);
    }

    private static void collect(TypeElement type, List<TypeElement> into) {
        if (!type.getModifiers().contains(Modifier.PUBLIC)) {
            return;
        }
        into.add(type);
        type.getEnclosedElements().stream().filter(e -> e instanceof TypeElement).map(TypeElement.class::cast).forEach(nested -> collect(nested, into));
    }

    private static String displayName(TypeElement type) {
        String name = type.getSimpleName().toString();
        return type.getEnclosingElement() instanceof TypeElement outer ? displayName(outer) + "." + name : name;
    }

    private void writeType(TypeElement type, StringBuilder text) {
        count++;
        text.append("\n#### ").append(displayName(type)).append("\n\n`").append(declaration(type)).append('`');
        String summary = summary(type);
        text.append(summary.isEmpty() ? "\n\n" : " — " + summary + "\n\n");
        List<Element> members = type.getEnclosedElements().stream().filter(this::isVisibleMember).collect(Collectors.toCollection(ArrayList::new));
        for (Element member : members) {
            if (member.getKind() == ElementKind.ENUM_CONSTANT) {
                line(text, member.getSimpleName().toString(), member);
            }
        }
        for (Element member : members) {
            if (member.getKind() == ElementKind.CONSTRUCTOR) {
                line(text, "new " + type.getSimpleName() + "(" + parameters((ExecutableElement) member) + ")" + throwsClause((ExecutableElement) member), member);
            }
        }
        for (Element member : members) {
            if (member.getKind() == ElementKind.FIELD) {
                line(text, modifiers(member) + simple(member.asType()) + " " + member.getSimpleName(), member);
            }
        }
        members.stream().filter(member -> member.getKind() == ElementKind.METHOD)
            .map(ExecutableElement.class::cast)
            .sorted(Comparator.comparing((ExecutableElement method) -> method.getSimpleName().toString()).thenComparing(this::parameters))
            .forEach(method -> line(text, modifiers(method) + typeParameters(method.getTypeParameters()) + simple(method.getReturnType()) + " "
                + method.getSimpleName() + "(" + parameters(method) + ")" + throwsClause(method), method));
    }

    private boolean isVisibleMember(Element member) {
        if (!member.getModifiers().contains(Modifier.PUBLIC) && !member.getModifiers().contains(Modifier.PROTECTED)) {
            return false;
        }
        if (member.getKind() == ElementKind.ENUM_CONSTANT) {
            return true;
        }
        // Compiler-made members (enum values/valueOf, record accessors, equals, hashCode, toString) say nothing new.
        return elements.getOrigin(member) == Elements.Origin.EXPLICIT
            && !(member instanceof ExecutableElement method && isObjectMethod(method));
    }

    private static boolean isObjectMethod(ExecutableElement method) {
        String name = method.getSimpleName().toString();
        boolean enumMethod = method.getEnclosingElement().getKind() == ElementKind.ENUM && method.getModifiers().contains(Modifier.STATIC)
            && (name.equals("values") && method.getParameters().isEmpty() || name.equals("valueOf") && method.getParameters().size() == 1);
        return enumMethod || method.getParameters().isEmpty() && (name.equals("hashCode") || name.equals("toString"))
            || name.equals("equals") && method.getParameters().size() == 1;
    }

    private void line(StringBuilder text, String signature, Element element) {
        count++;
        String summary = summary(element);
        text.append("- `").append(signature).append('`').append(summary.isEmpty() ? "" : " — " + summary).append('\n');
    }

    private static String declaration(TypeElement type) {
        StringBuilder text = new StringBuilder();
        Set<Modifier> modifiers = type.getModifiers();
        ElementKind kind = type.getKind();
        if (modifiers.contains(Modifier.ABSTRACT) && kind == ElementKind.CLASS) {
            text.append("abstract ");
        }
        if (modifiers.contains(Modifier.SEALED)) {
            text.append("sealed ");
        }
        if (modifiers.contains(Modifier.FINAL) && kind == ElementKind.CLASS) {
            text.append("final ");
        }
        if (modifiers.contains(Modifier.STATIC) && type.getEnclosingElement() instanceof TypeElement && kind == ElementKind.CLASS) {
            text.append("static ");
        }
        text.append(switch (kind) {
            case ENUM -> "enum";
            case INTERFACE -> "interface";
            case ANNOTATION_TYPE -> "@interface";
            case RECORD -> "record";
            default -> "class";
        }).append(' ').append(type.getSimpleName()).append(typeParameters(type.getTypeParameters()).stripTrailing());
        if (kind == ElementKind.RECORD) {
            text.append('(').append(type.getRecordComponents().stream()
                .map((RecordComponentElement component) -> simple(component.asType()) + " " + component.getSimpleName())
                .collect(Collectors.joining(", "))).append(')');
        }
        TypeMirror superclass = type.getSuperclass();
        if (kind == ElementKind.CLASS && superclass.getKind() == TypeKind.DECLARED && !superclass.toString().equals("java.lang.Object")) {
            text.append(" extends ").append(simple(superclass));
        }
        List<? extends TypeMirror> interfaces = type.getInterfaces().stream().filter(ApiReference::isVisible).toList();
        if (!interfaces.isEmpty()) {
            text.append(kind == ElementKind.INTERFACE ? " extends " : " implements ")
                .append(interfaces.stream().map(ApiReference::simple).collect(Collectors.joining(", ")));
        }
        return text.toString();
    }

    /** An interface outside the internal packages (C# IsVisible). */
    private static boolean isVisible(TypeMirror type) {
        Element element = ((DeclaredType) type).asElement();
        while (!(element instanceof PackageElement)) {
            element = element.getEnclosingElement();
        }
        return isPublicPackage((PackageElement) element);
    }

    private static String typeParameters(List<? extends TypeParameterElement> parameters) {
        if (parameters.isEmpty()) {
            return "";
        }
        return "<" + parameters.stream().map(parameter -> {
            String bounds = parameter.getBounds().stream().filter(bound -> !bound.toString().equals("java.lang.Object"))
                .map(ApiReference::simple).collect(Collectors.joining(" & "));
            return parameter.getSimpleName() + (bounds.isEmpty() ? "" : " extends " + bounds);
        }).collect(Collectors.joining(", ")) + "> ";
    }

    private static String modifiers(Element member) {
        Set<Modifier> modifiers = member.getModifiers();
        StringBuilder text = new StringBuilder();
        if (modifiers.contains(Modifier.PROTECTED)) {
            text.append("protected ");
        }
        if (modifiers.contains(Modifier.STATIC)) {
            text.append("static ");
        }
        if (modifiers.contains(Modifier.ABSTRACT) && member.getEnclosingElement().getKind() != ElementKind.INTERFACE) {
            text.append("abstract ");
        }
        if (modifiers.contains(Modifier.DEFAULT)) {
            text.append("default ");
        }
        if (member.getKind() == ElementKind.FIELD && modifiers.contains(Modifier.FINAL)) {
            text.append("final ");
        }
        return text.toString();
    }

    private static String throwsClause(ExecutableElement method) {
        return method.getThrownTypes().isEmpty() ? ""
            : " throws " + method.getThrownTypes().stream().map(ApiReference::simple).collect(Collectors.joining(", "));
    }

    private String parameters(ExecutableElement method) {
        List<? extends VariableElement> parameters = method.getParameters();
        List<String> text = new ArrayList<>();
        for (int index = 0; index < parameters.size(); index++) {
            String type = simple(parameters.get(index).asType());
            if (method.isVarArgs() && index == parameters.size() - 1 && type.endsWith("[]")) {
                type = type.substring(0, type.length() - 2) + "...";
            }
            text.add(type + " " + parameters.get(index).getSimpleName());
        }
        return String.join(", ", text);
    }

    /** A type without package names: {@code java.util.List<com.maganati.reglet.Block>} becomes {@code List<Block>}. */
    static String simple(TypeMirror type) {
        return type.toString().replaceAll("\\b(?:[a-z_][a-z0-9_]*\\.)+(?=[A-Z])", "").replaceAll("@\\S+ ", "").replaceAll(",(?=\\S)", ", ");
    }

    /** The first paragraph of the Javadoc as plain Markdown text. */
    private String summary(Element element) {
        DocCommentTree comment = trees.getDocCommentTree(element);
        if (comment == null) {
            return "";
        }
        StringBuilder text = new StringBuilder();
        for (DocTree tree : comment.getFullBody()) {
            if (tree.getKind() == DocTree.Kind.START_ELEMENT && tree.toString().toLowerCase(Locale.ROOT).startsWith("<p")
                && !text.toString().isBlank()) {
                break; // the first paragraph only
            }
            render(tree, text);
        }
        return text.toString().replaceAll("\\s+", " ").strip();
    }

    private static void render(DocTree tree, StringBuilder text) {
        switch (tree.getKind()) {
            case TEXT -> text.append(((TextTree) tree).getBody());
            case CODE -> text.append('`').append(((LiteralTree) tree).getBody().getBody()).append('`');
            case LITERAL -> text.append(((LiteralTree) tree).getBody().getBody());
            case LINK, LINK_PLAIN -> {
                LinkTree link = (LinkTree) tree;
                if (!link.getLabel().isEmpty()) {
                    link.getLabel().forEach(label -> render(label, text));
                } else {
                    String reference = link.getReference().getSignature();
                    reference = reference.startsWith("#") ? reference.substring(1) : reference.replace('#', '.');
                    text.append('`').append(reference).append('`');
                }
            }
            case ENTITY -> {
                String name = ((EntityTree) tree).getName().toString();
                text.append(switch (name) {
                    case "lt" -> "<";
                    case "gt" -> ">";
                    case "amp" -> "&";
                    case "nbsp" -> " ";
                    case "quot" -> "\"";
                    default -> "&" + name + ";";
                });
            }
            case START_ELEMENT, END_ELEMENT -> {
                // HTML markup is left out.
            }
            default -> text.append(tree);
        }
    }

    /** The number of entries of the last run (types and members). */
    int count() {
        return count;
    }
}
