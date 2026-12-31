package com.github.mkram17.bazaarutils.processor.codec;

import com.github.mkram17.bazaarutils.processor.codec.CodecModel.DispatchDescriptor;
import com.github.mkram17.bazaarutils.processor.codec.CodecModel.DispatchLeaf;
import com.github.mkram17.bazaarutils.processor.codec.CodecModel.EnumDescriptor;
import com.github.mkram17.bazaarutils.processor.codec.CodecModel.FieldSpec;
import com.github.mkram17.bazaarutils.processor.codec.CodecModel.GeneratedDescriptor;
import com.github.mkram17.bazaarutils.processor.codec.CodecModel.IncludedEntry;
import com.github.mkram17.bazaarutils.processor.codec.CodecModel.RecordDescriptor;
import com.github.mkram17.bazaarutils.processor.codec.CodecModel.ResolvedExpr;
import com.github.mkram17.bazaarutils.processor.common.AptUtils;
import com.google.common.graph.GraphBuilder;
import com.google.common.graph.Graphs;
import com.google.common.graph.ImmutableGraph;
import com.google.common.graph.MutableGraph;
import org.jspecify.annotations.NullMarked;

import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.Filer;
import javax.annotation.processing.Messager;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.annotation.processing.SupportedSourceVersion;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import javax.tools.Diagnostic;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Compile-time annotation processor generating 1-to-1 {@code <Root>Codec.java} companion classes
 * in the same package as each {@code @GenerateCodec} or {@code @GenerateDispatchCodec} declaration.
 */
@NullMarked
@SupportedSourceVersion(SourceVersion.RELEASE_25)
public final class BazaarUtilsCodecProcessor extends AbstractProcessor {
    @SuppressWarnings("NotNullFieldNotInitialized")
    private Elements elements;
    @SuppressWarnings("NotNullFieldNotInitialized")
    private Types types;
    @SuppressWarnings("NotNullFieldNotInitialized")
    private Filer filer;
    @SuppressWarnings("NotNullFieldNotInitialized")
    private Messager messager;
    @SuppressWarnings("NotNullFieldNotInitialized")
    private CodecDescriptorParser parser;
    private boolean emitted;

    @Override
    public synchronized void init(ProcessingEnvironment processingEnv) {
        super.init(processingEnv);
        this.elements = processingEnv.getElementUtils();
        this.types = processingEnv.getTypeUtils();
        this.filer = processingEnv.getFiler();
        this.messager = processingEnv.getMessager();
        this.parser = new CodecDescriptorParser(this.elements, this.types, this.messager);
    }

    @Override
    public Set<String> getSupportedAnnotationTypes() {
        return Set.of(CodecModel.GENERATE_CODEC, CodecModel.GENERATE_DISPATCH_CODEC, CodecModel.INCLUDED_CODEC);
    }

    @Override
    public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {
        if (roundEnv.processingOver()) {
            return false;
        }

        TypeElement genCodecAnn = elements.getTypeElement(CodecModel.GENERATE_CODEC);
        TypeElement genDispatchAnn = elements.getTypeElement(CodecModel.GENERATE_DISPATCH_CODEC);
        TypeElement includedAnn = elements.getTypeElement(CodecModel.INCLUDED_CODEC);

        Set<? extends Element> genCodecs = genCodecAnn != null ? roundEnv.getElementsAnnotatedWith(genCodecAnn) : Set.of();
        Set<? extends Element> genDispatches = genDispatchAnn != null ? roundEnv.getElementsAnnotatedWith(genDispatchAnn) : Set.of();
        Set<? extends Element> includedFields = includedAnn != null ? roundEnv.getElementsAnnotatedWith(includedAnn) : Set.of();

        if (genCodecs.isEmpty() && genDispatches.isEmpty()) {
            if (!includedFields.isEmpty()) {
                collectIncludedEntries(includedFields, new LinkedHashMap<>(), new LinkedHashMap<>(), new LinkedHashMap<>());
            }

            return false;
        }

        if (emitted) {
            messager.printMessage(
                    Diagnostic.Kind.ERROR,
                    "Additional codec annotations appeared in a later round after companion codecs were already emitted");

            return false;
        }

        emitted = true;
        processAll(genCodecs, genDispatches, includedFields);
        return false;
    }

    private void processAll(
            Set<? extends Element> rawGenCodecs,
            Set<? extends Element> rawGenDispatches,
            Set<? extends Element> rawIncludedFields
    ) {
        Map<String, IncludedEntry> includedByType = new LinkedHashMap<>();
        Map<String, IncludedEntry> namedCodecs = new LinkedHashMap<>();
        Map<String, IncludedEntry> keyableByType = new LinkedHashMap<>();
        boolean hasErrors = collectIncludedEntries(rawIncludedFields, includedByType, namedCodecs, keyableByType);

        Map<String, TypeElement> recordTypes = new TreeMap<>();
        Map<String, Boolean> recordInlineFlags = new LinkedHashMap<>();
        Map<String, TypeElement> enumTypes = new TreeMap<>();
        for (Element raw : rawGenCodecs) {
            if (!(raw instanceof TypeElement typeElement)) {
                messager.printMessage(Diagnostic.Kind.ERROR, "@GenerateCodec can only annotate records or enums", raw);
                hasErrors = true;
                continue;
            }

            if (!AptUtils.isAccessibleInPackage(typeElement)) {
                messager.printMessage(
                        Diagnostic.Kind.ERROR,
                        "@GenerateCodec type " + typeElement.getQualifiedName() + " (and enclosing types) must not be private",
                        typeElement);
                hasErrors = true;
                continue;
            }

            if (!typeElement.getTypeParameters().isEmpty()) {
                messager.printMessage(
                        Diagnostic.Kind.ERROR,
                        "@GenerateCodec type " + typeElement.getQualifiedName() + " cannot declare type parameters",
                        typeElement);
                hasErrors = true;
                continue;
            }

            boolean inline = AptUtils.getBooleanAttr(typeElement, CodecModel.GENERATE_CODEC, "inline", false, elements);
            String fqcn = typeElement.getQualifiedName().toString();
            if (typeElement.getKind() == ElementKind.RECORD) {
                recordTypes.put(fqcn, typeElement);
                recordInlineFlags.put(fqcn, inline);
            } else if (typeElement.getKind() == ElementKind.ENUM) {
                if (inline) {
                    messager.printMessage(
                            Diagnostic.Kind.ERROR,
                            "@GenerateCodec(inline = true) is only valid on 1-component records, not enum " + fqcn,
                            typeElement);
                    hasErrors = true;
                    continue;
                }

                enumTypes.put(fqcn, typeElement);
            } else {
                messager.printMessage(Diagnostic.Kind.ERROR, "@GenerateCodec can only annotate records or enums", raw);
                hasErrors = true;
            }
        }

        Map<String, TypeElement> dispatchTypes = new TreeMap<>();
        Map<String, List<TypeMirror>> explicitSubtypesByDispatch = new LinkedHashMap<>();
        for (Element raw : rawGenDispatches) {
            if (!(raw instanceof TypeElement typeElement)) {
                messager.printMessage(
                        Diagnostic.Kind.ERROR,
                        "@GenerateDispatchCodec can only annotate interfaces or abstract classes",
                        raw);
                hasErrors = true;
                continue;
            }

            if (!typeElement.getTypeParameters().isEmpty()) {
                messager.printMessage(
                        Diagnostic.Kind.ERROR,
                        "@GenerateDispatchCodec type " + typeElement.getQualifiedName() + " cannot declare type parameters",
                        typeElement);
                hasErrors = true;
                continue;
            }

            List<TypeMirror> explicitSubtypes = AptUtils.getTypeListAttr(typeElement, CodecModel.GENERATE_DISPATCH_CODEC, "subtypes", elements);
            boolean hasExplicitSubtypes = !explicitSubtypes.isEmpty();
            if (!hasExplicitSubtypes
                    && (typeElement.getKind() != ElementKind.INTERFACE || !typeElement.getModifiers().contains(Modifier.SEALED))) {
                messager.printMessage(
                        Diagnostic.Kind.ERROR,
                        "@GenerateDispatchCodec without explicit subtypes can only annotate sealed interfaces",
                        raw);
                hasErrors = true;
                continue;
            }

            if (hasExplicitSubtypes
                    && typeElement.getKind() != ElementKind.INTERFACE
                    && !(typeElement.getKind() == ElementKind.CLASS && typeElement.getModifiers().contains(Modifier.ABSTRACT))) {
                messager.printMessage(
                        Diagnostic.Kind.ERROR,
                        "@GenerateDispatchCodec with explicit subtypes requires an interface or abstract class",
                        raw);
                hasErrors = true;
                continue;
            }

            if (!AptUtils.isAccessibleInPackage(typeElement)) {
                messager.printMessage(
                        Diagnostic.Kind.ERROR,
                        "@GenerateDispatchCodec type " + typeElement.getQualifiedName() + " (and enclosing types) must not be private",
                        typeElement);
                hasErrors = true;
                continue;
            }

            String dispatchFqcn = typeElement.getQualifiedName().toString();
            dispatchTypes.put(dispatchFqcn, typeElement);
            explicitSubtypesByDispatch.put(dispatchFqcn, explicitSubtypes);
        }

        if (hasErrors) {
            return;
        }

        Map<String, String> companionFqcns = new LinkedHashMap<>();
        for (var entry : recordTypes.entrySet()) {
            companionFqcns.put(entry.getKey(), CodecCompanionEmitter.companionFqcnOf(entry.getValue(), elements));
        }

        for (var entry : enumTypes.entrySet()) {
            companionFqcns.put(entry.getKey(), CodecCompanionEmitter.companionFqcnOf(entry.getValue(), elements));
        }

        for (var entry : dispatchTypes.entrySet()) {
            companionFqcns.put(entry.getKey(), CodecCompanionEmitter.companionFqcnOf(entry.getValue(), elements));
        }

        CodecTypeResolver resolver = new CodecTypeResolver(
                elements, types, messager, includedByType, namedCodecs, keyableByType, companionFqcns);

        List<GeneratedDescriptor> allDescriptors = new ArrayList<>();
        List<RecordDescriptor> records = new ArrayList<>();
        Set<String> nonInlineRecordFqcns = new LinkedHashSet<>();

        for (var entry : recordTypes.entrySet()) {
            boolean inline = Boolean.TRUE.equals(recordInlineFlags.get(entry.getKey()));
            RecordDescriptor desc = parser.describeRecord(
                    entry.getValue(), entry.getKey(), companionFqcns.get(entry.getKey()), inline);
            if (desc == null) {
                hasErrors = true;
                continue;
            }

            records.add(desc);
            allDescriptors.add(desc);
            if (!desc.inline()) {
                nonInlineRecordFqcns.add(desc.fqcn());
            }
        }

        for (var entry : enumTypes.entrySet()) {
            allDescriptors.add(new EnumDescriptor(
                    entry.getValue(),
                    entry.getKey(),
                    companionFqcns.get(entry.getKey()),
                    entry.getValue().getModifiers().contains(Modifier.PUBLIC),
                    resolver.isStringRepresentable(entry.getValue())));
        }

        List<DispatchDescriptor> dispatches = new ArrayList<>();
        for (var entry : dispatchTypes.entrySet()) {
            DispatchDescriptor desc = parser.describeDispatch(
                    entry.getValue(), entry.getKey(), companionFqcns.get(entry.getKey()),
                    explicitSubtypesByDispatch.getOrDefault(entry.getKey(), List.of()),
                    companionFqcns, nonInlineRecordFqcns, resolver);
            if (desc == null) {
                hasErrors = true;
                continue;
            }

            dispatches.add(desc);
            allDescriptors.add(desc);
        }

        if (hasErrors) {
            return;
        }

        // First pass: validate field resolution and build Guava dependency graph for true cycle detection.
        MutableGraph<String> depGraph = GraphBuilder.directed().allowsSelfLoops(true).build();
        for (String fqcn : companionFqcns.keySet()) {
            depGraph.addNode(fqcn);
        }

        for (RecordDescriptor rec : records) {
            if (rec.fields().isEmpty()) {
                continue;
            }

            String ownerPkg = AptUtils.packageNameOf(rec.element(), elements);
            for (FieldSpec field : rec.fields()) {
                ResolvedExpr resolved = resolver.resolveFieldCodec(field, rec.fqcn(), ownerPkg, null);
                if (resolved == null) {
                    hasErrors = true;
                    continue;
                }

                for (String target : resolved.generatedDeps()) {
                    depGraph.putEdge(rec.fqcn(), target);
                }
            }
        }

        for (DispatchDescriptor dispatch : dispatches) {
            for (DispatchLeaf leaf : dispatch.leaves()) {
                if (nonInlineRecordFqcns.contains(leaf.fqcn())) {
                    depGraph.putEdge(dispatch.fqcn(), leaf.fqcn());
                }
            }
        }

        if (hasErrors) {
            return;
        }

        ImmutableGraph<String> depClosure = Graphs.transitiveClosure(depGraph);
        CodecCompanionEmitter emitter = new CodecCompanionEmitter(elements, filer, messager, resolver, depClosure);
        emitter.emitAll(allDescriptors);
    }

    private boolean collectIncludedEntries(
            Set<? extends Element> rawIncludedFields,
            Map<String, IncludedEntry> includedByType,
            Map<String, IncludedEntry> namedCodecs,
            Map<String, IncludedEntry> keyableByType
    ) {
        boolean hasErrors = false;
        for (Element raw : rawIncludedFields) {
            if (!(raw instanceof VariableElement field) || field.getKind() != ElementKind.FIELD) {
                messager.printMessage(Diagnostic.Kind.ERROR, "@IncludedCodec can only annotate fields", raw);
                hasErrors = true;
                continue;
            }

            IncludedEntry entry = parser.validateIncludedField(field);
            if (entry == null) {
                hasErrors = true;
                continue;
            }

            if (!entry.named().isEmpty()) {
                IncludedEntry existing = namedCodecs.putIfAbsent(entry.named(), entry);
                if (existing != null) {
                    messager.printMessage(
                            Diagnostic.Kind.ERROR,
                            "Duplicate @IncludedCodec(named = \"" + entry.named() + "\") on " + entry.fieldExpr()
                                    + " (already declared on " + existing.fieldExpr() + ")",
                            field);
                    hasErrors = true;
                }

                if (entry.keyable()) {
                    messager.printMessage(
                            Diagnostic.Kind.ERROR,
                            "@IncludedCodec(named = \"" + entry.named() + "\") cannot also set keyable = true on " + entry.fieldExpr(),
                            field);
                    hasErrors = true;
                }
            } else {
                IncludedEntry existing = includedByType.putIfAbsent(entry.valueTypeKey(), entry);
                if (existing != null) {
                    messager.printMessage(
                            Diagnostic.Kind.ERROR,
                            "Duplicate @IncludedCodec for type " + entry.valueTypeKey() + " on " + entry.fieldExpr()
                                    + " (already declared on " + existing.fieldExpr() + ")",
                            field);
                    hasErrors = true;
                }

                if (entry.keyable()) {
                    IncludedEntry existingKey = keyableByType.putIfAbsent(entry.valueTypeKey(), entry);
                    if (existingKey != null) {
                        messager.printMessage(
                                Diagnostic.Kind.ERROR,
                                "Duplicate @IncludedCodec(keyable = true) for type " + entry.valueTypeKey() + " on "
                                        + entry.fieldExpr() + " (already declared on " + existingKey.fieldExpr() + ")",
                                field);
                        hasErrors = true;
                    }
                }
            }
        }

        return hasErrors;
    }
}
