package com.github.mkram17.bazaarutils.processor.codec;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import javax.lang.model.element.Element;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.TypeMirror;

import java.util.List;
import java.util.Set;

/** Immutable model records shared by {@link BazaarUtilsCodecProcessor}, {@link CodecTypeResolver}, and {@link CodecCompanionEmitter}. */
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
    static final String MC_STRING_REPRESENTABLE = "net.minecraft.util.StringRepresentable";

    private CodecModel() {}

    record IncludedEntry(
            String fieldExpr,
            String valueTypeKey,
            boolean isMapCodec,
            boolean keyable,
            String named
    ) {}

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
            @Nullable String defaultExpr,
            String namedCodec,
            Element anchor
    ) {
        boolean isOptionalField() {
            return isJavaOptional || isOptionalLong;
        }
    }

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
            @Nullable String unitExpr,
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

    record DispatchLeaf(
            String fqcn,
            String key,
            String mapCodecExpr
    ) {}

    record DispatchDescriptor(
            TypeElement element,
            String fqcn,
            String companionFqcn,
            boolean isPublic,
            String discriminatorField,
            boolean explicitSubtypes,
            List<DispatchLeaf> leaves
    ) implements GeneratedDescriptor {}

    record ResolvedExpr(String expr, Set<String> generatedDeps) {
        static ResolvedExpr plain(String expr) {
            return new ResolvedExpr(expr, Set.of());
        }
    }
}
