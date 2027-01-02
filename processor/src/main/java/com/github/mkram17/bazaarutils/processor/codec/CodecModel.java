package com.github.mkram17.bazaarutils.processor.codec;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import javax.lang.model.element.Element;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.TypeMirror;

import java.util.List;

/** Immutable model records shared by {@link BazaarUtilsCodecProcessor}, {@link CodecDescriptorParser}, {@link CodecTypeResolver}, and {@link CodecCompanionEmitter}. */
@NullMarked
final class CodecModel {
    static final String CODECS_PKG = "com.github.mkram17.bazaarutils.utils.codecs";
    static final String ANN_PKG = CODECS_PKG + ".annotations";

    static final String GENERATE_CODEC = ANN_PKG + ".GenerateCodec";
    static final String GENERATE_DISPATCH_CODEC = ANN_PKG + ".GenerateDispatchCodec";
    static final String CODEC_KEY = ANN_PKG + ".CodecKey";
    static final String FIELD_NAME = ANN_PKG + ".FieldName";
    static final String INCLUDED_CODEC = ANN_PKG + ".IncludedCodec";
    static final String NAMED_CODEC = ANN_PKG + ".NamedCodec";
    static final String CODEC_CREATOR = ANN_PKG + ".CodecCreator";
    static final String CODEC_DEFAULT = ANN_PKG + ".CodecDefault";
    static final String USE_DEFAULT = ANN_PKG + ".UseDefault";
    static final String DEFAULT_INT = ANN_PKG + ".DefaultInt";
    static final String DEFAULT_LONG = ANN_PKG + ".DefaultLong";
    static final String DEFAULT_DOUBLE = ANN_PKG + ".DefaultDouble";
    static final String DEFAULT_BOOLEAN = ANN_PKG + ".DefaultBoolean";
    static final String DEFAULT_STRING = ANN_PKG + ".DefaultString";
    static final String DEFAULT_ENUM = ANN_PKG + ".DefaultEnum";
    static final String DEFAULT_EMPTY = ANN_PKG + ".DefaultEmpty";

    static final String CODEC_UTILS_CLASS = CODECS_PKG + ".CodecUtils";

    static final String DFU_CODEC = "com.mojang.serialization.Codec";
    static final String DFU_MAP_CODEC = "com.mojang.serialization.MapCodec";
    static final String DFU_DATA_RESULT = "com.mojang.serialization.DataResult";
    static final String DFU_RECORD_CODEC_BUILDER = "com.mojang.serialization.codecs.RecordCodecBuilder";
    static final String MC_EXTRA_CODECS = "net.minecraft.util.ExtraCodecs";
    static final String MC_STRING_REPRESENTABLE = "net.minecraft.util.StringRepresentable";

    static final String IMMUTABLE_LIST = "com.google.common.collect.ImmutableList";
    static final String IMMUTABLE_SET = "com.google.common.collect.ImmutableSet";
    static final String IMMUTABLE_MAP = "com.google.common.collect.ImmutableMap";
    static final String JAVA_UTIL_LIST = "java.util.List";
    static final String JAVA_UTIL_SET = "java.util.Set";
    static final String JAVA_UTIL_MAP = "java.util.Map";
    static final String JAVA_UTIL_OPTIONAL = "java.util.Optional";
    static final String JAVA_UTIL_OPTIONAL_LONG = "java.util.OptionalLong";
    static final String JAVA_UTIL_FUNCTION_FUNCTION = "java.util.function.Function";

    private CodecModel() {}

    enum CollectionCodecKind {
        JDK_LIST(JAVA_UTIL_LIST),
        JDK_SET(JAVA_UTIL_SET),
        GUAVA_IMMUTABLE_LIST(IMMUTABLE_LIST),
        GUAVA_IMMUTABLE_SET(IMMUTABLE_SET);

        final String fqcn;

        CollectionCodecKind(String fqcn) {
            this.fqcn = fqcn;
        }
    }

    enum MapCodecKind {
        JDK_MAP(JAVA_UTIL_MAP),
        GUAVA_IMMUTABLE_MAP(IMMUTABLE_MAP);

        final String fqcn;

        MapCodecKind(String fqcn) {
            this.fqcn = fqcn;
        }
    }

    enum DepEdgeKind {
        GUARDED,
        UNGUARDED;

        static DepEdgeKind merge(DepEdgeKind existing, DepEdgeKind incoming) {
            return existing == UNGUARDED || incoming == UNGUARDED ? UNGUARDED : GUARDED;
        }
    }

    record IncludedEntry(
            TypeElement ownerType,
            String fieldName,
            String valueTypeKey,
            boolean isMapCodec,
            boolean keyable,
            String named
    ) {
        String displayRef() {
            return ownerType.getQualifiedName() + "." + fieldName;
        }
    }

    sealed interface FieldDefault permits
            FieldDefault.Literal,
            FieldDefault.EnumConstant,
            FieldDefault.EmptyCollection,
            FieldDefault.EmptyMap,
            FieldDefault.DefaultInstanceAccessor {
        record Literal(String code) implements FieldDefault {}

        record EnumConstant(TypeElement enumType, String constantName) implements FieldDefault {}

        record EmptyCollection(CollectionCodecKind kind) implements FieldDefault {}

        record EmptyMap(MapCodecKind kind) implements FieldDefault {}

        record DefaultInstanceAccessor(TypeElement recordType, String fieldName, String getterName) implements FieldDefault {}
    }

    sealed interface UnitSource permits UnitSource.InstanceField, UnitSource.Constructor {
        record InstanceField(TypeElement recordType, String fieldName) implements UnitSource {}

        record Constructor(TypeElement recordType) implements UnitSource {}
    }

    sealed interface DispatchLeafCodec permits DispatchLeafCodec.GeneratedCompanion, DispatchLeafCodec.ManualField {
        record GeneratedCompanion(TypeElement leafType, String companionFqcn) implements DispatchLeafCodec {}

        record ManualField(TypeElement ownerType, String fieldName) implements DispatchLeafCodec {}
    }

    record DispatchLeaf(
            TypeElement leafType,
            String fqcn,
            String key,
            DispatchLeafCodec codec
    ) {}

    sealed interface CodecExpr permits
            CodecExpr.Builtin,
            CodecExpr.CodecUtilsField,
            CodecExpr.StaticFieldRef,
            CodecExpr.CompanionRef,
            CodecExpr.EnumCodec,
            CodecExpr.CollectionCodec,
            CodecExpr.MapCodec {
        record Builtin(String constantName) implements CodecExpr {}

        record CodecUtilsField(String fieldName) implements CodecExpr {}

        record StaticFieldRef(TypeElement ownerType, String fieldName, boolean isMapCodec) implements CodecExpr {}

        record CompanionRef(TypeElement targetType, String targetFqcn) implements CodecExpr {}

        record EnumCodec(TypeElement enumType, boolean stringRepresentable) implements CodecExpr {}

        record CollectionCodec(CollectionCodecKind kind, CodecExpr elementCodec) implements CodecExpr {}

        record MapCodec(MapCodecKind kind, CodecExpr keyCodec, CodecExpr valueCodec) implements CodecExpr {}
    }

    record FieldSpec(
            String name,
            String getterName,
            String jsonKey,
            TypeMirror type,
            boolean primitiveGetter,
            boolean nullable,
            boolean isJavaOptional,
            boolean isOptionalLong,
            @Nullable TypeMirror optionalInnerType,
            @Nullable FieldDefault defaultValue,
            String namedCodec,
            Element anchor
    ) {
        boolean isOptionalField() {
            return isJavaOptional || isOptionalLong;
        }
    }

    record ResolvedField(FieldSpec spec, CodecExpr codecExpr) {}

    sealed interface GeneratedDescriptor permits RecordDescriptor, EnumDescriptor, DispatchDescriptor {
        TypeElement element();

        String fqcn();

        String companionFqcn();

        boolean isPublic();
    }

    record RecordDescriptor(
            TypeElement element,
            String fqcn,
            String companionFqcn,
            boolean isPublic,
            boolean inline,
            @Nullable UnitSource unitSource,
            @Nullable String creatorMethodName,
            List<FieldSpec> fields
    ) implements GeneratedDescriptor {}

    record EnumDescriptor(
            TypeElement element,
            String fqcn,
            String companionFqcn,
            boolean isPublic,
            boolean stringRepresentable
    ) implements GeneratedDescriptor {}

    record DispatchDescriptor(
            TypeElement element,
            String fqcn,
            String companionFqcn,
            boolean isPublic,
            String discriminatorField,
            boolean explicitSubtypes,
            List<DispatchLeaf> leaves
    ) implements GeneratedDescriptor {}
}
