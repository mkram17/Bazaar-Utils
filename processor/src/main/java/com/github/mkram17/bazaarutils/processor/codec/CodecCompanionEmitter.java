package com.github.mkram17.bazaarutils.processor.codec;

import com.github.mkram17.bazaarutils.processor.codec.CodecModel.DispatchDescriptor;
import com.github.mkram17.bazaarutils.processor.codec.CodecModel.DispatchLeaf;
import com.github.mkram17.bazaarutils.processor.codec.CodecModel.EnumDescriptor;
import com.github.mkram17.bazaarutils.processor.codec.CodecModel.FieldSpec;
import com.github.mkram17.bazaarutils.processor.codec.CodecModel.GeneratedDescriptor;
import com.github.mkram17.bazaarutils.processor.codec.CodecModel.RecordDescriptor;
import com.github.mkram17.bazaarutils.processor.codec.CodecModel.ResolvedExpr;
import com.github.mkram17.bazaarutils.processor.common.AptUtils;
import com.google.common.graph.ImmutableGraph;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import javax.annotation.processing.Filer;
import javax.annotation.processing.Messager;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.util.Elements;
import javax.tools.Diagnostic;
import javax.tools.JavaFileObject;

import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Emits one {@code <Root>Codec.java} companion source file per top-level declaring class in the
 * exact same package, mirroring nested annotated types as nested static classes with exact imports.
 */
@NullMarked
final class CodecCompanionEmitter {
    private static final String BUILDER_PARAM = "codecInstance";

    private enum DfuImport {
        CODEC("com.mojang.serialization.Codec"),
        DATA_RESULT("com.mojang.serialization.DataResult"),
        MAP_CODEC("com.mojang.serialization.MapCodec"),
        RECORD_CODEC_BUILDER("com.mojang.serialization.codecs.RecordCodecBuilder"),
        EXTRA_CODECS("net.minecraft.util.ExtraCodecs");

        final String fqcn;

        DfuImport(String fqcn) {
            this.fqcn = fqcn;
        }
    }

    private static final class CompanionNode {
        final String simpleName;
        boolean isPublic;
        @Nullable GeneratedDescriptor descriptor;
        final Map<String, CompanionNode> children = new LinkedHashMap<>();

        CompanionNode(String simpleName, boolean isPublic) {
            this.simpleName = simpleName;
            this.isPublic = isPublic;
        }
    }

    private final Elements elements;
    private final Filer filer;
    private final Messager messager;
    private final CodecTypeResolver resolver;
    private final ImmutableGraph<String> depClosure;

    CodecCompanionEmitter(
            Elements elements,
            Filer filer,
            Messager messager,
            CodecTypeResolver resolver,
            ImmutableGraph<String> depClosure
    ) {
        this.elements = elements;
        this.filer = filer;
        this.messager = messager;
        this.resolver = resolver;
        this.depClosure = depClosure;
    }

    void emitAll(List<GeneratedDescriptor> descriptors) {
        Map<TypeElement, CompanionNode> roots = new LinkedHashMap<>();
        Map<TypeElement, String> rootPackages = new LinkedHashMap<>();
        Map<TypeElement, Set<Element>> rootOriginating = new LinkedHashMap<>();

        for (GeneratedDescriptor descriptor : descriptors) {
            List<TypeElement> chain = enclosingTypeChain(descriptor.element());
            TypeElement rootElement = chain.getFirst();
            CompanionNode rootNode = roots.computeIfAbsent(rootElement, element -> {
                rootPackages.put(element, AptUtils.packageNameOf(element, elements));

                return new CompanionNode(element.getSimpleName() + "Codec", element.getModifiers().contains(Modifier.PUBLIC));
            });

            Set<Element> originating = rootOriginating.computeIfAbsent(rootElement, ignored -> new LinkedHashSet<>());
            originating.add(rootElement);
            originating.add(descriptor.element());

            CompanionNode cursor = rootNode;
            for (int index = 1; index < chain.size(); index++) {
                TypeElement nested = chain.get(index);
                String name = nested.getSimpleName().toString();
                boolean nestedPublic = nested.getModifiers().contains(Modifier.PUBLIC);
                CompanionNode child = cursor.children.computeIfAbsent(name, key -> new CompanionNode(key, nestedPublic));
                if (nestedPublic) {
                    child.isPublic = true;
                }

                cursor = child;
            }

            cursor.descriptor = descriptor;
            if (descriptor.isPublic()) {
                cursor.isPublic = true;
            }
        }

        for (var entry : roots.entrySet()) {
            TypeElement rootElement = entry.getKey();
            CompanionNode rootNode = entry.getValue();
            String pkg = rootPackages.get(rootElement);
            Element[] originating = rootOriginating.get(rootElement).toArray(Element[]::new);
            emitRootFile(rootElement, pkg, rootNode, originating);
        }
    }

    static String companionFqcnOf(TypeElement typeElement, Elements elements) {
        List<TypeElement> chain = enclosingTypeChain(typeElement);
        String pkg = AptUtils.packageNameOf(chain.getFirst(), elements);
        StringBuilder out = new StringBuilder();
        if (!pkg.isEmpty()) {
            out.append(pkg).append('.');
        }

        out.append(chain.getFirst().getSimpleName()).append("Codec");
        for (int index = 1; index < chain.size(); index++) {
            out.append('.').append(chain.get(index).getSimpleName());
        }

        return out.toString();
    }

    private void emitRootFile(TypeElement rootElement, String pkg, CompanionNode rootNode, Element[] originating) {
        boolean hasJSpecifyNullMarked = elements.getTypeElement(AptUtils.JSPECIFY_NULL_MARKED) != null;
        StringBuilder body = new StringBuilder();
        EnumSet<DfuImport> imports = EnumSet.noneOf(DfuImport.class);
        emitNode(body, rootNode, pkg, "", true, imports);

        StringBuilder source = new StringBuilder();
        if (!pkg.isEmpty()) {
            source.append("package ").append(pkg).append(";\n\n");
        }

        if (!imports.isEmpty() || hasJSpecifyNullMarked) {
            for (DfuImport imp : imports) {
                source.append("import ").append(imp.fqcn).append(";\n");
            }

            if (hasJSpecifyNullMarked) {
                source.append("import ").append(AptUtils.JSPECIFY_NULL_MARKED).append(";\n");
            }

            source.append('\n');
        }

        source.append("/** Generated by BazaarUtilsCodecProcessor — do not edit manually. */\n");
        if (hasJSpecifyNullMarked) {
            source.append("@NullMarked\n");
        }

        source.append(body);

        String fqcn = pkg.isEmpty() ? rootNode.simpleName : pkg + "." + rootNode.simpleName;
        try {
            JavaFileObject file = filer.createSourceFile(fqcn, originating);
            try (Writer writer = file.openWriter()) {
                writer.write(source.toString());
            }
        } catch (IOException exception) {
            messager.printMessage(
                    Diagnostic.Kind.ERROR,
                    "Failed to write companion codec " + fqcn + ": " + exception.getMessage(),
                    rootElement);
        }
    }

    private void emitNode(
            StringBuilder source,
            CompanionNode node,
            String ownerPkg,
            String indent,
            boolean isTopLevel,
            EnumSet<DfuImport> imports
    ) {
        String visibility = node.isPublic ? "public " : "";
        String staticMod = isTopLevel ? "" : "static ";
        source.append(indent).append(visibility).append(staticMod).append("final class ").append(node.simpleName).append(" {\n");
        source.append(indent).append("    private ").append(node.simpleName).append("() {}\n");

        if (node.descriptor != null) {
            String memberIndent = indent + "    ";
            String memberVisibility = node.descriptor.isPublic() ? "public " : "";
            source.append('\n');
            switch (node.descriptor) {
                case RecordDescriptor recordDesc -> emitRecordMembers(source, recordDesc, ownerPkg, memberIndent, memberVisibility, imports);
                case EnumDescriptor enumDesc -> emitEnumMembers(source, enumDesc, memberIndent, memberVisibility, imports);
                case DispatchDescriptor dispatchDesc -> emitDispatchMembers(source, dispatchDesc, memberIndent, memberVisibility, imports);
            }
        }

        for (CompanionNode child : node.children.values()) {
            source.append('\n');
            emitNode(source, child, ownerPkg, indent + "    ", false, imports);
        }

        source.append(indent).append("}\n");
    }

    private void emitRecordMembers(
            StringBuilder source,
            RecordDescriptor rec,
            String ownerPkg,
            String indent,
            String vis,
            EnumSet<DfuImport> imports
    ) {
        imports.add(DfuImport.CODEC);
        if (rec.inline()) {
            FieldSpec field = rec.fields().getFirst();
            ResolvedExpr codecExpr = resolver.resolveFieldCodec(field, rec.fqcn(), ownerPkg, depClosure);
            if (codecExpr == null) {
                throw new IllegalStateException("Unresolved codec for " + rec.fqcn() + "." + field.name());
            }

            source.append(indent).append(vis).append("static final Codec<").append(rec.fqcn()).append("> CODEC = ")
                    .append(CodecModel.CODEC_UTILS_CLASS).append(".catching(")
                    .append(codecExpr.expr())
                    .append(".xmap(").append(rec.fqcn()).append("::new, ")
                    .append(rec.fqcn()).append("::").append(field.getterName()).append("));\n");

            return;
        }

        imports.add(DfuImport.MAP_CODEC);
        if (rec.fields().isEmpty()) {
            source.append(indent).append(vis).append("static final MapCodec<").append(rec.fqcn())
                    .append("> MAP_CODEC = MapCodec.unit(").append(rec.unitExpr()).append(");\n");
        } else {
            imports.add(DfuImport.RECORD_CODEC_BUILDER);
            source.append(indent).append(vis).append("static final MapCodec<").append(rec.fqcn())
                    .append("> MAP_CODEC = ").append(CodecModel.CODEC_UTILS_CLASS)
                    .append(".catching(RecordCodecBuilder.mapCodec(").append(BUILDER_PARAM).append(" -> ").append(BUILDER_PARAM).append(".group(\n");

            List<FieldSpec> fields = rec.fields();
            boolean hasNullable = fields.stream().anyMatch(FieldSpec::nullable);

            for (int index = 0; index < fields.size(); index++) {
                FieldSpec field = fields.get(index);
                ResolvedExpr codecExpr = resolver.resolveFieldCodec(field, rec.fqcn(), ownerPkg, depClosure);
                if (codecExpr == null) {
                    throw new IllegalStateException("Unresolved codec for " + rec.fqcn() + "." + field.name());
                }

                String fieldKey = AptUtils.escapeJava(field.jsonKey());
                if (field.isOptionalLong()) {
                    imports.add(DfuImport.EXTRA_CODECS);
                    source.append(indent).append("        ExtraCodecs.asOptionalLong(").append(codecExpr.expr())
                            .append(".optionalFieldOf(\"").append(fieldKey).append("\"))")
                            .append(".forGetter(").append(rec.fqcn()).append("::").append(field.getterName()).append(")");
                } else {
                    source.append(indent).append("        ").append(codecExpr.expr());
                    if (field.isJavaOptional()) {
                        source.append(".optionalFieldOf(\"").append(fieldKey).append("\")")
                                .append(".forGetter(").append(rec.fqcn()).append("::").append(field.getterName()).append(")");
                    } else if (field.nullable()) {
                        String optFactory = field.primitiveGetter() ? "java.util.Optional.of(" : "java.util.Optional.ofNullable(";
                        source.append(".optionalFieldOf(\"").append(fieldKey).append("\")")
                                .append(".forGetter(recordValue -> ").append(optFactory)
                                .append("recordValue.").append(field.getterName()).append("()))");
                    } else if (field.defaultExpr() != null) {
                        source.append(".optionalFieldOf(\"").append(fieldKey).append("\", ").append(field.defaultExpr()).append(")")
                                .append(".forGetter(").append(rec.fqcn()).append("::").append(field.getterName()).append(")");
                    } else {
                        source.append(".fieldOf(\"").append(fieldKey).append("\")")
                                .append(".forGetter(").append(rec.fqcn()).append("::").append(field.getterName()).append(")");
                    }
                }

                source.append(index + 1 < fields.size() ? ",\n" : "\n");
            }

            String targetRef = rec.creatorMethodName() != null
                    ? rec.fqcn() + "." + rec.creatorMethodName()
                    : "new " + rec.fqcn();
            String methodRef = rec.creatorMethodName() != null
                    ? rec.fqcn() + "::" + rec.creatorMethodName()
                    : rec.fqcn() + "::new";

            if (!hasNullable) {
                source.append(indent).append(").apply(").append(BUILDER_PARAM).append(", ").append(methodRef).append(")));\n");
            } else {
                source.append(indent).append(").apply(").append(BUILDER_PARAM).append(", (");
                for (int index = 0; index < fields.size(); index++) {
                    if (index > 0) source.append(", ");
                    source.append(safeLambdaParam(fields.get(index).name()));
                }

                source.append(") -> ").append(targetRef).append("(");
                for (int index = 0; index < fields.size(); index++) {
                    if (index > 0) source.append(", ");
                    FieldSpec field = fields.get(index);
                    String param = safeLambdaParam(field.name());
                    source.append(field.nullable() ? param + ".orElse(null)" : param);
                }

                source.append("))));\n");
            }
        }

        source.append(indent).append(vis).append("static final Codec<").append(rec.fqcn()).append("> CODEC = MAP_CODEC.codec();\n");
    }

    private void emitEnumMembers(
            StringBuilder source,
            EnumDescriptor enumDesc,
            String indent,
            String vis,
            EnumSet<DfuImport> imports
    ) {
        imports.add(DfuImport.CODEC);
        source.append(indent).append(vis).append("static final Codec<").append(enumDesc.fqcn()).append("> CODEC = ")
                .append(CodecModel.CODEC_UTILS_CLASS);
        if (enumDesc.stringRepresentable()) {
            source.append(".stringRepresentableCodec(").append(enumDesc.fqcn()).append("::values);\n");
        } else {
            source.append(".enumCodec(").append(enumDesc.fqcn()).append(".class);\n");
        }
    }

    private void emitDispatchMembers(
            StringBuilder source,
            DispatchDescriptor dispatch,
            String indent,
            String vis,
            EnumSet<DfuImport> imports
    ) {
        imports.add(DfuImport.CODEC);
        imports.add(DfuImport.DATA_RESULT);
        imports.add(DfuImport.MAP_CODEC);
        source.append(indent).append(vis).append("static final MapCodec<").append(dispatch.fqcn())
                .append("> MAP_CODEC = ").append(CodecModel.CODEC_UTILS_CLASS).append(".partialDispatchMap(\n");
        source.append(indent).append("        \"").append(AptUtils.escapeJava(dispatch.discriminatorField())).append("\",\n");
        source.append(indent).append("        Codec.STRING,\n");
        if (dispatch.explicitSubtypes()) {
            source.append(indent).append("        value -> switch (value) {\n");
            for (DispatchLeaf leaf : dispatch.leaves()) {
                source.append(indent).append("            case ").append(leaf.fqcn())
                        .append(" _ -> DataResult.success(\"").append(AptUtils.escapeJava(leaf.key())).append("\");\n");
            }

            source.append(indent).append("            default -> DataResult.error(() -> \"Unknown ")
                    .append(AptUtils.escapeJava(dispatch.element().getSimpleName().toString()))
                    .append(" subtype: \" + value.getClass().getName());\n");
            source.append(indent).append("        },\n");
        } else {
            source.append(indent).append("        value -> DataResult.success(switch (value) {\n");
            for (DispatchLeaf leaf : dispatch.leaves()) {
                source.append(indent).append("            case ").append(leaf.fqcn())
                        .append(" _ -> \"").append(AptUtils.escapeJava(leaf.key())).append("\";\n");
            }

            source.append(indent).append("        }),\n");
        }

        source.append(indent).append("        key -> switch (key) {\n");
        for (DispatchLeaf leaf : dispatch.leaves()) {
            source.append(indent).append("            case \"").append(AptUtils.escapeJava(leaf.key()))
                    .append("\" -> DataResult.success(").append(leaf.mapCodecExpr()).append(");\n");
        }

        source.append(indent).append("            default -> DataResult.error(() -> \"Unknown ")
                .append(AptUtils.escapeJava(dispatch.element().getSimpleName().toString()))
                .append(" type: \" + key);\n");
        source.append(indent).append("        }\n");
        source.append(indent).append(");\n");
        source.append(indent).append(vis).append("static final Codec<").append(dispatch.fqcn())
                .append("> CODEC = MAP_CODEC.codec();\n");
    }

    private static List<TypeElement> enclosingTypeChain(TypeElement element) {
        List<TypeElement> chain = new ArrayList<>();
        Element current = element;
        while (current != null && current.getKind() != ElementKind.PACKAGE) {
            if (current instanceof TypeElement typeElement) {
                chain.add(typeElement);
            }

            current = current.getEnclosingElement();
        }

        return chain.reversed();
    }

    private static String safeLambdaParam(String name) {
        if (name.length() <= 1 || BUILDER_PARAM.equals(name) || "recordValue".equals(name)) {
            return "value_" + name;
        }

        return name;
    }
}
