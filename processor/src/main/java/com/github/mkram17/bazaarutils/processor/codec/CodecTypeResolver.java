package com.github.mkram17.bazaarutils.processor.codec;

import com.github.mkram17.bazaarutils.processor.codec.CodecModel.FieldSpec;
import com.github.mkram17.bazaarutils.processor.codec.CodecModel.IncludedEntry;
import com.github.mkram17.bazaarutils.processor.codec.CodecModel.ResolvedExpr;
import com.github.mkram17.bazaarutils.processor.common.AptUtils;
import com.google.common.collect.Sets;
import com.google.common.graph.ImmutableGraph;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import javax.annotation.processing.Messager;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import javax.tools.Diagnostic;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** Resolves field/value/key types into DFU {@code Codec} expressions targeting 1-to-1 {@code *Codec} companions. */
@NullMarked
final class CodecTypeResolver {
    private final Elements elements;
    private final Types types;
    private final Messager messager;
    private final Map<String, IncludedEntry> includedByType;
    private final Map<String, IncludedEntry> namedCodecs;
    private final Map<String, IncludedEntry> keyableByType;
    private final Map<String, String> companionFqcns;

    CodecTypeResolver(
            Elements elements,
            Types types,
            Messager messager,
            Map<String, IncludedEntry> includedByType,
            Map<String, IncludedEntry> namedCodecs,
            Map<String, IncludedEntry> keyableByType,
            Map<String, String> companionFqcns
    ) {
        this.elements = elements;
        this.types = types;
        this.messager = messager;
        this.includedByType = includedByType;
        this.namedCodecs = namedCodecs;
        this.keyableByType = keyableByType;
        this.companionFqcns = companionFqcns;
    }

    @Nullable ResolvedExpr resolveFieldCodec(
            FieldSpec field,
            String ownerFqcn,
            String ownerPkg,
            @Nullable ImmutableGraph<String> depClosure
    ) {
        TypeMirror targetType = field.optionalInnerType() != null ? field.optionalInnerType() : field.type();
        if (!field.namedCodec().isEmpty()) {
            IncludedEntry entry = namedCodecs.get(field.namedCodec());
            if (entry == null) {
                messager.printMessage(
                        Diagnostic.Kind.ERROR,
                        "Unknown @NamedCodec(\"" + field.namedCodec() + "\") on " + ownerFqcn + "." + field.name(),
                        field.anchor());

                return null;
            }

            String expectedKey = AptUtils.canonicalTypeKey(targetType, types);
            if (!entry.valueTypeKey().equals(expectedKey)) {
                messager.printMessage(
                        Diagnostic.Kind.ERROR,
                        "@NamedCodec(\"" + field.namedCodec() + "\") provides " + entry.valueTypeKey()
                                + " but " + ownerFqcn + "." + field.name() + " requires " + expectedKey,
                        field.anchor());

                return null;
            }

            String expr = entry.isMapCodec() ? entry.fieldExpr() + ".codec()" : entry.fieldExpr();
            return ResolvedExpr.plain(expr);
        }

        return resolveValueCodec(targetType, ownerFqcn, ownerPkg, field.anchor(), depClosure);
    }

    boolean hasPublicStaticFinalField(
            TypeElement typeElement,
            String fieldName,
            String expectedRawFqcn,
            String expectedTypeArgKey
    ) {
        for (VariableElement field : ElementFilter.fieldsIn(typeElement.getEnclosedElements())) {
            if (!field.getSimpleName().contentEquals(fieldName) || !AptUtils.isPublicStaticFinal(field)) {
                continue;
            }

            if (field.asType() instanceof DeclaredType declared
                    && declared.asElement() instanceof TypeElement fieldRaw
                    && fieldRaw.getQualifiedName().contentEquals(expectedRawFqcn)
                    && declared.getTypeArguments().size() == 1
                    && AptUtils.canonicalTypeKey(declared.getTypeArguments().getFirst(), types).equals(expectedTypeArgKey)) {
                return true;
            }
        }

        return false;
    }

    private @Nullable ResolvedExpr resolveValueCodec(
            TypeMirror type,
            String ownerFqcn,
            String ownerPkg,
            Element anchor,
            @Nullable ImmutableGraph<String> depClosure
    ) {
        String key = AptUtils.canonicalTypeKey(type, types);

        // 1. Direct @IncludedCodec match.
        IncludedEntry included = includedByType.get(key);
        if (included != null) {
            String expr = included.isMapCodec() ? included.fieldExpr() + ".codec()" : included.fieldExpr();

            return ResolvedExpr.plain(expr);
        }

        TypeElement declaredElement = type instanceof DeclaredType declared && declared.asElement() instanceof TypeElement typeElement
                ? typeElement
                : null;
        boolean accessibleFromOwner = declaredElement == null || isAccessibleFrom(declaredElement, ownerPkg);

        // 2. Generated 1-to-1 *Codec companion type in this round.
        String companionFqcn = companionFqcns.get(key);
        if (companionFqcn != null) {
            if (!accessibleFromOwner) {
                messager.printMessage(
                        Diagnostic.Kind.ERROR,
                        "Cannot reference package-private @GenerateCodec type " + key + " from " + ownerFqcn,
                        anchor);

                return null;
            }

            String ref = companionFqcn + ".CODEC";
            if (depClosure != null && isCyclicEdge(depClosure, ownerFqcn, key)) {
                return new ResolvedExpr("Codec.lazyInitialized(() -> " + ref + ")", Set.of(key));
            }

            return new ResolvedExpr(ref, Set.of(key));
        }

        // 3. Primitives, boxes, and String.
        String primitiveCodec = switch (key) {
            case "boolean", "java.lang.Boolean" -> "Codec.BOOL";
            case "byte", "java.lang.Byte" -> "Codec.BYTE";
            case "short", "java.lang.Short" -> "Codec.SHORT";
            case "int", "java.lang.Integer" -> "Codec.INT";
            case "long", "java.lang.Long" -> "Codec.LONG";
            case "float", "java.lang.Float" -> "Codec.FLOAT";
            case "double", "java.lang.Double" -> "Codec.DOUBLE";
            case "java.lang.String" -> "Codec.STRING";
            default -> null;
        };
        if (primitiveCodec != null) {
            return ResolvedExpr.plain(primitiveCodec);
        }

        // 4. Parameterized collections.
        if (declaredElement != null && type instanceof DeclaredType declared) {
            String rawFqcn = declaredElement.getQualifiedName().toString();
            List<? extends TypeMirror> args = declared.getTypeArguments();

            if ("java.util.List".equals(rawFqcn) && args.size() == 1) {
                ResolvedExpr elem = resolveValueCodec(args.getFirst(), ownerFqcn, ownerPkg, anchor, depClosure);
                return elem == null ? null : new ResolvedExpr(elem.expr() + ".listOf()", elem.generatedDeps());
            }

            if ("java.util.Set".equals(rawFqcn) && args.size() == 1) {
                ResolvedExpr elem = resolveValueCodec(args.getFirst(), ownerFqcn, ownerPkg, anchor, depClosure);
                return elem == null
                        ? null
                        : new ResolvedExpr(CodecModel.CODEC_UTILS_CLASS + ".immutableSet(" + elem.expr() + ")", elem.generatedDeps());
            }

            if ("java.util.Map".equals(rawFqcn) && args.size() == 2) {
                ResolvedExpr keyCodec = resolveKeyCodec(args.get(0), ownerPkg, anchor);
                ResolvedExpr valCodec = resolveValueCodec(args.get(1), ownerFqcn, ownerPkg, anchor, depClosure);
                if (keyCodec == null || valCodec == null) {
                    return null;
                }

                Set<String> combinedDeps = Set.copyOf(Sets.union(keyCodec.generatedDeps(), valCodec.generatedDeps()));
                return new ResolvedExpr(
                        "Codec.unboundedMap(" + keyCodec.expr() + ", " + valCodec.expr() + ")",
                        combinedDeps);
            }

            // 5. Existing public static final Codec<T> CODEC field matching exact value type.
            if (accessibleFromOwner && hasPublicStaticFinalField(declaredElement, "CODEC", CodecModel.DFU_CODEC, key)) {
                return ResolvedExpr.plain(declaredElement.getQualifiedName() + ".CODEC");
            }

            // 6. Compiled *Codec companion already present on the classpath (cross-source-set support).
            String classpathCompanion = CodecCompanionEmitter.companionFqcnOf(declaredElement, elements);
            TypeElement compiledCompanion = elements.getTypeElement(classpathCompanion);
            if (compiledCompanion != null
                    && isAccessibleFrom(compiledCompanion, ownerPkg)
                    && hasPublicStaticFinalField(compiledCompanion, "CODEC", CodecModel.DFU_CODEC, key)) {
                return ResolvedExpr.plain(classpathCompanion + ".CODEC");
            }

            // 7. Enum fallback.
            if (declaredElement.getKind() == ElementKind.ENUM && accessibleFromOwner) {
                return ResolvedExpr.plain(enumCodecExpr(declaredElement));
            }
        }

        messager.printMessage(
                Diagnostic.Kind.ERROR,
                "Cannot resolve Codec for type " + key + " in " + ownerFqcn
                        + " (add @GenerateCodec, declare public static final Codec<" + key + "> CODEC, or register @IncludedCodec)",
                anchor);

        return null;
    }

    private @Nullable ResolvedExpr resolveKeyCodec(TypeMirror keyType, String ownerPkg, Element anchor) {
        String key = AptUtils.canonicalTypeKey(keyType, types);

        // Prefer explicit @IncludedCodec(keyable = true) before built-in defaults.
        IncludedEntry keyable = keyableByType.get(key);
        if (keyable != null) {
            return ResolvedExpr.plain(keyable.fieldExpr());
        }

        switch (key) {
            case "java.lang.String":
                return ResolvedExpr.plain("Codec.STRING");
            case "java.lang.Integer":
                return ResolvedExpr.plain(CodecModel.CODEC_UTILS_CLASS + ".INT_KEY");
            case "java.lang.Long":
                return ResolvedExpr.plain(CodecModel.CODEC_UTILS_CLASS + ".LONG_KEY");
            default:
                break;
        }

        if (keyType instanceof DeclaredType declared
                && declared.asElement() instanceof TypeElement typeElement
                && typeElement.getKind() == ElementKind.ENUM
                && isAccessibleFrom(typeElement, ownerPkg)) {
            String companionFqcn = companionFqcns.get(key);
            if (companionFqcn != null) {
                return ResolvedExpr.plain(companionFqcn + ".CODEC");
            }

            if (hasPublicStaticFinalField(typeElement, "CODEC", CodecModel.DFU_CODEC, key)) {
                return ResolvedExpr.plain(typeElement.getQualifiedName() + ".CODEC");
            }

            return ResolvedExpr.plain(enumCodecExpr(typeElement));
        }

        messager.printMessage(
                Diagnostic.Kind.ERROR,
                "Map key type " + key + " is not keyable; register an @IncludedCodec(keyable = true)",
                anchor);

        return null;
    }

    boolean isStringRepresentable(TypeElement typeElement) {
        TypeElement stringRepresentable = elements.getTypeElement(CodecModel.MC_STRING_REPRESENTABLE);
        return stringRepresentable != null && types.isAssignable(typeElement.asType(), stringRepresentable.asType());
    }

    private String enumCodecExpr(TypeElement enumElement) {
        if (isStringRepresentable(enumElement)) {
            return CodecModel.CODEC_UTILS_CLASS + ".stringRepresentableCodec(" + enumElement.getQualifiedName() + "::values)";
        }
        return CodecModel.CODEC_UTILS_CLASS + ".enumCodec(" + enumElement.getQualifiedName() + ".class)";
    }

    private boolean isAccessibleFrom(TypeElement target, String ownerPkg) {
        return ownerPkg.equals(AptUtils.packageNameOf(target, elements)) || AptUtils.isPublicChain(target);
    }

    private static boolean isCyclicEdge(ImmutableGraph<String> depClosure, String source, String target) {
        if (source.equals(target)) {
            return true;
        }

        return depClosure.nodes().contains(target) && depClosure.hasEdgeConnecting(target, source);
    }
}
