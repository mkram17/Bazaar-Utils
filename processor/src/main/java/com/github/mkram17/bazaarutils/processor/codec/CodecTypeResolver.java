package com.github.mkram17.bazaarutils.processor.codec;

import com.github.mkram17.bazaarutils.processor.codec.CodecModel.CodecExpr;
import com.github.mkram17.bazaarutils.processor.codec.CodecModel.CollectionCodecKind;
import com.github.mkram17.bazaarutils.processor.codec.CodecModel.DepEdgeKind;
import com.github.mkram17.bazaarutils.processor.codec.CodecModel.FieldSpec;
import com.github.mkram17.bazaarutils.processor.codec.CodecModel.IncludedEntry;
import com.github.mkram17.bazaarutils.processor.codec.CodecModel.MapCodecKind;
import com.github.mkram17.bazaarutils.processor.common.AptUtils;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import javax.annotation.processing.Messager;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.WildcardType;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import javax.tools.Diagnostic;

import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;

/** Resolves field/value/key types into single-pass sealed {@link CodecExpr} AST nodes. */
@NullMarked
final class CodecTypeResolver {
    private final Elements elements;
    private final Types types;
    private final Messager messager;
    private final Map<String, IncludedEntry> includedByType;
    private final Map<String, IncludedEntry> namedCodecs;
    private final Map<String, IncludedEntry> keyableByType;
    private final Map<String, TypeElement> generatedTypes;

    CodecTypeResolver(
            Elements elements,
            Types types,
            Messager messager,
            Map<String, IncludedEntry> includedByType,
            Map<String, IncludedEntry> namedCodecs,
            Map<String, IncludedEntry> keyableByType,
            Map<String, TypeElement> generatedTypes
    ) {
        this.elements = elements;
        this.types = types;
        this.messager = messager;
        this.includedByType = includedByType;
        this.namedCodecs = namedCodecs;
        this.keyableByType = keyableByType;
        this.generatedTypes = generatedTypes;
    }

    @Nullable CodecExpr resolveFieldCodec(FieldSpec field, String ownerFqcn, String ownerPkg) {
        TypeMirror targetType = field.optionalInnerType() != null ? field.optionalInnerType() : field.type();
        if (targetType.getKind() == TypeKind.ERROR) {
            return null;
        }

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

            return new CodecExpr.StaticFieldRef(entry.ownerType(), entry.fieldName(), entry.isMapCodec());
        }

        return resolveValueCodec(targetType, ownerFqcn, ownerPkg, field.anchor());
    }

    static void collectDeps(CodecExpr expr, boolean guarded, BiConsumer<String, DepEdgeKind> edgeSink) {
        switch (expr) {
            case CodecExpr.CompanionRef(_, var targetFqcn) ->
                    edgeSink.accept(targetFqcn, guarded ? DepEdgeKind.GUARDED : DepEdgeKind.UNGUARDED);
            case CodecExpr.CollectionCodec(_, var elementCodec) ->
                    collectDeps(elementCodec, true, edgeSink);
            case CodecExpr.MapCodec(_, var keyCodec, var valueCodec) -> {
                collectDeps(keyCodec, true, edgeSink);
                collectDeps(valueCodec, true, edgeSink);
            }
            case CodecExpr.Builtin _, CodecExpr.CodecUtilsField _, CodecExpr.StaticFieldRef _, CodecExpr.EnumCodec _ -> {
                // No same-round generated dependency.
            }
        }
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

    private @Nullable CodecExpr resolveValueCodec(
            TypeMirror type,
            String ownerFqcn,
            String ownerPkg,
            Element anchor
    ) {
        if (type.getKind() == TypeKind.ERROR) {
            return null;
        }

        if (type instanceof WildcardType) {
            messager.printMessage(
                    Diagnostic.Kind.ERROR,
                    "Wildcard type " + AptUtils.renderType(type, types) + " is not supported in @GenerateCodec on " + ownerFqcn,
                    anchor);
            return null;
        }

        String key = AptUtils.canonicalTypeKey(type, types);

        // 1. Direct @IncludedCodec match (wins over built-in collection/primitive resolution).
        IncludedEntry included = includedByType.get(key);
        if (included != null) {
            return new CodecExpr.StaticFieldRef(included.ownerType(), included.fieldName(), included.isMapCodec());
        }

        TypeElement declaredElement = type instanceof DeclaredType declared && declared.asElement() instanceof TypeElement typeElement
                ? typeElement
                : null;
        boolean accessibleFromOwner = declaredElement == null || isAccessibleFrom(declaredElement, ownerPkg);

        // 2. Generated 1-to-1 *Codec companion type in this round.
        TypeElement generatedTarget = generatedTypes.get(key);
        if (generatedTarget != null) {
            if (!accessibleFromOwner) {
                messager.printMessage(
                        Diagnostic.Kind.ERROR,
                        "Cannot reference package-private @GenerateCodec type " + key + " from " + ownerFqcn,
                        anchor);
                return null;
            }

            return new CodecExpr.CompanionRef(generatedTarget, key);
        }

        // 3. Primitives, boxes, and String.
        String builtinConstant = switch (key) {
            case "boolean", "java.lang.Boolean" -> "BOOL";
            case "byte", "java.lang.Byte" -> "BYTE";
            case "short", "java.lang.Short" -> "SHORT";
            case "int", "java.lang.Integer" -> "INT";
            case "long", "java.lang.Long" -> "LONG";
            case "float", "java.lang.Float" -> "FLOAT";
            case "double", "java.lang.Double" -> "DOUBLE";
            case "java.lang.String" -> "STRING";
            default -> null;
        };
        if (builtinConstant != null) {
            return new CodecExpr.Builtin(builtinConstant);
        }

        // 4. Parameterized JDK and Guava immutable collections / maps.
        if (declaredElement != null && type instanceof DeclaredType declared) {
            String rawFqcn = declaredElement.getQualifiedName().toString();
            List<? extends TypeMirror> args = declared.getTypeArguments();

            CollectionCodecKind collectionKind = switch (rawFqcn) {
                case CodecModel.JAVA_UTIL_LIST -> CollectionCodecKind.JDK_LIST;
                case CodecModel.JAVA_UTIL_SET -> CollectionCodecKind.JDK_SET;
                case CodecModel.IMMUTABLE_LIST -> CollectionCodecKind.GUAVA_IMMUTABLE_LIST;
                case CodecModel.IMMUTABLE_SET -> CollectionCodecKind.GUAVA_IMMUTABLE_SET;
                default -> null;
            };
            if (collectionKind != null) {
                if (args.size() != 1) {
                    messager.printMessage(
                            Diagnostic.Kind.ERROR,
                            "Raw " + declaredElement.getSimpleName() + " is not supported in @GenerateCodec on " + ownerFqcn
                                    + "; specify a concrete element type",
                            anchor);
                    return null;
                }

                CodecExpr elem = resolveValueCodec(args.getFirst(), ownerFqcn, ownerPkg, anchor);
                return elem == null ? null : new CodecExpr.CollectionCodec(collectionKind, elem);
            }

            MapCodecKind mapKind = switch (rawFqcn) {
                case CodecModel.JAVA_UTIL_MAP -> MapCodecKind.JDK_MAP;
                case CodecModel.IMMUTABLE_MAP -> MapCodecKind.GUAVA_IMMUTABLE_MAP;
                default -> null;
            };
            if (mapKind != null) {
                if (args.size() != 2) {
                    messager.printMessage(
                            Diagnostic.Kind.ERROR,
                            "Raw " + declaredElement.getSimpleName() + " is not supported in @GenerateCodec on " + ownerFqcn
                                    + "; specify concrete key and value types",
                            anchor);
                    return null;
                }

                CodecExpr keyCodec = resolveKeyCodec(args.get(0), ownerFqcn, ownerPkg, anchor);
                CodecExpr valCodec = resolveValueCodec(args.get(1), ownerFqcn, ownerPkg, anchor);
                if (keyCodec == null || valCodec == null) {
                    return null;
                }

                return new CodecExpr.MapCodec(mapKind, keyCodec, valCodec);
            }

            // 5. Existing public static final Codec<T> CODEC field matching exact value type.
            if (accessibleFromOwner && hasPublicStaticFinalField(declaredElement, "CODEC", CodecModel.DFU_CODEC, key)) {
                return new CodecExpr.StaticFieldRef(declaredElement, "CODEC", false);
            }

            // 6. Compiled *Codec companion already present on the classpath (cross-source-set support).
            String classpathCompanion = CodecCompanionEmitter.companionFqcnOf(declaredElement, elements);
            TypeElement compiledCompanion = elements.getTypeElement(classpathCompanion);
            if (compiledCompanion != null
                    && isAccessibleFrom(compiledCompanion, ownerPkg)
                    && hasPublicStaticFinalField(compiledCompanion, "CODEC", CodecModel.DFU_CODEC, key)) {
                return new CodecExpr.StaticFieldRef(compiledCompanion, "CODEC", false);
            }

            // 7. Enum fallback.
            if (declaredElement.getKind() == ElementKind.ENUM && accessibleFromOwner) {
                return new CodecExpr.EnumCodec(declaredElement, isStringRepresentable(declaredElement));
            }
        }

        messager.printMessage(
                Diagnostic.Kind.ERROR,
                "Cannot resolve Codec for type " + key + " in " + ownerFqcn
                        + " (add @GenerateCodec, declare public static final Codec<" + key + "> CODEC, or register @IncludedCodec)",
                anchor);
        return null;
    }

    private @Nullable CodecExpr resolveKeyCodec(TypeMirror keyType, String ownerFqcn, String ownerPkg, Element anchor) {
        if (keyType.getKind() == TypeKind.ERROR) {
            return null;
        }

        if (keyType instanceof WildcardType) {
            messager.printMessage(
                    Diagnostic.Kind.ERROR,
                    "Wildcard map key type " + AptUtils.renderType(keyType, types)
                            + " is not supported in @GenerateCodec on " + ownerFqcn,
                    anchor);
            return null;
        }

        String key = AptUtils.canonicalTypeKey(keyType, types);

        // Prefer explicit @IncludedCodec(keyable = true) before built-in defaults.
        IncludedEntry keyable = keyableByType.get(key);
        if (keyable != null) {
            return new CodecExpr.StaticFieldRef(keyable.ownerType(), keyable.fieldName(), false);
        }

        switch (key) {
            case "java.lang.String" -> {
                return new CodecExpr.Builtin("STRING");
            }
            case "java.lang.Integer" -> {
                return new CodecExpr.CodecUtilsField("INT_KEY");
            }
            case "java.lang.Long" -> {
                return new CodecExpr.CodecUtilsField("LONG_KEY");
            }
            default -> {
                // Fall through to enum resolution.
            }
        }

        if (keyType instanceof DeclaredType declared
                && declared.asElement() instanceof TypeElement typeElement
                && typeElement.getKind() == ElementKind.ENUM
                && isAccessibleFrom(typeElement, ownerPkg)) {
            TypeElement generatedEnum = generatedTypes.get(key);
            if (generatedEnum != null) {
                return new CodecExpr.CompanionRef(generatedEnum, key);
            }

            if (hasPublicStaticFinalField(typeElement, "CODEC", CodecModel.DFU_CODEC, key)) {
                return new CodecExpr.StaticFieldRef(typeElement, "CODEC", false);
            }

            return new CodecExpr.EnumCodec(typeElement, isStringRepresentable(typeElement));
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

    private boolean isAccessibleFrom(TypeElement target, String ownerPkg) {
        return ownerPkg.equals(AptUtils.packageNameOf(target, elements)) || AptUtils.isPublicChain(target);
    }
}
