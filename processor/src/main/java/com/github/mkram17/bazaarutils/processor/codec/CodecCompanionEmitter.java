package com.github.mkram17.bazaarutils.processor.codec;

import com.github.mkram17.bazaarutils.processor.codec.CodecModel.CodecExpr;
import com.github.mkram17.bazaarutils.processor.codec.CodecModel.DepEdgeKind;
import com.github.mkram17.bazaarutils.processor.codec.CodecModel.DispatchDescriptor;
import com.github.mkram17.bazaarutils.processor.codec.CodecModel.DispatchLeaf;
import com.github.mkram17.bazaarutils.processor.codec.CodecModel.DispatchLeafCodec;
import com.github.mkram17.bazaarutils.processor.codec.CodecModel.EnumDescriptor;
import com.github.mkram17.bazaarutils.processor.codec.CodecModel.FieldDefault;
import com.github.mkram17.bazaarutils.processor.codec.CodecModel.FieldSpec;
import com.github.mkram17.bazaarutils.processor.codec.CodecModel.GeneratedDescriptor;
import com.github.mkram17.bazaarutils.processor.codec.CodecModel.MapCodecKind;
import com.github.mkram17.bazaarutils.processor.codec.CodecModel.RecordDescriptor;
import com.github.mkram17.bazaarutils.processor.codec.CodecModel.ResolvedField;
import com.github.mkram17.bazaarutils.processor.codec.CodecModel.UnitSource;
import com.github.mkram17.bazaarutils.processor.common.AptUtils;
import com.github.mkram17.bazaarutils.processor.common.JavaImportScope;
import com.google.common.graph.ImmutableValueGraph;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import javax.annotation.processing.Filer;
import javax.annotation.processing.Messager;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import javax.tools.Diagnostic;
import javax.tools.JavaFileObject;

import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Emits one {@code <Root>Codec.java} companion source file per top-level declaring class in the
 * exact same package, mirroring nested annotated types as nested static classes with collision-free
 * two-pass imports via {@link JavaImportScope}.
 */
@NullMarked
final class CodecCompanionEmitter {
    private static final String BUILDER_PARAM = "codecInstance";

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
    private final Types types;
    private final Filer filer;
    private final Messager messager;
    private final ImmutableValueGraph<String, DepEdgeKind> depGraph;
    private final Map<String, Integer> sccIds;
    private final Map<String, List<ResolvedField>> resolvedFieldsByRecord;

    CodecCompanionEmitter(
            Elements elements,
            Types types,
            Filer filer,
            Messager messager,
            ImmutableValueGraph<String, DepEdgeKind> depGraph,
            Map<String, Integer> sccIds,
            Map<String, List<ResolvedField>> resolvedFieldsByRecord
    ) {
        this.elements = elements;
        this.types = types;
        this.filer = filer;
        this.messager = messager;
        this.depGraph = depGraph;
        this.sccIds = sccIds;
        this.resolvedFieldsByRecord = resolvedFieldsByRecord;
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
            collectDescriptorOriginating(descriptor, originating);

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
        String rootCompanionFqcn = pkg.isEmpty() ? rootNode.simpleName : pkg + "." + rootNode.simpleName;

        // Pass 1: register all referenced types and reserve nested companion simple names.
        JavaImportScope imports = new JavaImportScope(pkg, elements, types);
        imports.registerFqcn("java.lang.String");
        imports.registerFqcn("java.lang.Integer");
        imports.registerFqcn("java.lang.Long");
        imports.registerFqcn("java.lang.Double");
        imports.registerFqcn("java.lang.Boolean");
        imports.registerFqcn("java.lang.Object");
        imports.registerFqcn(rootCompanionFqcn);
        if (hasJSpecifyNullMarked) {
            imports.registerFqcn(AptUtils.JSPECIFY_NULL_MARKED);
        }

        reserveNestedNames(rootNode, imports);
        registerNodeTree(rootNode, imports);
        imports.freeze();

        // Pass 2: render companion class tree with frozen import scope.
        StringBuilder body = new StringBuilder();
        emitNode(body, rootNode, "", true, imports);

        StringBuilder source = new StringBuilder();
        if (!pkg.isEmpty()) {
            source.append("package ").append(pkg).append(";\n\n");
        }

        String importBlock = imports.emitImports();
        if (!importBlock.isEmpty()) {
            source.append(importBlock).append('\n');
        }

        source.append("/** Generated by BazaarUtilsCodecProcessor — do not edit manually. */\n");
        if (hasJSpecifyNullMarked) {
            source.append('@').append(imports.renderFqcn(AptUtils.JSPECIFY_NULL_MARKED)).append('\n');
        }

        source.append(body);

        try {
            JavaFileObject file = filer.createSourceFile(rootCompanionFqcn, originating);
            try (Writer writer = file.openWriter()) {
                writer.write(source.toString());
            }
        } catch (IOException exception) {
            messager.printMessage(
                    Diagnostic.Kind.ERROR,
                    "Failed to write companion codec " + rootCompanionFqcn + ": " + exception.getMessage(),
                    rootElement);
        }
    }

    // ── Pass 1: Registration ──────────────────────────────────────────────────

    private static void reserveNestedNames(CompanionNode node, JavaImportScope imports) {
        for (CompanionNode child : node.children.values()) {
            imports.reserveLocalSimpleName(child.simpleName);
            reserveNestedNames(child, imports);
        }
    }

    private void registerNodeTree(CompanionNode node, JavaImportScope imports) {
        if (node.descriptor != null) {
            switch (node.descriptor) {
                case RecordDescriptor rec -> registerRecord(rec, imports);
                case EnumDescriptor enumDesc -> registerEnum(enumDesc, imports);
                case DispatchDescriptor dispatch -> registerDispatch(dispatch, imports);
            }
        }

        for (CompanionNode child : node.children.values()) {
            registerNodeTree(child, imports);
        }
    }

    private void registerRecord(RecordDescriptor rec, JavaImportScope imports) {
        imports.registerFqcn(CodecModel.DFU_CODEC);
        imports.registerTypeElement(rec.element());

        List<ResolvedField> resolvedFields = resolvedFieldsFor(rec);
        if (rec.inline()) {
            imports.registerFqcn(CodecModel.CODEC_UTILS_CLASS);
            registerCodecExpr(resolvedFields.getFirst().codecExpr(), imports);
            return;
        }

        imports.registerFqcn(CodecModel.DFU_MAP_CODEC);
        if (resolvedFields.isEmpty()) {
            if (rec.unitSource() != null) {
                registerUnitSource(rec.unitSource(), imports);
            }

            return;
        }

        imports.registerFqcn(CodecModel.CODEC_UTILS_CLASS);
        imports.registerFqcn(CodecModel.DFU_RECORD_CODEC_BUILDER);
        for (ResolvedField rf : resolvedFields) {
            registerCodecExpr(rf.codecExpr(), imports);
            FieldSpec field = rf.spec();
            if (field.isOptionalLong()) {
                imports.registerFqcn(CodecModel.MC_EXTRA_CODECS);
            } else if (field.nullable()) {
                imports.registerFqcn(CodecModel.JAVA_UTIL_OPTIONAL);
            } else if (field.defaultValue() != null) {
                registerFieldDefault(field.defaultValue(), imports);
            }
        }
    }

    private static void registerEnum(EnumDescriptor enumDesc, JavaImportScope imports) {
        imports.registerFqcn(CodecModel.DFU_CODEC);
        imports.registerFqcn(CodecModel.CODEC_UTILS_CLASS);
        imports.registerTypeElement(enumDesc.element());
    }

    private void registerDispatch(DispatchDescriptor dispatch, JavaImportScope imports) {
        imports.registerFqcn(CodecModel.DFU_CODEC);
        imports.registerFqcn(CodecModel.DFU_MAP_CODEC);
        imports.registerFqcn(CodecModel.DFU_DATA_RESULT);
        imports.registerFqcn(CodecModel.CODEC_UTILS_CLASS);
        imports.registerTypeElement(dispatch.element());

        for (DispatchLeaf leaf : dispatch.leaves()) {
            imports.registerTypeElement(leaf.leafType());
            switch (leaf.codec()) {
                case DispatchLeafCodec.GeneratedCompanion(var leafType, _) -> registerCompanionRoot(leafType, imports);
                case DispatchLeafCodec.ManualField(var ownerType, _) -> imports.registerTypeElement(ownerType);
            }
        }
    }

    private void registerCodecExpr(CodecExpr expr, JavaImportScope imports) {
        switch (expr) {
            case CodecExpr.Builtin _ -> imports.registerFqcn(CodecModel.DFU_CODEC);
            case CodecExpr.CodecUtilsField _ -> imports.registerFqcn(CodecModel.CODEC_UTILS_CLASS);
            case CodecExpr.StaticFieldRef(var ownerType, _, _) -> imports.registerTypeElement(ownerType);
            case CodecExpr.CompanionRef(var targetType, _) -> registerCompanionRoot(targetType, imports);
            case CodecExpr.EnumCodec(var enumType, _) -> {
                imports.registerFqcn(CodecModel.CODEC_UTILS_CLASS);
                imports.registerTypeElement(enumType);
            }
            case CodecExpr.CollectionCodec(var kind, var elementCodec) -> {
                registerCodecExpr(elementCodec, imports);
                switch (kind) {
                    case JDK_LIST -> {
                        // Rendered via .listOf() without extra imports.
                    }
                    case JDK_SET -> imports.registerFqcn(CodecModel.CODEC_UTILS_CLASS);
                    case GUAVA_IMMUTABLE_LIST -> {
                        imports.registerFqcn(CodecModel.IMMUTABLE_LIST);
                        imports.registerFqcn(CodecModel.JAVA_UTIL_FUNCTION_FUNCTION);
                    }
                    case GUAVA_IMMUTABLE_SET -> imports.registerFqcn(CodecModel.IMMUTABLE_SET);
                }
            }
            case CodecExpr.MapCodec(var kind, var keyCodec, var valueCodec) -> {
                imports.registerFqcn(CodecModel.DFU_CODEC);
                registerCodecExpr(keyCodec, imports);
                registerCodecExpr(valueCodec, imports);
                if (kind == MapCodecKind.GUAVA_IMMUTABLE_MAP) {
                    imports.registerFqcn(CodecModel.IMMUTABLE_MAP);
                    imports.registerFqcn(CodecModel.JAVA_UTIL_FUNCTION_FUNCTION);
                }
            }
        }
    }

    private static void registerFieldDefault(FieldDefault fieldDefault, JavaImportScope imports) {
        switch (fieldDefault) {
            case FieldDefault.Literal _ -> {
                // Primitive or String literal requires no imports.
            }
            case FieldDefault.EnumConstant(var enumType, _) -> imports.registerTypeElement(enumType);
            case FieldDefault.EmptyCollection(var kind) -> imports.registerFqcn(kind.fqcn);
            case FieldDefault.EmptyMap(var kind) -> imports.registerFqcn(kind.fqcn);
            case FieldDefault.DefaultInstanceAccessor(var recordType, _, _) -> imports.registerTypeElement(recordType);
        }
    }

    private static void registerUnitSource(UnitSource unitSource, JavaImportScope imports) {
        switch (unitSource) {
            case UnitSource.InstanceField(var recordType, _) -> imports.registerTypeElement(recordType);
            case UnitSource.Constructor(var recordType) -> imports.registerTypeElement(recordType);
        }
    }

    private void registerCompanionRoot(TypeElement targetType, JavaImportScope imports) {
        TypeElement root = enclosingTypeChain(targetType).getFirst();
        String rootPkg = AptUtils.packageNameOf(root, elements);
        String topLevelCompanionFqcn = rootPkg.isEmpty()
                ? root.getSimpleName() + "Codec"
                : rootPkg + "." + root.getSimpleName() + "Codec";
        imports.registerFqcn(topLevelCompanionFqcn);
    }

    // ── Pass 2: Rendering ─────────────────────────────────────────────────────

    private void emitNode(
            StringBuilder source,
            CompanionNode node,
            String indent,
            boolean isTopLevel,
            JavaImportScope imports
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
                case RecordDescriptor recordDesc -> emitRecordMembers(source, recordDesc, memberIndent, memberVisibility, imports);
                case EnumDescriptor enumDesc -> emitEnumMembers(source, enumDesc, memberIndent, memberVisibility, imports);
                case DispatchDescriptor dispatchDesc -> emitDispatchMembers(source, dispatchDesc, memberIndent, memberVisibility, imports);
            }
        }

        for (CompanionNode child : node.children.values()) {
            source.append('\n');
            emitNode(source, child, indent + "    ", false, imports);
        }

        source.append(indent).append("}\n");
    }

    private void emitRecordMembers(
            StringBuilder source,
            RecordDescriptor rec,
            String indent,
            String vis,
            JavaImportScope imports
    ) {
        String codecType = imports.renderFqcn(CodecModel.DFU_CODEC);
        String recType = imports.renderTypeElement(rec.element());
        List<ResolvedField> resolvedFields = resolvedFieldsFor(rec);

        if (rec.inline()) {
            ResolvedField rf = resolvedFields.getFirst();
            String codecUtils = imports.renderFqcn(CodecModel.CODEC_UTILS_CLASS);
            source.append(indent).append(vis).append("static final ").append(codecType).append('<').append(recType).append("> CODEC = ")
                    .append(codecUtils).append(".catching(")
                    .append(renderCodecExpr(rf.codecExpr(), rec.fqcn(), imports))
                    .append(".xmap(").append(recType).append("::new, ")
                    .append(recType).append("::").append(rf.spec().getterName()).append("));\n");

            return;
        }

        String mapCodecType = imports.renderFqcn(CodecModel.DFU_MAP_CODEC);
        if (resolvedFields.isEmpty()) {
            UnitSource unitSource = rec.unitSource();
            if (unitSource == null) {
                throw new IllegalStateException("Missing unitSource for 0-component record " + rec.fqcn());
            }

            source.append(indent).append(vis).append("static final ").append(mapCodecType).append('<').append(recType)
                    .append("> MAP_CODEC = ").append(mapCodecType).append(".unit(")
                    .append(renderUnitSource(unitSource, imports)).append(");\n");
        } else {
            String codecUtils = imports.renderFqcn(CodecModel.CODEC_UTILS_CLASS);
            String rcb = imports.renderFqcn(CodecModel.DFU_RECORD_CODEC_BUILDER);
            source.append(indent).append(vis).append("static final ").append(mapCodecType).append('<').append(recType)
                    .append("> MAP_CODEC = ").append(codecUtils)
                    .append(".catching(").append(rcb).append(".mapCodec(").append(BUILDER_PARAM).append(" -> ").append(BUILDER_PARAM).append(".group(\n");

            boolean hasNullable = resolvedFields.stream().anyMatch(rf -> rf.spec().nullable());

            for (int index = 0; index < resolvedFields.size(); index++) {
                ResolvedField rf = resolvedFields.get(index);
                FieldSpec field = rf.spec();
                String renderedExpr = renderCodecExpr(rf.codecExpr(), rec.fqcn(), imports);
                String fieldKey = AptUtils.escapeJava(field.jsonKey());

                if (field.isOptionalLong()) {
                    String extraCodecs = imports.renderFqcn(CodecModel.MC_EXTRA_CODECS);
                    source.append(indent).append("        ").append(extraCodecs).append(".asOptionalLong(").append(renderedExpr)
                            .append(".optionalFieldOf(\"").append(fieldKey).append("\"))")
                            .append(".forGetter(").append(recType).append("::").append(field.getterName()).append(")");
                } else {
                    source.append(indent).append("        ").append(renderedExpr);
                    if (field.isJavaOptional()) {
                        source.append(".optionalFieldOf(\"").append(fieldKey).append("\")")
                                .append(".forGetter(").append(recType).append("::").append(field.getterName()).append(")");
                    } else if (field.nullable()) {
                        String optType = imports.renderFqcn(CodecModel.JAVA_UTIL_OPTIONAL);
                        String optFactory = field.primitiveGetter() ? optType + ".of(" : optType + ".ofNullable(";
                        source.append(".optionalFieldOf(\"").append(fieldKey).append("\")")
                                .append(".forGetter(recordValue -> ").append(optFactory)
                                .append("recordValue.").append(field.getterName()).append("()))");
                    } else if (field.defaultValue() != null) {
                        source.append(".optionalFieldOf(\"").append(fieldKey).append("\", ")
                                .append(renderFieldDefault(field.defaultValue(), imports)).append(")")
                                .append(".forGetter(").append(recType).append("::").append(field.getterName()).append(")");
                    } else {
                        source.append(".fieldOf(\"").append(fieldKey).append("\")")
                                .append(".forGetter(").append(recType).append("::").append(field.getterName()).append(")");
                    }
                }

                source.append(index + 1 < resolvedFields.size() ? ",\n" : "\n");
            }

            String targetRef = rec.creatorMethodName() != null
                    ? recType + "." + rec.creatorMethodName()
                    : "new " + recType;
            String methodRef = rec.creatorMethodName() != null
                    ? recType + "::" + rec.creatorMethodName()
                    : recType + "::new";

            if (!hasNullable) {
                source.append(indent).append(").apply(").append(BUILDER_PARAM).append(", ").append(methodRef).append(")));\n");
            } else {
                List<String> params = assignLambdaParams(rec.fields());
                source.append(indent).append(").apply(").append(BUILDER_PARAM).append(", (");
                for (int index = 0; index < params.size(); index++) {
                    if (index > 0) {
                        source.append(", ");
                    }

                    source.append(params.get(index));
                }

                source.append(") -> ").append(targetRef).append("(");
                for (int index = 0; index < resolvedFields.size(); index++) {
                    if (index > 0) {
                        source.append(", ");
                    }

                    String param = params.get(index);
                    source.append(resolvedFields.get(index).spec().nullable() ? param + ".orElse(null)" : param);
                }

                source.append("))));\n");
            }
        }

        source.append(indent).append(vis).append("static final ").append(codecType).append('<').append(recType)
                .append("> CODEC = MAP_CODEC.codec();\n");
    }

    private static void emitEnumMembers(
            StringBuilder source,
            EnumDescriptor enumDesc,
            String indent,
            String vis,
            JavaImportScope imports
    ) {
        String codecType = imports.renderFqcn(CodecModel.DFU_CODEC);
        String codecUtils = imports.renderFqcn(CodecModel.CODEC_UTILS_CLASS);
        String enumType = imports.renderTypeElement(enumDesc.element());
        source.append(indent).append(vis).append("static final ").append(codecType).append('<').append(enumType)
                .append("> CODEC = ").append(codecUtils);
        if (enumDesc.stringRepresentable()) {
            source.append(".stringRepresentableCodec(").append(enumType).append("::values);\n");
        } else {
            source.append(".enumCodec(").append(enumType).append(".class);\n");
        }
    }

    private void emitDispatchMembers(
            StringBuilder source,
            DispatchDescriptor dispatch,
            String indent,
            String vis,
            JavaImportScope imports
    ) {
        String codecType = imports.renderFqcn(CodecModel.DFU_CODEC);
        String mapCodecType = imports.renderFqcn(CodecModel.DFU_MAP_CODEC);
        String dataResult = imports.renderFqcn(CodecModel.DFU_DATA_RESULT);
        String codecUtils = imports.renderFqcn(CodecModel.CODEC_UTILS_CLASS);
        String dispatchType = imports.renderTypeElement(dispatch.element());

        source.append(indent).append(vis).append("static final ").append(mapCodecType).append('<').append(dispatchType)
                .append("> MAP_CODEC = ").append(codecUtils).append(".partialDispatchMap(\n");
        source.append(indent).append("        \"").append(AptUtils.escapeJava(dispatch.discriminatorField())).append("\",\n");
        source.append(indent).append("        ").append(codecType).append(".STRING,\n");
        if (dispatch.explicitSubtypes()) {
            source.append(indent).append("        value -> switch (value) {\n");
            for (DispatchLeaf leaf : dispatch.leaves()) {
                source.append(indent).append("            case ").append(imports.renderTypeElement(leaf.leafType()))
                        .append(" _ -> ").append(dataResult).append(".success(\"").append(AptUtils.escapeJava(leaf.key())).append("\");\n");
            }

            source.append(indent).append("            default -> ").append(dataResult).append(".error(() -> \"Unknown ")
                    .append(AptUtils.escapeJava(dispatch.element().getSimpleName().toString()))
                    .append(" subtype: \" + value.getClass().getName());\n");
            source.append(indent).append("        },\n");
        } else {
            source.append(indent).append("        value -> ").append(dataResult).append(".success(switch (value) {\n");
            for (DispatchLeaf leaf : dispatch.leaves()) {
                source.append(indent).append("            case ").append(imports.renderTypeElement(leaf.leafType()))
                        .append(" _ -> \"").append(AptUtils.escapeJava(leaf.key())).append("\";\n");
            }

            source.append(indent).append("        }),\n");
        }

        source.append(indent).append("        key -> switch (key) {\n");
        for (DispatchLeaf leaf : dispatch.leaves()) {
            source.append(indent).append("            case \"").append(AptUtils.escapeJava(leaf.key()))
                    .append("\" -> ").append(dataResult).append(".success(").append(renderDispatchLeafCodec(leaf.codec(), imports)).append(");\n");
        }

        source.append(indent).append("            default -> ").append(dataResult).append(".error(() -> \"Unknown ")
                .append(AptUtils.escapeJava(dispatch.element().getSimpleName().toString()))
                .append(" type: \" + key);\n");
        source.append(indent).append("        }\n");
        source.append(indent).append(");\n");
        source.append(indent).append(vis).append("static final ").append(codecType).append('<').append(dispatchType)
                .append("> CODEC = MAP_CODEC.codec();\n");
    }

    private String renderCodecExpr(CodecExpr expr, String ownerFqcn, JavaImportScope imports) {
        return switch (expr) {
            case CodecExpr.Builtin(var constantName) -> imports.renderFqcn(CodecModel.DFU_CODEC) + "." + constantName;
            case CodecExpr.CodecUtilsField(var fieldName) -> imports.renderFqcn(CodecModel.CODEC_UTILS_CLASS) + "." + fieldName;
            case CodecExpr.StaticFieldRef(var ownerType, var fieldName, var isMapCodec) ->
                    imports.renderTypeElement(ownerType) + "." + fieldName + (isMapCodec ? ".codec()" : "");
            case CodecExpr.CompanionRef(var targetType, var targetFqcn) -> {
                String ref = renderCompanionRef(targetType, imports) + ".CODEC";
                if (isCycleEdge(ownerFqcn, targetFqcn)) {
                    yield imports.renderFqcn(CodecModel.DFU_CODEC) + ".lazyInitialized(() -> " + ref + ")";
                }

                yield ref;
            }
            case CodecExpr.EnumCodec(var enumType, var stringRepresentable) -> {
                String utils = imports.renderFqcn(CodecModel.CODEC_UTILS_CLASS);
                String typeRef = imports.renderTypeElement(enumType);
                yield stringRepresentable
                        ? utils + ".stringRepresentableCodec(" + typeRef + "::values)"
                        : utils + ".enumCodec(" + typeRef + ".class)";
            }
            case CodecExpr.CollectionCodec(var kind, var elementCodec) -> {
                String elem = renderCodecExpr(elementCodec, ownerFqcn, imports);
                yield switch (kind) {
                    case JDK_LIST -> elem + ".listOf()";
                    case JDK_SET -> imports.renderFqcn(CodecModel.CODEC_UTILS_CLASS) + ".immutableSet(" + elem + ")";
                    case GUAVA_IMMUTABLE_LIST -> elem + ".listOf().xmap("
                            + imports.renderFqcn(CodecModel.IMMUTABLE_LIST) + "::copyOf, "
                            + imports.renderFqcn(CodecModel.JAVA_UTIL_FUNCTION_FUNCTION) + ".identity())";
                    case GUAVA_IMMUTABLE_SET -> elem + ".listOf().xmap("
                            + imports.renderFqcn(CodecModel.IMMUTABLE_SET) + "::copyOf, "
                            + imports.renderFqcn(CodecModel.IMMUTABLE_SET) + "::asList)";
                };
            }
            case CodecExpr.MapCodec(var kind, var keyCodec, var valueCodec) -> {
                String base = imports.renderFqcn(CodecModel.DFU_CODEC) + ".unboundedMap("
                        + renderCodecExpr(keyCodec, ownerFqcn, imports) + ", "
                        + renderCodecExpr(valueCodec, ownerFqcn, imports) + ")";
                yield switch (kind) {
                    case JDK_MAP -> base;
                    case GUAVA_IMMUTABLE_MAP -> base + ".xmap("
                            + imports.renderFqcn(CodecModel.IMMUTABLE_MAP) + "::copyOf, "
                            + imports.renderFqcn(CodecModel.JAVA_UTIL_FUNCTION_FUNCTION) + ".identity())";
                };
            }
        };
    }

    private static String renderFieldDefault(FieldDefault fieldDefault, JavaImportScope imports) {
        return switch (fieldDefault) {
            case FieldDefault.Literal(var code) -> code;
            case FieldDefault.EnumConstant(var enumType, var constantName) ->
                    imports.renderTypeElement(enumType) + "." + constantName;
            case FieldDefault.EmptyCollection(var kind) -> imports.renderFqcn(kind.fqcn) + ".of()";
            case FieldDefault.EmptyMap(var kind) -> imports.renderFqcn(kind.fqcn) + ".of()";
            case FieldDefault.DefaultInstanceAccessor(var recordType, var fieldName, var getterName) ->
                    imports.renderTypeElement(recordType) + "." + fieldName + "." + getterName + "()";
        };
    }

    private static String renderUnitSource(UnitSource unitSource, JavaImportScope imports) {
        return switch (unitSource) {
            case UnitSource.InstanceField(var recordType, var fieldName) ->
                    imports.renderTypeElement(recordType) + "." + fieldName;
            case UnitSource.Constructor(var recordType) -> "new " + imports.renderTypeElement(recordType) + "()";
        };
    }

    private String renderDispatchLeafCodec(DispatchLeafCodec leafCodec, JavaImportScope imports) {
        return switch (leafCodec) {
            case DispatchLeafCodec.GeneratedCompanion(var leafType, _) -> renderCompanionRef(leafType, imports) + ".MAP_CODEC";
            case DispatchLeafCodec.ManualField(var ownerType, var fieldName) -> imports.renderTypeElement(ownerType) + "." + fieldName;
        };
    }

    private String renderCompanionRef(TypeElement targetType, JavaImportScope imports) {
        List<TypeElement> chain = enclosingTypeChain(targetType);
        TypeElement root = chain.getFirst();
        String rootPkg = AptUtils.packageNameOf(root, elements);
        String topLevelCompanionFqcn = rootPkg.isEmpty()
                ? root.getSimpleName() + "Codec"
                : rootPkg + "." + root.getSimpleName() + "Codec";
        StringBuilder out = new StringBuilder(imports.renderFqcn(topLevelCompanionFqcn));
        for (int index = 1; index < chain.size(); index++) {
            out.append('.').append(chain.get(index).getSimpleName());
        }

        return out.toString();
    }

    private boolean isCycleEdge(String ownerFqcn, String targetFqcn) {
        if (ownerFqcn.equals(targetFqcn)) {
            return true;
        }

        Integer ownerScc = sccIds.get(ownerFqcn);
        Integer targetScc = sccIds.get(targetFqcn);
        return ownerScc != null
                && ownerScc.equals(targetScc)
                && depGraph.hasEdgeConnecting(ownerFqcn, targetFqcn);
    }

    private List<ResolvedField> resolvedFieldsFor(RecordDescriptor rec) {
        List<ResolvedField> resolved = resolvedFieldsByRecord.get(rec.fqcn());
        if (resolved == null) {
            throw new IllegalStateException("Missing resolved fields for " + rec.fqcn());
        }

        return resolved;
    }

    private void collectDescriptorOriginating(GeneratedDescriptor descriptor, Set<Element> originating) {
        switch (descriptor) {
            case RecordDescriptor rec -> {
                for (ResolvedField rf : resolvedFieldsByRecord.getOrDefault(rec.fqcn(), List.of())) {
                    collectCodecExprOriginating(rf.codecExpr(), originating);
                }
            }
            case DispatchDescriptor dispatch -> {
                for (DispatchLeaf leaf : dispatch.leaves()) {
                    originating.add(leaf.leafType());
                    if (leaf.codec() instanceof DispatchLeafCodec.ManualField(var ownerType, _)) {
                        originating.add(ownerType);
                    }
                }
            }
            case EnumDescriptor _ -> {
                // Enum descriptor has no external originating dependencies.
            }
        }
    }

    private static void collectCodecExprOriginating(CodecExpr expr, Set<Element> originating) {
        switch (expr) {
            case CodecExpr.StaticFieldRef(var ownerType, _, _) -> originating.add(ownerType);
            case CodecExpr.CollectionCodec(_, var elementCodec) -> collectCodecExprOriginating(elementCodec, originating);
            case CodecExpr.MapCodec(_, var keyCodec, var valueCodec) -> {
                collectCodecExprOriginating(keyCodec, originating);
                collectCodecExprOriginating(valueCodec, originating);
            }
            case CodecExpr.Builtin _, CodecExpr.CodecUtilsField _, CodecExpr.CompanionRef _, CodecExpr.EnumCodec _ -> {
                // Handled by own originating or built-in runtime types.
            }
        }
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

    private static List<String> assignLambdaParams(List<FieldSpec> fields) {
        Set<String> used = new HashSet<>();
        used.add(BUILDER_PARAM);
        used.add("recordValue");
        List<String> params = new ArrayList<>(fields.size());
        for (FieldSpec field : fields) {
            String raw = field.name();
            String base = raw.length() <= 1 || !SourceVersion.isName(raw) || used.contains(raw)
                    ? "value_" + raw
                    : raw;
            String candidate = base;
            int suffix = 2;
            while (!SourceVersion.isName(candidate) || !used.add(candidate)) {
                candidate = base + "_" + suffix;
                suffix++;
            }

            params.add(candidate);
        }

        return params;
    }
}
