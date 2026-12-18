package com.github.mkram17.bazaarutils.build;

import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.tasks.InputDirectory;
import org.gradle.api.tasks.OutputDirectory;
import org.gradle.api.tasks.TaskAction;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

public abstract class ModuleRegistryGeneratingTask extends DefaultTask {
    private static final Pattern AUTO_COLLECT = Pattern.compile("@AutoCollect\\(\"([^\"]+)\"\\)");
    private static final Pattern ANNOTATION_DECL = Pattern.compile("@interface\\s+(\\w+)");
    private static final Pattern PACKAGE = Pattern.compile("^\\s*package\\s+([\\w.]+)\\s*;", Pattern.MULTILINE);
    private static final Pattern IMPORT = Pattern.compile("^\\s*import\\s+([\\w.]+?)(\\.\\*)?\\s*;", Pattern.MULTILINE);

    private static final Pattern TYPE_DECL = Pattern.compile(
            "(?:public\\s+)?(?:protected\\s+)?(?:private\\s+)?(?:static\\s+)?(?:final\\s+)?(?:abstract\\s+)?"
                    + "(?:sealed\\s+|non-sealed\\s+)?(?<![\\w.@$])(class|interface|record|enum)\\s+(\\w+)");

    private static final String MODIFIER = "(?:public|protected|private|static|final|transient|volatile)";
    private static final String NOT_A_TYPE = "(?!(?:public|protected|private|static|final|transient|volatile|abstract"
            + "|synchronized|native|default|sealed|class|interface|enum|record)\\b)";

    /**
     * A field declaration: modifiers (either order), optional type-use annotations, a generic and/or
     * array type, the field name, and its {@code =} or {@code ;} terminator.
     */
    private static final Pattern FIELD_DECL = Pattern.compile(
            "(?<![\\w.@$])((?:" + MODIFIER + "\\s+)+)"
                    + "((?:@\\w+(?:\\([^)]*\\))?\\s+)*)"
                    + NOT_A_TYPE + "([A-Za-z_$][\\w$.]*(?:\\s*<[^;=]+>)?(?:\\s*\\[\\s*\\])*)\\s+(\\w+)\\s*[=;]");

    private static final Pattern TYPE_TOKEN = Pattern.compile("[A-Za-z_$][\\w$]*(?:\\s*\\.\\s*[A-Za-z_$][\\w$]*)*");
    private static final Set<String> TYPE_KEYWORDS = Set.of("extends", "super");

    @InputDirectory
    public abstract DirectoryProperty getSourcesDir();

    @OutputDirectory
    public abstract DirectoryProperty getOutputDir();

    @TaskAction
    public void generate() throws IOException {
        Path sourcesDir = getSourcesDir().get().getAsFile().toPath();

        List<ParsedSource> sources = parseSources(sourcesDir);
        Map<String, Set<String>> packageTopLevelTypes = indexTopLevelTypes(sources);

        Map<String, String> annotationToList = discoverAutoCollectAnnotations(sources);
        getLogger().lifecycle("Discovered @AutoCollect annotations: {}", annotationToList);

        Map<String, List<Entry>> grouped = collectAnnotated(sources, packageTopLevelTypes, annotationToList);
        grouped.forEach((name, entries) -> getLogger().lifecycle("BazaarUtils{} → {} entries: {}", name, entries.size(), entries));

        writeRegistry(grouped);
    }

    // ---------------------------------------------------------------------------------------------
    // Parsing
    // ---------------------------------------------------------------------------------------------

    /**
     * One source file, parsed once.
     *
     * @param path             the file on disk, for error messages
     * @param withStrings      source with comments stripped and string literals intact (for {@code @AutoCollect("...")})
     * @param code             {@code withStrings} with string/char literal contents masked to spaces
     * @param depth            {@code depth[i]} = brace depth of {@code code} before index {@code i}
     * @param packageName      package without trailing dot; empty for the default package
     * @param decls            every class/interface/record/enum declaration, in source order
     * @param fqns             fully-qualified name of each entry in {@code decls}
     * @param imports          single-type imports: simple name → FQN
     * @param wildcardImports  packages imported on demand ({@code import a.b.*;})
     * @param localNestedTypes simple name → FQN for every type declared in this file
     */
    private record ParsedSource(
            Path path,
            String withStrings,
            String code,
            int[] depth,
            String packageName,
            List<TypeDecl> decls,
            List<String> fqns,
            Map<String, String> imports,
            List<String> wildcardImports,
            Map<String, String> localNestedTypes
    ) {
        String packagePrefix() {
            return packageName.isEmpty() ? "" : packageName + ".";
        }

        int depthAt(int pos) {
            return depth[pos];
        }
    }

    private record TypeDecl(int pos, String name, String kind) {}

    private static List<ParsedSource> parseSources(Path sourcesDir) throws IOException {
        List<Path> paths;
        try (var walk = Files.walk(sourcesDir)) {
            paths = walk.filter(path -> path.toString().endsWith(".java")).sorted().toList();
        }

        List<ParsedSource> sources = new ArrayList<>(paths.size());
        for (Path path : paths) {
            sources.add(parseSource(path, Files.readString(path)));
        }
        return sources;
    }

    private static ParsedSource parseSource(Path path, String raw) {
        String withStrings = stripComments(raw);
        String code = maskStrings(withStrings);
        int[] depth = braceDepths(code);

        Matcher pkg = PACKAGE.matcher(code);
        String packageName = pkg.find() ? pkg.group(1) : "";
        String packagePrefix = packageName.isEmpty() ? "" : packageName + ".";

        Map<String, String> imports = new LinkedHashMap<>();
        List<String> wildcardImports = new ArrayList<>();
        Matcher imp = IMPORT.matcher(code);
        while (imp.find()) {
            String name = imp.group(1);
            if (imp.group(2) != null) {
                wildcardImports.add(name);
            } else {
                imports.put(name.substring(name.lastIndexOf('.') + 1), name);
            }
        }

        List<TypeDecl> decls = parseTypeDeclarations(code);
        List<String> fqns = new ArrayList<>(decls.size());
        Map<String, String> localNestedTypes = new LinkedHashMap<>();
        for (int i = 0; i < decls.size(); i++) {
            String fqn = buildFqn(depth, decls, i, packagePrefix);
            fqns.add(fqn);
            localNestedTypes.putIfAbsent(decls.get(i).name(), fqn);
        }

        return new ParsedSource(path, withStrings, code, depth, packageName, decls, List.copyOf(fqns),
                imports, List.copyOf(wildcardImports), localNestedTypes);
    }

    private static List<TypeDecl> parseTypeDeclarations(String code) {
        Matcher matcher = TYPE_DECL.matcher(code);
        List<TypeDecl> decls = new ArrayList<>();

        while (matcher.find()) {
            decls.add(new TypeDecl(matcher.start(), matcher.group(2), matcher.group(1)));
        }

        return decls;
    }

    private static int[] braceDepths(String code) {
        int[] depth = new int[code.length() + 1];
        int d = 0;

        for (int i = 0; i < code.length(); i++) {
            depth[i] = d;
            char c = code.charAt(i);
            if (c == '{') d++;
            else if (c == '}') d--;
        }
        depth[code.length()] = d;

        return depth;
    }

    /** Package name → simple names of the top-level types declared in it, across all sources. */
    private static Map<String, Set<String>> indexTopLevelTypes(List<ParsedSource> sources) {
        Map<String, Set<String>> index = new TreeMap<>();

        for (ParsedSource source : sources) {
            for (TypeDecl decl : source.decls()) {
                if (source.depthAt(decl.pos()) == 0) {
                    index.computeIfAbsent(source.packageName(), ignored -> new TreeSet<>()).add(decl.name());
                }
            }
        }

        return index;
    }

    // ---------------------------------------------------------------------------------------------
    // Discovery and collection
    // ---------------------------------------------------------------------------------------------

    private static Map<String, String> discoverAutoCollectAnnotations(List<ParsedSource> sources) {
        Map<String, String> result = new LinkedHashMap<>();

        for (ParsedSource source : sources) {
            String text = source.withStrings();
            if (!text.contains("@AutoCollect")) continue;

            Matcher autoCollect = AUTO_COLLECT.matcher(text);
            if (!autoCollect.find()) continue;

            Matcher annotation = ANNOTATION_DECL.matcher(source.code());
            if (!annotation.find()) continue;

            result.put(annotation.group(1), autoCollect.group(1));
        }

        return result;
    }

    private Map<String, List<Entry>> collectAnnotated(
            List<ParsedSource> sources,
            Map<String, Set<String>> packageTopLevelTypes,
            Map<String, String> annotationToList
    ) {
        Map<String, List<Entry>> grouped = new LinkedHashMap<>();
        annotationToList.values().forEach(name -> grouped.putIfAbsent(name, new ArrayList<>()));

        Map<String, Pattern> annotationPatterns = new LinkedHashMap<>();
        annotationToList.keySet().forEach(name -> annotationPatterns.put(name, Pattern.compile("@" + Pattern.quote(name) + "\\b")));

        for (ParsedSource source : sources) {
            scanClasses(source, annotationPatterns, annotationToList, grouped);
            scanFields(source, packageTopLevelTypes, annotationPatterns, annotationToList, grouped);
        }

        return grouped;
    }

    private static Optional<String> matchingAnnotation(String text, Map<String, Pattern> annotationPatterns) {
        for (Map.Entry<String, Pattern> entry : annotationPatterns.entrySet()) {
            if (entry.getValue().matcher(text).find()) return Optional.of(entry.getKey());
        }
        return Optional.empty();
    }

    private static void scanClasses(
            ParsedSource source,
            Map<String, Pattern> annotationPatterns,
            Map<String, String> annotationToList,
            Map<String, List<Entry>> grouped
    ) {
        List<TypeDecl> decls = source.decls();

        for (int i = 0; i < decls.size(); i++) {
            TypeDecl decl = decls.get(i);
            if (!decl.kind().equals("class")) continue;

            String preceding = precedingText(source.code(), decls, decl.pos());
            int index = i;
            matchingAnnotation(preceding, annotationPatterns).ifPresent(annotation ->
                    grouped.get(annotationToList.get(annotation)).add(new Entry.ClassEntry(source.fqns().get(index))));
        }
    }

    private static void scanFields(
            ParsedSource source,
            Map<String, Set<String>> packageTopLevelTypes,
            Map<String, Pattern> annotationPatterns,
            Map<String, String> annotationToList,
            Map<String, List<Entry>> grouped
    ) {
        String code = source.code();
        Matcher fieldMatcher = FIELD_DECL.matcher(code);

        while (fieldMatcher.find()) {
            Set<String> modifiers = new HashSet<>(Arrays.asList(fieldMatcher.group(1).trim().split("\\s+")));
            if (!modifiers.contains("static")) continue;

            int fieldPos = fieldMatcher.start();
            String declaredType = fieldMatcher.group(3);
            String fieldName = fieldMatcher.group(4);

            String preceding = precedingText(code, source.decls(), fieldPos) + " " + fieldMatcher.group(2);
            Optional<String> annotation = matchingAnnotation(preceding, annotationPatterns);
            if (annotation.isEmpty()) continue;

            if (!modifiers.contains("public")) {
                throw new GradleException("@%s field '%s' in %s must be public static to be collected into BazaarUtils%s"
                        .formatted(annotation.get(), fieldName, source.path(), annotationToList.get(annotation.get())));
            }

            String outerFqn = findEnclosingTypeFqn(source, fieldPos);
            if (outerFqn == null) continue;

            String resolvedType = resolveType(declaredType, source, packageTopLevelTypes);
            grouped.get(annotationToList.get(annotation.get())).add(new Entry.FieldEntry(outerFqn, fieldName, resolvedType));
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Structure helpers
    // ---------------------------------------------------------------------------------------------

    /**
     * Text between the previous member's terminator and {@code pos}: scans backward and cuts at
     * the nearest semicolon or brace outside parentheses, so annotations belonging to an earlier
     * member never bleed into this one while annotation arguments such as
     * {@code @Target({A, B})} stay intact.
     */
    private static String precedingText(String source, List<TypeDecl> decls, int pos) {
        int lower = 0;
        for (TypeDecl decl : decls) {
            if (decl.pos() < pos) lower = Math.max(lower, decl.pos());
        }

        int start = lower;
        int parenDepth = 0;
        for (int i = pos - 1; i >= lower; i--) {
            char c = source.charAt(i);
            if (c == ')') {
                parenDepth++;
            } else if (c == '(') {
                if (parenDepth > 0) parenDepth--;
            } else if (parenDepth == 0 && (c == ';' || c == '{' || c == '}')) {
                start = i + 1;
                break;
            }
        }

        return source.substring(start, pos);
    }

    private static String buildFqn(int[] depth, List<TypeDecl> decls, int index, String packagePrefix) {
        TypeDecl decl = decls.get(index);
        int declDepth = depth[decl.pos()];

        if (declDepth <= 0) return packagePrefix + decl.name(); // top-level

        // The enclosing type is the nearest preceding declaration at a strictly shallower brace
        // depth; a preceding sibling sits at the same depth (its body has already closed).
        for (int j = index - 1; j >= 0; j--) {
            if (depth[decls.get(j).pos()] < declDepth) {
                return buildFqn(depth, decls, j, packagePrefix) + "." + decl.name();
            }
        }
        return packagePrefix + decl.name();
    }

    /** FQN of the type whose body directly contains {@code fieldPos}, or {@code null} if it is not a type member. */
    private static String findEnclosingTypeFqn(ParsedSource source, int fieldPos) {
        int fieldDepth = source.depthAt(fieldPos);
        List<TypeDecl> decls = source.decls();

        for (int i = decls.size() - 1; i >= 0; i--) {
            TypeDecl decl = decls.get(i);
            if (decl.pos() >= fieldPos) continue;

            int depth = source.depthAt(decl.pos());
            if (depth == fieldDepth - 1) return source.fqns().get(i);
            if (depth < fieldDepth - 1) return null;
        }
        return null;
    }

    /**
     * Rewrites every type name in {@code type} (generic arguments, bounds and arrays included)
     * to a form that compiles inside the generated registry package.
     */
    private static String resolveType(String type, ParsedSource source, Map<String, Set<String>> packageTopLevelTypes) {
        Matcher matcher = TYPE_TOKEN.matcher(type);
        StringBuilder sb = new StringBuilder();
        int last = 0;

        while (matcher.find()) {
            sb.append(type, last, matcher.start());
            String token = matcher.group().replaceAll("\\s+", "");
            sb.append(TYPE_KEYWORDS.contains(token) ? token : resolveTypeToken(token, source, packageTopLevelTypes));
            last = matcher.end();
        }
        sb.append(type.substring(last));

        return sb.toString().replaceAll("\\s+", " ").trim();
    }

    private static String resolveTypeToken(String token, ParsedSource source, Map<String, Set<String>> packageTopLevelTypes) {
        int dot = token.indexOf('.');
        String head = dot < 0 ? token : token.substring(0, dot);
        String tail = dot < 0 ? "" : token.substring(dot);

        // (a) already qualified (lowercase package head) or a primitive
        if (Character.isLowerCase(head.charAt(0))) return token;

        // (b) single-type import, e.g. PlayerAccountUpgrades.BazaarFlipper
        String imported = source.imports().get(head);
        if (imported != null) return imported + tail;

        // (c) a type declared in this file
        String nested = source.localNestedTypes().get(head);
        if (nested != null) return nested + tail;

        // (d) a top-level type in the same package
        String pkg = source.packageName();
        if (packageTopLevelTypes.getOrDefault(pkg, Set.of()).contains(head)) {
            return (pkg.isEmpty() ? "" : pkg + ".") + token;
        }

        // (e) an on-demand import
        for (String wildcard : source.wildcardImports()) {
            if (packageTopLevelTypes.getOrDefault(wildcard, Set.of()).contains(head)) return wildcard + "." + token;
        }

        // (f) java.lang or otherwise unresolvable — leave untouched
        return token;
    }

    // ---------------------------------------------------------------------------------------------
    // Output
    // ---------------------------------------------------------------------------------------------

    private sealed interface Entry {
        record ClassEntry(String fqn) implements Entry {}
        record FieldEntry(String outerFqn, String fieldName, String declaredType) implements Entry {}

        default String toFieldName() {
            return switch (this) {
                case ClassEntry classEntry -> Arrays.stream(classEntry.fqn().split("\\."))
                        .filter(segment -> Character.isUpperCase(segment.charAt(0)))
                        .collect(Collectors.joining("_"));
                case FieldEntry fieldEntry -> Arrays.stream(fieldEntry.outerFqn().split("\\."))
                        .filter(segment -> Character.isUpperCase(segment.charAt(0)))
                        .collect(Collectors.joining("_")) + "_" + fieldEntry.fieldName();
            };
        }

        default String declaredType() {
            return switch (this) {
                case ClassEntry classEntry -> classEntry.fqn();
                case FieldEntry fieldEntry -> fieldEntry.declaredType();
            };
        }

        default String initializer() {
            return switch (this) {
                case ClassEntry classEntry -> "new " + classEntry.fqn() + "()";
                case FieldEntry fieldEntry -> fieldEntry.outerFqn() + "." + fieldEntry.fieldName();
            };
        }
    }

    private void writeRegistry(Map<String, List<Entry>> grouped) throws IOException {
        String pkg = "com.github.mkram17.bazaarutils.generated";
        Path outDir = getOutputDir().get().getAsFile().toPath().resolve(pkg.replace('.', '/'));
        Files.createDirectories(outDir);

        for (Map.Entry<String, List<Entry>> entry : grouped.entrySet()) {
            String className = "BazaarUtils" + entry.getKey();
            Files.writeString(outDir.resolve(className + ".java"), buildRegistrySource(pkg, className, entry.getValue()));
            getLogger().lifecycle("Generated {}.java with {} entries", className, entry.getValue().size());
        }
    }

    private static String buildRegistrySource(String pkg, String className, List<Entry> entries) {
        var sb = new StringBuilder();
        sb.append("package ").append(pkg).append(";\n\n");
        sb.append("import java.util.List;\n");
        sb.append("import java.util.ArrayList;\n");
        sb.append("import java.util.function.Consumer;\n\n");
        sb.append("// Generated by ModuleRegistryGeneratingTask — do not edit\n");
        sb.append("public final class ").append(className).append(" {\n\n");

        for (Entry entry : entries) {
            sb.append("    public static ").append(entry.declaredType()).append(" ").append(entry.toFieldName()).append(";\n");
        }

        if (!entries.isEmpty()) sb.append("\n");

        sb.append("    public static final List<Object> collected = new ArrayList<>();\n\n");

        // Idempotence guard: a registry must only construct its entries once. Without this a
        // second init() call would build (and, for BUListeners, re-subscribe) every entry again.
        sb.append("    private static boolean initialized;\n\n");

        sb.append("    public static void init() {\n");
        sb.append("        if (initialized) return;\n");
        sb.append("        initialized = true;\n");
        for (Entry entry : entries) {
            String field = entry.toFieldName();
            sb.append("        ").append(field).append(" = ").append(entry.initializer()).append(";\n");
            sb.append("        collected.add(").append(field).append(");\n");
        }
        sb.append("    }\n\n");

        sb.append("    public static void forEach(Consumer<Object> applicator) {\n");
        sb.append("        collected.forEach(applicator);\n");
        sb.append("    }\n");

        sb.append("}\n");

        return sb.toString();
    }

    // ---------------------------------------------------------------------------------------------
    // Lexical preprocessing
    // ---------------------------------------------------------------------------------------------

    /**
     * Replaces every character inside string, text-block and char literals with a space, keeping
     * the quotes, the overall length and line breaks intact, so literal contents can never be
     * mistaken for declarations, annotations or braces.
     */
    private static String maskStrings(String source) {
        StringBuilder sb = new StringBuilder(source.length());
        int i = 0, len = source.length();

        while (i < len) {
            char c = source.charAt(i);

            if (c == '"' && source.startsWith("\"\"\"", i)) {
                sb.append("\"\"\"");
                i += 3;
                while (i < len && !source.startsWith("\"\"\"", i)) {
                    char sc = source.charAt(i);
                    if (sc == '\\' && i + 1 < len) {
                        char next = source.charAt(i + 1);
                        sb.append(' ').append(next == '\n' || next == '\r' ? next : ' ');
                        i += 2;
                    } else {
                        sb.append(sc == '\n' || sc == '\r' ? sc : ' ');
                        i++;
                    }
                }
                if (i < len) {
                    sb.append("\"\"\"");
                    i += 3;
                }
            } else if (c == '"' || c == '\'') {
                sb.append(c);
                i++;
                while (i < len) {
                    char sc = source.charAt(i);
                    if (sc == '\\' && i + 1 < len) {
                        sb.append("  ");
                        i += 2;
                    } else if (sc == c) {
                        sb.append(c);
                        i++;
                        break;
                    } else if (sc == '\n' || sc == '\r') {
                        sb.append(sc); // unterminated literal; never swallow past the line
                        i++;
                        break;
                    } else {
                        sb.append(' ');
                        i++;
                    }
                }
            } else {
                sb.append(c);
                i++;
            }
        }

        return sb.toString();
    }

    private static String stripComments(String source) {
        StringBuilder sb = new StringBuilder();
        int i = 0, len = source.length();

        while (i < len) {
            char c = source.charAt(i);

            if (c == '"' && source.startsWith("\"\"\"", i)) {
                // Text block — copy verbatim through the closing delimiter, respecting escapes
                int end = i + 3;
                while (end < len && !source.startsWith("\"\"\"", end)) {
                    end += source.charAt(end) == '\\' ? 2 : 1;
                }
                end = Math.min(len, end + 3);
                sb.append(source, i, end);
                i = end;
            } else if (c == '"' || c == '\'') {
                // String or char literal — copy verbatim, respecting escapes
                sb.append(c);
                i++;
                while (i < len) {
                    char sc = source.charAt(i);
                    sb.append(sc);
                    if (sc == '\\') {
                        i++;
                        if (i < len) { sb.append(source.charAt(i)); i++; }
                    } else if (sc == c || sc == '\n') { // matching closing quote (or unterminated)
                        i++;
                        break;
                    } else {
                        i++;
                    }
                }
            } else if (c == '/' && i + 1 < len) {
                char next = source.charAt(i + 1);

                if (next == '/') {
                    // Single-line comment: skip through to end of line
                    while (i < len && source.charAt(i) != '\n') i++;
                } else if (next == '*') {
                    // Block/Javadoc comment: skip through to closing */, leaving a separator
                    i += 2;
                    while (i + 1 < len && !(source.charAt(i) == '*' && source.charAt(i + 1) == '/')) i++;
                    i += 2; // consume the closing */
                    sb.append(' ');
                } else {
                    sb.append(c);
                    i++;
                }
            } else {
                sb.append(c);
                i++;
            }
        }

        return sb.toString();
    }
}
