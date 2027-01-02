package com.github.mkram17.bazaarutils.processor.codec;

import com.github.mkram17.bazaarutils.processor.codec.CodecModel.CollectionCodecKind;
import com.github.mkram17.bazaarutils.processor.codec.CodecModel.DispatchDescriptor;
import com.github.mkram17.bazaarutils.processor.codec.CodecModel.DispatchLeaf;
import com.github.mkram17.bazaarutils.processor.codec.CodecModel.DispatchLeafCodec;
import com.github.mkram17.bazaarutils.processor.codec.CodecModel.FieldDefault;
import com.github.mkram17.bazaarutils.processor.codec.CodecModel.FieldSpec;
import com.github.mkram17.bazaarutils.processor.codec.CodecModel.IncludedEntry;
import com.github.mkram17.bazaarutils.processor.codec.CodecModel.MapCodecKind;
import com.github.mkram17.bazaarutils.processor.codec.CodecModel.RecordDescriptor;
import com.github.mkram17.bazaarutils.processor.codec.CodecModel.UnitSource;
import com.github.mkram17.bazaarutils.processor.common.AptUtils;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.annotation.processing.Messager;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.RecordComponentElement;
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

/** Validates and parses {@code @IncludedCodec}, {@code @GenerateCodec}, and {@code @GenerateDispatchCodec} declarations. */
@NullMarked
final class CodecDescriptorParser {
    private static final int MAX_RECORD_COMPONENTS = 16;

    private static final List<String> DEFAULT_ANNOTATIONS = List.of(
            CodecModel.DEFAULT_INT,
            CodecModel.DEFAULT_LONG,
            CodecModel.DEFAULT_DOUBLE,
            CodecModel.DEFAULT_BOOLEAN,
            CodecModel.DEFAULT_STRING,
            CodecModel.DEFAULT_ENUM,
            CodecModel.DEFAULT_EMPTY,
            CodecModel.USE_DEFAULT
    );

    private sealed interface DefaultParseResult permits
            DefaultParseResult.None,
            DefaultParseResult.Valid,
            DefaultParseResult.Invalid {
        enum None implements DefaultParseResult {
            INSTANCE
        }

        record Valid(FieldDefault value) implements DefaultParseResult {}

        enum Invalid implements DefaultParseResult {
            INSTANCE
        }
    }

    private final Elements elements;
    private final Types types;
    private final Messager messager;

    CodecDescriptorParser(Elements elements, Types types, Messager messager) {
        this.elements = elements;
        this.types = types;
        this.messager = messager;
    }

    @Nullable IncludedEntry validateIncludedField(VariableElement field) {
        if (!AptUtils.isPublicStaticFinal(field)) {
            messager.printMessage(
                    Diagnostic.Kind.ERROR,
                    "@IncludedCodec field " + field.getSimpleName() + " must be public static final",
                    field);
            return null;
        }

        if (!(field.getEnclosingElement() instanceof TypeElement enclosing) || !AptUtils.isPublicChain(enclosing)) {
            messager.printMessage(Diagnostic.Kind.ERROR, "@IncludedCodec enclosing type must be public", field);
            return null;
        }

        if (!(field.asType() instanceof DeclaredType declared)
                || !(declared.asElement() instanceof TypeElement rawElement)
                || declared.getTypeArguments().size() != 1) {
            messager.printMessage(Diagnostic.Kind.ERROR, "@IncludedCodec field must have type Codec<T> or MapCodec<T>", field);
            return null;
        }

        String rawFqcn = rawElement.getQualifiedName().toString();
        boolean isMapCodec;
        if (CodecModel.DFU_CODEC.equals(rawFqcn)) {
            isMapCodec = false;
        } else if (CodecModel.DFU_MAP_CODEC.equals(rawFqcn)) {
            isMapCodec = true;
        } else {
            messager.printMessage(
                    Diagnostic.Kind.ERROR,
                    "@IncludedCodec field must have type Codec<T> or MapCodec<T>, found " + rawFqcn,
                    field);
            return null;
        }

        String named = AptUtils.getStringAttr(field, CodecModel.INCLUDED_CODEC, "named", "", elements);
        boolean keyable = AptUtils.getBooleanAttr(field, CodecModel.INCLUDED_CODEC, "keyable", false, elements);
        if (keyable && isMapCodec) {
            messager.printMessage(
                    Diagnostic.Kind.ERROR,
                    "@IncludedCodec(keyable = true) requires Codec<T>, not MapCodec<T>",
                    field);
            return null;
        }

        String valueTypeKey = AptUtils.canonicalTypeKey(declared.getTypeArguments().getFirst(), types);
        return new IncludedEntry(enclosing, field.getSimpleName().toString(), valueTypeKey, isMapCodec, keyable, named);
    }

    @Nullable RecordDescriptor describeRecord(
            TypeElement typeElement,
            String fqcn,
            String companionFqcn,
            boolean inline
    ) {
        boolean isPublic = typeElement.getModifiers().contains(Modifier.PUBLIC);
        List<? extends RecordComponentElement> rawComponents = typeElement.getRecordComponents();
        List<ExecutableElement> creators = ElementFilter.methodsIn(typeElement.getEnclosedElements()).stream()
                .filter(method -> AptUtils.findAnnotation(method, CodecModel.CODEC_CREATOR) != null)
                .toList();

        if (creators.size() > 1) {
            messager.printMessage(
                    Diagnostic.Kind.ERROR,
                    "@GenerateCodec record " + fqcn + " may declare at most one @CodecCreator method",
                    typeElement);
            return null;
        }

        List<VariableElement> defaultFields = ElementFilter.fieldsIn(typeElement.getEnclosedElements()).stream()
                .filter(field -> AptUtils.findAnnotation(field, CodecModel.CODEC_DEFAULT) != null)
                .toList();

        if (defaultFields.size() > 1) {
            messager.printMessage(
                    Diagnostic.Kind.ERROR,
                    "@GenerateCodec record " + fqcn + " may declare at most one @CodecDefault field",
                    typeElement);
            return null;
        }

        ExecutableElement creator = creators.isEmpty() ? null : creators.getFirst();
        VariableElement defaultField = defaultFields.isEmpty() ? null : defaultFields.getFirst();
        String defaultFieldName = null;
        if (defaultField != null) {
            if (inline) {
                messager.printMessage(
                        Diagnostic.Kind.ERROR,
                        "@CodecDefault is not supported on @GenerateCodec(inline = true) record " + fqcn,
                        defaultField);
                return null;
            }

            if (rawComponents.isEmpty()) {
                messager.printMessage(
                        Diagnostic.Kind.ERROR,
                        "@CodecDefault is not supported on 0-component record " + fqcn,
                        defaultField);
                return null;
            }

            Set<Modifier> defaultMods = defaultField.getModifiers();
            if (!defaultMods.contains(Modifier.STATIC) || !defaultMods.contains(Modifier.FINAL) || defaultMods.contains(Modifier.PRIVATE)) {
                messager.printMessage(
                        Diagnostic.Kind.ERROR,
                        "@CodecDefault field must be static final and non-private on " + fqcn,
                        defaultField);
                return null;
            }

            if (!types.isSameType(types.erasure(defaultField.asType()), types.erasure(typeElement.asType()))) {
                messager.printMessage(
                        Diagnostic.Kind.ERROR,
                        "@CodecDefault field must have type " + fqcn,
                        defaultField);
                return null;
            }

            defaultFieldName = defaultField.getSimpleName().toString();
        }

        if (inline) {
            if (creator != null) {
                messager.printMessage(
                        Diagnostic.Kind.ERROR,
                        "@CodecCreator is not supported on @GenerateCodec(inline = true) record " + fqcn,
                        creator);
                return null;
            }

            if (rawComponents.size() != 1) {
                messager.printMessage(
                        Diagnostic.Kind.ERROR,
                        "@GenerateCodec(inline = true) requires exactly 1 record component on " + fqcn,
                        typeElement);
                return null;
            }
        }

        if (rawComponents.isEmpty()) {
            if (creator != null) {
                messager.printMessage(
                        Diagnostic.Kind.ERROR,
                        "@CodecCreator is not supported on 0-component record " + fqcn,
                        creator);
                return null;
            }

            UnitSource unitSource = findInstanceFieldSource(typeElement);
            if (unitSource == null) {
                unitSource = new UnitSource.Constructor(typeElement);
            }

            return new RecordDescriptor(typeElement, fqcn, companionFqcn, isPublic, false, unitSource, null, List.of());
        }

        if (creator != null) {
            return describeRecordWithCreator(typeElement, fqcn, companionFqcn, isPublic, rawComponents, creator, defaultFieldName);
        }

        if (rawComponents.size() > MAX_RECORD_COMPONENTS) {
            messager.printMessage(
                    Diagnostic.Kind.ERROR,
                    "@GenerateCodec record " + fqcn + " has " + rawComponents.size()
                            + " components (maximum supported by RecordCodecBuilder is " + MAX_RECORD_COMPONENTS + ")",
                    typeElement);
            return null;
        }

        List<FieldSpec> fields = new ArrayList<>(rawComponents.size());
        Set<String> seenKeys = new LinkedHashSet<>();
        boolean hasErrors = false;
        for (RecordComponentElement comp : rawComponents) {
            FieldSpec spec = describeField(
                    comp, null, comp.getSimpleName().toString(), comp.getSimpleName().toString(),
                    comp.asType(), comp.asType().getKind().isPrimitive(), typeElement, fqcn, defaultFieldName);
            if (spec == null) {
                hasErrors = true;
                continue;
            }

            if (!seenKeys.add(spec.jsonKey())) {
                messager.printMessage(
                        Diagnostic.Kind.ERROR,
                        "Duplicate serialized JSON key \"" + spec.jsonKey() + "\" on " + fqcn + "." + spec.name(),
                        comp);
                hasErrors = true;
                continue;
            }

            if (inline && (spec.nullable() || spec.isOptionalField() || spec.defaultValue() != null)) {
                messager.printMessage(
                        Diagnostic.Kind.ERROR,
                        "@GenerateCodec(inline = true) does not allow @Nullable, Optional<T>, OptionalLong, or @Default* on "
                                + fqcn + "." + spec.name(),
                        comp);
                hasErrors = true;
                continue;
            }

            fields.add(spec);
        }

        return hasErrors ? null : new RecordDescriptor(typeElement, fqcn, companionFqcn, isPublic, inline, null, null, fields);
    }

    @Nullable DispatchDescriptor describeDispatch(
            TypeElement dispatchType,
            String fqcn,
            String companionFqcn,
            List<TypeMirror> explicitSubtypes,
            Map<String, String> companionFqcns,
            Set<String> nonInlineRecordFqcns,
            CodecTypeResolver resolver
    ) {
        boolean isPublic = dispatchType.getModifiers().contains(Modifier.PUBLIC);
        String discriminatorField = AptUtils.getStringAttr(dispatchType, CodecModel.GENERATE_DISPATCH_CODEC, "field", "type", elements);
        if (discriminatorField.isBlank()) {
            messager.printMessage(Diagnostic.Kind.ERROR, "@GenerateDispatchCodec field must not be blank on " + fqcn, dispatchType);
            return null;
        }

        boolean isExplicit = !explicitSubtypes.isEmpty();

        Set<TypeElement> leafTypes = new LinkedHashSet<>();
        if (isExplicit) {
            for (TypeMirror subMirror : explicitSubtypes) {
                if (!(types.asElement(subMirror) instanceof TypeElement subType)) {
                    messager.printMessage(
                            Diagnostic.Kind.ERROR,
                            "Invalid subtype " + subMirror + " in @GenerateDispatchCodec on " + fqcn,
                            dispatchType);
                    return null;
                }

                if (subType.getKind() == ElementKind.INTERFACE || subType.getModifiers().contains(Modifier.ABSTRACT)) {
                    messager.printMessage(
                            Diagnostic.Kind.ERROR,
                            "Explicit subtype " + subType.getQualifiedName() + " must be concrete on " + fqcn,
                            dispatchType);
                    return null;
                }

                if (!types.isAssignable(subType.asType(), dispatchType.asType())) {
                    messager.printMessage(
                            Diagnostic.Kind.ERROR,
                            "Subtype " + subType.getQualifiedName() + " does not implement/extend " + fqcn,
                            dispatchType);
                    return null;
                }

                leafTypes.add(subType);
            }
        } else if (!collectSealedLeaves(dispatchType, leafTypes, dispatchType)) {
            return null;
        }

        if (leafTypes.isEmpty()) {
            messager.printMessage(Diagnostic.Kind.ERROR, "@GenerateDispatchCodec type " + fqcn + " has no concrete leaf subtypes", dispatchType);
            return null;
        }

        List<DispatchLeaf> leaves = new ArrayList<>(leafTypes.size());
        Map<String, TypeElement> seenKeys = new LinkedHashMap<>();
        boolean hasErrors = false;

        for (TypeElement leaf : leafTypes) {
            String leafFqcn = leaf.getQualifiedName().toString();
            AnnotationMirror keyMirror = AptUtils.findAnnotation(leaf, CodecModel.CODEC_KEY);
            String key;
            if (keyMirror != null) {
                String explicitKey = AptUtils.getStringAttr(leaf, CodecModel.CODEC_KEY, "value", "", elements);
                if (explicitKey.isBlank()) {
                    messager.printMessage(Diagnostic.Kind.ERROR, "@CodecKey value must not be blank on " + leafFqcn, leaf);
                    hasErrors = true;
                    continue;
                }

                key = explicitKey;
            } else {
                key = toLowerSnakeCase(leaf.getSimpleName().toString());
            }

            TypeElement duplicate = seenKeys.putIfAbsent(key, leaf);
            if (duplicate != null) {
                messager.printMessage(
                        Diagnostic.Kind.ERROR,
                        "Duplicate dispatch @CodecKey \"" + key + "\" on " + leafFqcn
                                + " (already used by " + duplicate.getQualifiedName() + ") in " + fqcn,
                        leaf);
                hasErrors = true;
                continue;
            }

            DispatchLeafCodec leafCodec;
            if (nonInlineRecordFqcns.contains(leafFqcn)) {
                leafCodec = new DispatchLeafCodec.GeneratedCompanion(leaf, companionFqcns.get(leafFqcn));
            } else if (resolver.hasPublicStaticFinalField(leaf, "CODEC", CodecModel.DFU_MAP_CODEC, leafFqcn)) {
                leafCodec = new DispatchLeafCodec.ManualField(leaf, "CODEC");
            } else {
                messager.printMessage(
                        Diagnostic.Kind.ERROR,
                        "Leaf subtype " + leafFqcn + " of @GenerateDispatchCodec " + fqcn
                                + " must be annotated with @GenerateCodec (non-inline) or declare a public static final MapCodec<"
                                + leaf.getSimpleName() + "> CODEC",
                        leaf);
                hasErrors = true;
                continue;
            }

            leaves.add(new DispatchLeaf(leaf, leafFqcn, key, leafCodec));
        }

        return hasErrors ? null : new DispatchDescriptor(dispatchType, fqcn, companionFqcn, isPublic, discriminatorField, isExplicit, leaves);
    }

    private @Nullable RecordDescriptor describeRecordWithCreator(
            TypeElement recordType,
            String fqcn,
            String companionFqcn,
            boolean isPublic,
            List<? extends RecordComponentElement> rawComponents,
            ExecutableElement creator,
            @Nullable String defaultFieldName
    ) {
        Set<Modifier> mods = creator.getModifiers();
        if (!mods.contains(Modifier.STATIC) || mods.contains(Modifier.PRIVATE)) {
            messager.printMessage(Diagnostic.Kind.ERROR, "@CodecCreator method must be static and non-private on " + fqcn, creator);
            return null;
        }

        if (!creator.getTypeParameters().isEmpty()) {
            messager.printMessage(Diagnostic.Kind.ERROR, "@CodecCreator method cannot declare type parameters on " + fqcn, creator);
            return null;
        }

        if (AptUtils.hasCheckedThrows(creator, elements, types)) {
            messager.printMessage(Diagnostic.Kind.ERROR, "@CodecCreator method cannot declare checked exceptions on " + fqcn, creator);
            return null;
        }

        if (!types.isSameType(types.erasure(creator.getReturnType()), types.erasure(recordType.asType()))) {
            messager.printMessage(Diagnostic.Kind.ERROR, "@CodecCreator method must return " + fqcn, creator);
            return null;
        }

        List<? extends VariableElement> params = creator.getParameters();
        if (params.isEmpty() || params.size() > MAX_RECORD_COMPONENTS) {
            messager.printMessage(
                    Diagnostic.Kind.ERROR,
                    "@CodecCreator method must have between 1 and " + MAX_RECORD_COMPONENTS + " parameters",
                    creator);
            return null;
        }

        Map<String, RecordComponentElement> byName = new LinkedHashMap<>();
        Map<String, RecordComponentElement> byJsonKey = new LinkedHashMap<>();
        for (RecordComponentElement comp : rawComponents) {
            String compName = comp.getSimpleName().toString();
            byName.put(compName, comp);
            byJsonKey.put(AptUtils.getStringAttr(comp, CodecModel.FIELD_NAME, "value", compName, elements), comp);
        }

        List<FieldSpec> fields = new ArrayList<>(params.size());
        Set<String> seenKeys = new LinkedHashSet<>();
        boolean hasErrors = false;
        for (VariableElement param : params) {
            String paramName = param.getSimpleName().toString();
            String explicitKey = AptUtils.getStringAttr(param, CodecModel.FIELD_NAME, "value", "", elements);
            RecordComponentElement matched = !explicitKey.isEmpty()
                    ? byJsonKey.getOrDefault(explicitKey, byName.get(paramName))
                    : byName.getOrDefault(paramName, byJsonKey.get(paramName));
            if (matched == null) {
                messager.printMessage(
                        Diagnostic.Kind.ERROR,
                        "@CodecCreator parameter '" + paramName + "' does not match any record component on " + fqcn,
                        param);
                hasErrors = true;
                continue;
            }

            FieldSpec spec = describeField(
                    param, matched, paramName, matched.getSimpleName().toString(),
                    param.asType(), matched.asType().getKind().isPrimitive(), recordType, fqcn, defaultFieldName);
            if (spec == null) {
                hasErrors = true;
                continue;
            }

            if (!seenKeys.add(spec.jsonKey())) {
                messager.printMessage(
                        Diagnostic.Kind.ERROR,
                        "Duplicate serialized JSON key \"" + spec.jsonKey() + "\" on " + fqcn + "." + spec.name(),
                        param);
                hasErrors = true;
                continue;
            }

            fields.add(spec);
        }

        return hasErrors
                ? null
                : new RecordDescriptor(recordType, fqcn, companionFqcn, isPublic, false, null, creator.getSimpleName().toString(), fields);
    }

    private @Nullable FieldSpec describeField(
            Element anchor,
            @Nullable Element fallbackAnchor,
            String name,
            String getterName,
            TypeMirror type,
            boolean primitiveGetter,
            TypeElement recordType,
            String recordFqcn,
            @Nullable String defaultFieldName
    ) {
        if (type.getKind() == TypeKind.ERROR) {
            // Let javac report the unresolved symbol without secondary codec noise.
            return null;
        }

        String jsonKey = AptUtils.getStringAttr(anchor, CodecModel.FIELD_NAME, "value", "", elements);
        if (jsonKey.isEmpty() && fallbackAnchor != null) {
            jsonKey = AptUtils.getStringAttr(fallbackAnchor, CodecModel.FIELD_NAME, "value", "", elements);
        }

        if (jsonKey.isEmpty()) {
            jsonKey = name;
        }

        String namedCodec = AptUtils.getStringAttr(anchor, CodecModel.NAMED_CODEC, "value", "", elements);
        if (namedCodec.isEmpty() && fallbackAnchor != null) {
            namedCodec = AptUtils.getStringAttr(fallbackAnchor, CodecModel.NAMED_CODEC, "value", "", elements);
        }

        boolean nullable = hasSimpleAnnotation(anchor.getAnnotationMirrors(), "Nullable")
                || hasSimpleAnnotation(type.getAnnotationMirrors(), "Nullable");

        if (nullable && type.getKind().isPrimitive()) {
            messager.printMessage(Diagnostic.Kind.ERROR, "@Nullable cannot annotate primitive field " + recordFqcn + "." + name, anchor);
            return null;
        }

        boolean isJavaOptional = false;
        boolean isOptionalLong = false;
        TypeMirror optionalInner = null;
        if (type instanceof DeclaredType declared && declared.asElement() instanceof TypeElement rawElement) {
            String rawFqcn = rawElement.getQualifiedName().toString();
            if (CodecModel.JAVA_UTIL_OPTIONAL.equals(rawFqcn)) {
                if (declared.getTypeArguments().size() != 1) {
                    messager.printMessage(
                            Diagnostic.Kind.ERROR,
                            "Raw Optional is not supported on " + recordFqcn + "." + name + "; use Optional<T>",
                            anchor);
                    return null;
                }

                TypeMirror arg = declared.getTypeArguments().getFirst();
                if (arg instanceof WildcardType) {
                    messager.printMessage(
                            Diagnostic.Kind.ERROR,
                            "Wildcard Optional type " + AptUtils.renderType(type, types)
                                    + " is not supported on " + recordFqcn + "." + name,
                            anchor);
                    return null;
                }

                isJavaOptional = true;
                optionalInner = arg;
            } else if (CodecModel.JAVA_UTIL_OPTIONAL_LONG.equals(rawFqcn)) {
                isOptionalLong = true;
                optionalInner = elements.getTypeElement("java.lang.Long").asType();
            }
        }

        if (nullable && (isJavaOptional || isOptionalLong)) {
            messager.printMessage(
                    Diagnostic.Kind.ERROR,
                    "@Nullable cannot be combined with " + (isOptionalLong ? "OptionalLong" : "Optional<T>") + " on " + recordFqcn + "." + name,
                    anchor);
            return null;
        }

        Element defaultSource = hasAnyDefault(anchor) ? anchor : (fallbackAnchor != null ? fallbackAnchor : anchor);
        DefaultParseResult defaultResult = resolveDefaultValue(
                defaultSource, anchor, type, recordType, recordFqcn, name, getterName,
                defaultFieldName, nullable, isJavaOptional || isOptionalLong);
        FieldDefault defaultValue = switch (defaultResult) {
            case DefaultParseResult.None _ -> null;
            case DefaultParseResult.Valid(var parsed) -> parsed;
            case DefaultParseResult.Invalid _ -> null;
        };
        if (defaultResult instanceof DefaultParseResult.Invalid) {
            return null;
        }

        return new FieldSpec(
                name, getterName, jsonKey, type, primitiveGetter, nullable,
                isJavaOptional, isOptionalLong, optionalInner, defaultValue, namedCodec, anchor);
    }

    private DefaultParseResult resolveDefaultValue(
            Element defaultSource,
            Element anchor,
            TypeMirror type,
            TypeElement recordType,
            String recordFqcn,
            String fieldName,
            String getterName,
            @Nullable String defaultFieldName,
            boolean nullable,
            boolean isOptionalField
    ) {
        List<String> found = new ArrayList<>();
        DefaultParseResult parsed = DefaultParseResult.None.INSTANCE;
        for (String annFqcn : DEFAULT_ANNOTATIONS) {
            AnnotationMirror mirror = AptUtils.findAnnotation(defaultSource, annFqcn);
            if (mirror == null) {
                continue;
            }

            String simpleName = "@" + annFqcn.substring(annFqcn.lastIndexOf('.') + 1);
            found.add(simpleName);
            if (found.size() > 1) {
                continue;
            }

            parsed = parseDefaultAnnotation(
                    annFqcn, mirror, anchor, type, recordType, recordFqcn, fieldName, getterName, defaultFieldName);
            if (parsed instanceof DefaultParseResult.Invalid) {
                return DefaultParseResult.Invalid.INSTANCE;
            }
        }

        if (found.size() > 1) {
            messager.printMessage(
                    Diagnostic.Kind.ERROR,
                    "Multiple @Default* annotations on " + recordFqcn + "." + fieldName + ": " + found,
                    anchor);
            return DefaultParseResult.Invalid.INSTANCE;
        }

        if (!found.isEmpty() && (nullable || isOptionalField)) {
            messager.printMessage(
                    Diagnostic.Kind.ERROR,
                    found.getFirst() + " cannot be combined with @Nullable, Optional<T>, or OptionalLong on " + recordFqcn + "." + fieldName,
                    anchor);
            return DefaultParseResult.Invalid.INSTANCE;
        }

        return parsed;
    }

    private DefaultParseResult parseDefaultAnnotation(
            String annFqcn,
            AnnotationMirror mirror,
            Element anchor,
            TypeMirror type,
            TypeElement recordType,
            String recordFqcn,
            String fieldName,
            String getterName,
            @Nullable String defaultFieldName
    ) {
        String fieldRef = recordFqcn + "." + fieldName;
        return switch (annFqcn) {
            case CodecModel.DEFAULT_INT -> requirePrimitiveOrBox(
                    type, TypeKind.INT, "java.lang.Integer", "@DefaultInt requires int/Integer on " + fieldRef, anchor)
                    ? new DefaultParseResult.Valid(new FieldDefault.Literal(String.valueOf(AptUtils.getAttrValue(mirror, "value", 0, elements))))
                    : DefaultParseResult.Invalid.INSTANCE;
            case CodecModel.DEFAULT_LONG -> requirePrimitiveOrBox(
                    type, TypeKind.LONG, "java.lang.Long", "@DefaultLong requires long/Long on " + fieldRef, anchor)
                    ? new DefaultParseResult.Valid(new FieldDefault.Literal(AptUtils.getAttrValue(mirror, "value", 0L, elements) + "L"))
                    : DefaultParseResult.Invalid.INSTANCE;
            case CodecModel.DEFAULT_DOUBLE -> requirePrimitiveOrBox(
                    type, TypeKind.DOUBLE, "java.lang.Double", "@DefaultDouble requires double/Double on " + fieldRef, anchor)
                    && AptUtils.getAttrValue(mirror, "value", 0.0, elements) instanceof Number number
                    ? new DefaultParseResult.Valid(new FieldDefault.Literal(formatDoubleLiteral(number.doubleValue())))
                    : DefaultParseResult.Invalid.INSTANCE;
            case CodecModel.DEFAULT_BOOLEAN -> requirePrimitiveOrBox(
                    type, TypeKind.BOOLEAN, "java.lang.Boolean", "@DefaultBoolean requires boolean/Boolean on " + fieldRef, anchor)
                    ? new DefaultParseResult.Valid(new FieldDefault.Literal(String.valueOf(AptUtils.getAttrValue(mirror, "value", false, elements))))
                    : DefaultParseResult.Invalid.INSTANCE;
            case CodecModel.DEFAULT_STRING -> {
                if (!"java.lang.String".equals(AptUtils.canonicalTypeKey(type, types))) {
                    messager.printMessage(Diagnostic.Kind.ERROR, "@DefaultString requires String on " + fieldRef, anchor);
                    yield DefaultParseResult.Invalid.INSTANCE;
                }

                String literal = "\"" + AptUtils.escapeJava(String.valueOf(AptUtils.getAttrValue(mirror, "value", "", elements))) + "\"";
                yield new DefaultParseResult.Valid(new FieldDefault.Literal(literal));
            }
            case CodecModel.DEFAULT_ENUM -> {
                String constantName = String.valueOf(AptUtils.getAttrValue(mirror, "value", "", elements));
                if (!(type instanceof DeclaredType declared)
                        || !(declared.asElement() instanceof TypeElement enumElement)
                        || enumElement.getKind() != ElementKind.ENUM) {
                    messager.printMessage(Diagnostic.Kind.ERROR, "@DefaultEnum requires an enum on " + fieldRef, anchor);
                    yield DefaultParseResult.Invalid.INSTANCE;
                }

                boolean exists = ElementFilter.fieldsIn(enumElement.getEnclosedElements()).stream()
                        .anyMatch(field -> field.getKind() == ElementKind.ENUM_CONSTANT && field.getSimpleName().contentEquals(constantName));
                if (!exists) {
                    messager.printMessage(
                            Diagnostic.Kind.ERROR,
                            "Unknown enum constant '" + constantName + "' for " + enumElement.getQualifiedName() + " on " + fieldRef,
                            anchor);
                    yield DefaultParseResult.Invalid.INSTANCE;
                }

                yield new DefaultParseResult.Valid(new FieldDefault.EnumConstant(enumElement, constantName));
            }
            case CodecModel.DEFAULT_EMPTY -> switch (rawDeclaredFqcn(type)) {
                case CodecModel.JAVA_UTIL_LIST -> new DefaultParseResult.Valid(new FieldDefault.EmptyCollection(CollectionCodecKind.JDK_LIST));
                case CodecModel.JAVA_UTIL_SET -> new DefaultParseResult.Valid(new FieldDefault.EmptyCollection(CollectionCodecKind.JDK_SET));
                case CodecModel.IMMUTABLE_LIST -> new DefaultParseResult.Valid(new FieldDefault.EmptyCollection(CollectionCodecKind.GUAVA_IMMUTABLE_LIST));
                case CodecModel.IMMUTABLE_SET -> new DefaultParseResult.Valid(new FieldDefault.EmptyCollection(CollectionCodecKind.GUAVA_IMMUTABLE_SET));
                case CodecModel.JAVA_UTIL_MAP -> new DefaultParseResult.Valid(new FieldDefault.EmptyMap(MapCodecKind.JDK_MAP));
                case CodecModel.IMMUTABLE_MAP -> new DefaultParseResult.Valid(new FieldDefault.EmptyMap(MapCodecKind.GUAVA_IMMUTABLE_MAP));
                default -> {
                    messager.printMessage(
                            Diagnostic.Kind.ERROR,
                            "@DefaultEmpty requires List, Set, Map, ImmutableList, ImmutableSet, or ImmutableMap on " + fieldRef,
                            anchor);
                    yield DefaultParseResult.Invalid.INSTANCE;
                }
            };
            case CodecModel.USE_DEFAULT -> {
                if (defaultFieldName == null) {
                    messager.printMessage(
                            Diagnostic.Kind.ERROR,
                            "@UseDefault on " + fieldRef + " requires a @CodecDefault static final field on " + recordFqcn,
                            anchor);
                    yield DefaultParseResult.Invalid.INSTANCE;
                }

                yield new DefaultParseResult.Valid(new FieldDefault.DefaultInstanceAccessor(recordType, defaultFieldName, getterName));
            }
            default -> DefaultParseResult.Invalid.INSTANCE;
        };
    }

    private boolean requirePrimitiveOrBox(
            TypeMirror type,
            TypeKind primitiveKind,
            String boxedFqcn,
            String errorMessage,
            Element anchor
    ) {
        if (type.getKind() == primitiveKind || boxedFqcn.equals(AptUtils.canonicalTypeKey(type, types))) {
            return true;
        }

        messager.printMessage(Diagnostic.Kind.ERROR, errorMessage, anchor);
        return false;
    }

    private boolean hasAnyDefault(Element element) {
        for (String annFqcn : DEFAULT_ANNOTATIONS) {
            if (AptUtils.findAnnotation(element, annFqcn) != null) {
                return true;
            }
        }

        return false;
    }

    private boolean collectSealedLeaves(TypeElement current, Set<TypeElement> outLeaves, Element errorAnchor) {
        for (TypeMirror permitted : current.getPermittedSubclasses()) {
            if (!(types.asElement(permitted) instanceof TypeElement subType)) {
                messager.printMessage(Diagnostic.Kind.ERROR, "Invalid permitted subtype " + permitted, errorAnchor);
                return false;
            }

            if (subType.getModifiers().contains(Modifier.SEALED)) {
                if (!collectSealedLeaves(subType, outLeaves, errorAnchor)) {
                    return false;
                }
            } else if (subType.getKind() == ElementKind.INTERFACE || subType.getModifiers().contains(Modifier.ABSTRACT)) {
                messager.printMessage(
                        Diagnostic.Kind.ERROR,
                        "Permitted subtype " + subType.getQualifiedName() + " must be sealed or concrete",
                        subType);
                return false;
            } else {
                outLeaves.add(subType);
            }
        }

        return true;
    }

    private @Nullable UnitSource findInstanceFieldSource(TypeElement typeElement) {
        for (VariableElement field : ElementFilter.fieldsIn(typeElement.getEnclosedElements())) {
            if (field.getSimpleName().contentEquals("INSTANCE")
                    && AptUtils.isPublicStaticFinal(field)
                    && types.isSameType(types.erasure(field.asType()), types.erasure(typeElement.asType()))) {
                return new UnitSource.InstanceField(typeElement, "INSTANCE");
            }
        }

        return null;
    }

    private static String rawDeclaredFqcn(TypeMirror type) {
        if (type instanceof DeclaredType declared && declared.asElement() instanceof TypeElement typeElement) {
            return typeElement.getQualifiedName().toString();
        }

        return "";
    }

    private static boolean hasSimpleAnnotation(List<? extends AnnotationMirror> mirrors, String simpleName) {
        for (AnnotationMirror mirror : mirrors) {
            if (mirror.getAnnotationType().asElement().getSimpleName().contentEquals(simpleName)) {
                return true;
            }
        }

        return false;
    }

    private static String toLowerSnakeCase(String input) {
        StringBuilder out = new StringBuilder(input.length() + 4);
        for (int index = 0; index < input.length(); index++) {
            char ch = input.charAt(index);
            if (Character.isUpperCase(ch)) {
                if (index > 0) {
                    char prev = input.charAt(index - 1);
                    boolean nextLower = index + 1 < input.length() && Character.isLowerCase(input.charAt(index + 1));
                    if (Character.isLowerCase(prev) || Character.isDigit(prev) || (Character.isUpperCase(prev) && nextLower)) {
                        out.append('_');
                    }
                }

                out.append(Character.toLowerCase(ch));
            } else {
                out.append(ch);
            }
        }

        return out.toString();
    }

    private static String formatDoubleLiteral(double value) {
        if (Double.isNaN(value)) return "Double.NaN";
        if (value == Double.POSITIVE_INFINITY) return "Double.POSITIVE_INFINITY";
        if (value == Double.NEGATIVE_INFINITY) return "Double.NEGATIVE_INFINITY";
        return value + "d";
    }
}
