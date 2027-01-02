package com.github.mkram17.bazaarutils.processor.codec;

import com.github.mkram17.bazaarutils.processor.ProcessorTestStubs;
import com.google.testing.compile.Compilation;
import com.google.testing.compile.JavaFileObjects;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.util.stream.Stream;
import javax.tools.JavaFileObject;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("unit")
@DisplayName("BazaarUtilsCodecProcessor")
class BazaarUtilsCodecProcessorTest {
    @Nested
    @DisplayName("Record & enum codec generation")
    class RecordAndEnumGeneration {
        @Test
        void emitsSamePackageCompanionWithoutLazyWrappingNonCyclicIncludedCodecs() throws IOException {
            Compilation compilation = compile(
                    JavaFileObjects.forSourceString(
                            "test.Color",
                            "package test; public enum Color { RED, BLUE }"),
                    JavaFileObjects.forSourceString(
                            "test.CustomCodecs",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.utils.codecs.annotations.IncludedCodec;
                            import com.mojang.serialization.Codec;
                            import java.util.UUID;
                            public final class CustomCodecs {
                                @IncludedCodec(keyable = true)
                                public static final Codec<UUID> UUID_CODEC = null;
                                @IncludedCodec(named = "special")
                                public static final Codec<String> SPECIAL_STRING = null;
                            }
                            """),
                    JavaFileObjects.forSourceString(
                            "test.Sample",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.utils.codecs.annotations.*;
                            import org.jetbrains.annotations.Nullable;
                            import java.util.List;
                            import java.util.Map;
                            import java.util.Optional;
                            import java.util.Set;
                            import java.util.UUID;
                            @GenerateCodec
                            public record Sample(
                                    @FieldName("id_key") UUID id,
                                    @NamedCodec("special") String tag,
                                    @Nullable String note,
                                    Optional<Long> timestamp,
                                    @DefaultInt(7) int count,
                                    @DefaultEnum("BLUE") Color color,
                                    @DefaultEmpty List<String> tags,
                                    Set<Integer> numbers,
                                    Map<UUID, Color> byId
                            ) {}
                            """)
            );

            assertThat(compilation).succeededWithoutWarnings();
            String code = ProcessorTestStubs.generatedSource(compilation, "test.SampleCodec");
            assertTrue(code.startsWith("package test;"));
            assertFalse(code.contains("SuppressWarnings"));
            assertFalse(code.contains("lazyInitialized"));
            assertTrue(code.contains("test.CustomCodecs.UUID_CODEC.fieldOf(\"id_key\")"));
            assertTrue(code.contains("test.CustomCodecs.SPECIAL_STRING.fieldOf(\"tag\")"));
            assertTrue(code.contains("java.util.Optional.ofNullable(recordValue.note())"));
            assertTrue(code.contains("note.orElse(null)"));
            assertTrue(code.contains("Codec.LONG.optionalFieldOf(\"timestamp\")"));
            assertTrue(code.contains("Codec.INT.optionalFieldOf(\"count\", 7)"));
            assertTrue(code.contains("CodecUtils.catching(RecordCodecBuilder.mapCodec("));
            assertTrue(code.contains("CodecUtils.enumCodec(test.Color.class).optionalFieldOf(\"color\", test.Color.BLUE)"));
            assertTrue(code.contains("Codec.STRING.listOf().optionalFieldOf(\"tags\", java.util.List.of())"));
        }

        @Test
        void supportsCodecCreatorWithNullableBoxMappingToPrimitiveComponent() throws IOException {
            Compilation compilation = compile(
                    JavaFileObjects.forSourceString(
                            "test.RangePrice",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.utils.codecs.annotations.*;
                            import org.jetbrains.annotations.Nullable;
                            @GenerateCodec
                            public record RangePrice(@FieldName("price") double value, int volume, double minPrice, double maxPrice) {
                                @CodecCreator
                                static RangePrice decode(
                                        @FieldName("price") double value,
                                        int volume,
                                        @Nullable Double minPrice,
                                        @Nullable Double maxPrice
                                ) {
                                    return new RangePrice(value, volume, minPrice != null ? minPrice : value, maxPrice != null ? maxPrice : value);
                                }
                            }
                            """)
            );

            assertThat(compilation).succeededWithoutWarnings();
            String code = ProcessorTestStubs.generatedSource(compilation, "test.RangePriceCodec");
            assertTrue(code.contains("java.util.Optional.of(recordValue.minPrice())"));
            assertTrue(code.contains("java.util.Optional.of(recordValue.maxPrice())"));
            assertTrue(code.contains("test.RangePrice.decode(value, volume, minPrice.orElse(null), maxPrice.orElse(null))"));
        }

        @Test
        void supportsCodecDefaultTemplateWithUseDefault() throws IOException {
            Compilation compilation = compile(
                    JavaFileObjects.forSourceString("test.Tier", "package test; public enum Tier { NONE, MAX }"),
                    JavaFileObjects.forSourceString(
                            "test.ProfileFlags",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.utils.codecs.annotations.*;
                            @GenerateCodec
                            public record ProfileFlags(boolean isCoop, @UseDefault Tier tier) {
                                @CodecDefault
                                public static final ProfileFlags DEFAULT = new ProfileFlags(false, Tier.NONE);
                            }
                            """)
            );

            assertThat(compilation).succeededWithoutWarnings();
            String code = ProcessorTestStubs.generatedSource(compilation, "test.ProfileFlagsCodec");
            assertTrue(code.contains("CodecUtils.enumCodec(test.Tier.class).optionalFieldOf(\"tier\", test.ProfileFlags.DEFAULT.tier())"));
        }

        @Test
        void supportsInlineRecordAndEnum() throws IOException {
            Compilation compilation = compile(
                    JavaFileObjects.forSourceString(
                            "test.Tax",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.utils.codecs.annotations.GenerateCodec;
                            @GenerateCodec(inline = true)
                            public record Tax(double percent) {}
                            """),
                    JavaFileObjects.forSourceString(
                            "test.Tier",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.utils.codecs.annotations.GenerateCodec;
                            @GenerateCodec
                            public enum Tier { LOW, HIGH }
                            """)
            );

            assertThat(compilation).succeededWithoutWarnings();
            String taxCode = ProcessorTestStubs.generatedSource(compilation, "test.TaxCodec");
            assertTrue(taxCode.contains("CodecUtils.catching(Codec.DOUBLE.xmap(test.Tax::new, test.Tax::percent))"));
            assertFalse(taxCode.contains("import com.mojang.serialization.DataResult;"));
            assertFalse(taxCode.contains("import com.mojang.serialization.MapCodec;"));
            assertFalse(taxCode.contains("import com.mojang.serialization.codecs.RecordCodecBuilder;"));

            String tierCode = ProcessorTestStubs.generatedSource(compilation, "test.TierCodec");
            assertTrue(tierCode.contains("CodecUtils.enumCodec(test.Tier.class)"));
            assertFalse(tierCode.contains("import com.mojang.serialization.DataResult;"));
            assertFalse(tierCode.contains("import com.mojang.serialization.MapCodec;"));
            assertFalse(tierCode.contains("import com.mojang.serialization.codecs.RecordCodecBuilder;"));
        }

        @Test
        void emitsStringRepresentableCodecForAnnotatedEnumsFieldsAndMapKeys() throws IOException {
            Compilation compilation = compile(
                    JavaFileObjects.forSourceString(
                            "test.Mode",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.utils.codecs.annotations.GenerateCodec;
                            import net.minecraft.util.StringRepresentable;
                            @GenerateCodec
                            public enum Mode implements StringRepresentable {
                                FAST, SLOW;
                                @Override public String getSerializedName() { return name().toLowerCase(); }
                            }
                            """),
                    JavaFileObjects.forSourceString(
                            "test.Kind",
                            """
                            package test;
                            import net.minecraft.util.StringRepresentable;
                            public enum Kind implements StringRepresentable {
                                ALPHA, BETA;
                                @Override public String getSerializedName() { return name().toLowerCase(); }
                            }
                            """),
                    JavaFileObjects.forSourceString(
                            "test.Settings",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.utils.codecs.annotations.GenerateCodec;
                            import java.util.Map;
                            @GenerateCodec
                            public record Settings(Kind kind, Map<Kind, Mode> modes) {}
                            """)
            );

            assertThat(compilation).succeededWithoutWarnings();
            String modeCode = ProcessorTestStubs.generatedSource(compilation, "test.ModeCodec");
            assertTrue(modeCode.contains("CodecUtils.stringRepresentableCodec(test.Mode::values)"));
            String settingsCode = ProcessorTestStubs.generatedSource(compilation, "test.SettingsCodec");
            assertTrue(settingsCode.contains("CodecUtils.stringRepresentableCodec(test.Kind::values).fieldOf(\"kind\")"));
            assertTrue(settingsCode.contains("Codec.unboundedMap(com.github.mkram17.bazaarutils.utils.codecs.CodecUtils.stringRepresentableCodec(test.Kind::values), test.ModeCodec.CODEC)"));
        }

        @Test
        void handlesNullableComponentNamedInstanceWithoutCollision() throws IOException {
            Compilation compilation = compile(
                    JavaFileObjects.forSourceString(
                            "test.WithInstance",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.utils.codecs.annotations.GenerateCodec;
                            import org.jetbrains.annotations.Nullable;
                            @GenerateCodec
                            public record WithInstance(@Nullable String instance, int count) {}
                            """)
            );

            assertThat(compilation).succeededWithoutWarnings();
            String code = ProcessorTestStubs.generatedSource(compilation, "test.WithInstanceCodec");
            assertTrue(code.contains("codecInstance -> codecInstance.group("));
            assertTrue(code.contains("(instance, count) -> new test.WithInstance(instance.orElse(null), count)"));
        }

        @Test
        void tracksExactImportsWithoutSubstringFalsePositives() throws IOException {
            Compilation compilation = compile(
                    JavaFileObjects.forSourceString(
                            "test.TrickyField",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.utils.codecs.annotations.FieldName;
                            import com.github.mkram17.bazaarutils.utils.codecs.annotations.GenerateCodec;
                            @GenerateCodec
                            public record TrickyField(@FieldName("DataResult.ok") String value) {}
                            """)
            );

            assertThat(compilation).succeededWithoutWarnings();
            String code = ProcessorTestStubs.generatedSource(compilation, "test.TrickyFieldCodec");
            assertTrue(code.contains("import com.mojang.serialization.Codec;"));
            assertTrue(code.contains("import com.mojang.serialization.MapCodec;"));
            assertTrue(code.contains("import com.mojang.serialization.codecs.RecordCodecBuilder;"));
            assertFalse(code.contains("import com.mojang.serialization.DataResult;"));
        }

        @Test
        void stripsTypeUseAnnotationsInCanonicalTypeKeys() throws IOException {
            Compilation compilation = compile(
                    JavaFileObjects.forSourceString(
                            "test.AnnotatedList",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.utils.codecs.annotations.GenerateCodec;
                            import org.jetbrains.annotations.Nullable;
                            import java.util.List;
                            @GenerateCodec
                            public record AnnotatedList(List<@Nullable String> items) {}
                            """)
            );

            assertThat(compilation).succeededWithoutWarnings();
            String code = ProcessorTestStubs.generatedSource(compilation, "test.AnnotatedListCodec");
            assertTrue(code.contains("Codec.STRING.listOf().fieldOf(\"items\")"));
        }

        @Test
        void emitsAllDefaultAnnotationsAndFieldNameRenaming() throws IOException {
            Compilation compilation = compile(
                    JavaFileObjects.forSourceString(
                            "test.DefaultPrimitives",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.utils.codecs.annotations.*;
                            @GenerateCodec
                            public record DefaultPrimitives(
                                    @DefaultBoolean(true) boolean flag,
                                    @DefaultInt(42) int count,
                                    @DefaultLong(99L) long elapsed,
                                    @DefaultDouble(1.5) double ratio
                            ) {}
                            """),
                    JavaFileObjects.forSourceString(
                            "test.DefaultObjects",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.utils.codecs.annotations.*;
                            import java.util.List;
                            import java.util.Map;
                            import java.util.Set;
                            @GenerateCodec
                            public record DefaultObjects(
                                    @FieldName("display_label") @DefaultString("untitled") String label,
                                    @DefaultEmpty List<String> items,
                                    @DefaultEmpty Set<String> tags,
                                    @DefaultEmpty Map<String, Integer> scores
                            ) {}
                            """)
            );

            assertThat(compilation).succeededWithoutWarnings();
            String prims = ProcessorTestStubs.generatedSource(compilation, "test.DefaultPrimitivesCodec");
            assertTrue(prims.contains("Codec.BOOL.optionalFieldOf(\"flag\", true)"));
            assertTrue(prims.contains("Codec.INT.optionalFieldOf(\"count\", 42)"));
            assertTrue(prims.contains("Codec.LONG.optionalFieldOf(\"elapsed\", 99L)"));
            assertTrue(prims.contains("Codec.DOUBLE.optionalFieldOf(\"ratio\", 1.5d)"));

            String objs = ProcessorTestStubs.generatedSource(compilation, "test.DefaultObjectsCodec");
            assertTrue(objs.contains("Codec.STRING.optionalFieldOf(\"display_label\", \"untitled\")"));
            assertTrue(objs.contains("Codec.STRING.listOf().optionalFieldOf(\"items\", java.util.List.of())"));
            assertTrue(objs.contains("optionalFieldOf(\"tags\", java.util.Set.of())"));
            assertTrue(objs.contains("optionalFieldOf(\"scores\", java.util.Map.of())"));
        }

        @Test
        void emitsExtraCodecsAsOptionalLongForOptionalLongFields() throws IOException {
            Compilation compilation = compile(
                    JavaFileObjects.forSourceString(
                            "test.TimedEntry",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.utils.codecs.annotations.GenerateCodec;
                            import java.util.OptionalLong;
                            @GenerateCodec
                            public record TimedEntry(String id, OptionalLong expiresAt) {}
                            """)
            );

            assertThat(compilation).succeededWithoutWarnings();
            String code = ProcessorTestStubs.generatedSource(compilation, "test.TimedEntryCodec");
            assertTrue(code.contains("import net.minecraft.util.ExtraCodecs;"));
            assertTrue(code.contains("ExtraCodecs.asOptionalLong(Codec.LONG.optionalFieldOf(\"expiresAt\")).forGetter(test.TimedEntry::expiresAt)"));
        }

        @Test
        void supportsUseDefaultOnCodecCreatorAndNestedRecordCodecDefault() throws IOException {
            Compilation compilation = compile(
                    JavaFileObjects.forSourceString(
                            "test.Holder",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.utils.codecs.annotations.*;
                            public final class Holder {
                                @GenerateCodec
                                public record Flags(boolean enabled, @UseDefault String label) {
                                    @CodecDefault
                                    public static final Flags DEFAULT = new Flags(false, "none");
                                }
                            }
                            """),
                    JavaFileObjects.forSourceString(
                            "test.CreatorDefault",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.utils.codecs.annotations.*;
                            @GenerateCodec
                            public record CreatorDefault(int count, String tag) {
                                @CodecDefault
                                static final CreatorDefault DEFAULT = new CreatorDefault(0, "init");

                                @CodecCreator
                                public static CreatorDefault create(int count, @UseDefault String tag) {
                                    return new CreatorDefault(count, tag);
                                }
                            }
                            """)
            );

            assertThat(compilation).succeededWithoutWarnings();
            String nestedCode = ProcessorTestStubs.generatedSource(compilation, "test.HolderCodec");
            assertTrue(nestedCode.contains("optionalFieldOf(\"label\", test.Holder.Flags.DEFAULT.label())"));
            String creatorCode = ProcessorTestStubs.generatedSource(compilation, "test.CreatorDefaultCodec");
            assertTrue(creatorCode.contains("optionalFieldOf(\"tag\", test.CreatorDefault.DEFAULT.tag())"));
            assertTrue(creatorCode.contains("test.CreatorDefault::create"));
        }
    }

    @Nested
    @DisplayName("Dispatch codecs, nesting & cycles")
    class DispatchAndCycles {
        @Test
        void mirrorsNestedTypesAndSupportsPackagePrivateRecords() throws IOException {
            Compilation compilation = compile(
                    JavaFileObjects.forSourceString(
                            "test.Shape",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.utils.codecs.annotations.*;
                            import com.mojang.serialization.MapCodec;
                            @GenerateDispatchCodec(field = "kind")
                            public sealed interface Shape permits Shape.Unit, Shape.Box, Shape.CustomLeaf {
                                @GenerateCodec
                                record Unit() implements Shape {
                                    public static final Unit INSTANCE = new Unit();
                                }
                                @GenerateCodec
                                record Box(int size) implements Shape {}
                                @CodecKey("custom_box")
                                record CustomLeaf(String label) implements Shape {
                                    public static final MapCodec<CustomLeaf> CODEC = null;
                                }
                            }
                            """),
                    JavaFileObjects.forSourceString(
                            "test.InternalEntry",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.utils.codecs.annotations.GenerateCodec;
                            @GenerateCodec
                            record InternalEntry(String key, int value) {}
                            """)
            );

            assertThat(compilation).succeededWithoutWarnings();
            String shapeCode = ProcessorTestStubs.generatedSource(compilation, "test.ShapeCodec");
            assertTrue(shapeCode.contains("public static final class Unit"));
            assertTrue(shapeCode.contains("MapCodec.unit(test.Shape.Unit.INSTANCE)"));
            assertTrue(shapeCode.contains("MapCodec<test.Shape> MAP_CODEC = com.github.mkram17.bazaarutils.utils.codecs.CodecUtils.partialDispatchMap("));
            assertTrue(shapeCode.contains("DataResult.success(test.ShapeCodec.Box.MAP_CODEC)"));
            assertTrue(shapeCode.contains("case test.Shape.CustomLeaf _ -> \"custom_box\";"));
            assertTrue(shapeCode.contains("DataResult.success(test.Shape.CustomLeaf.CODEC)"));
            assertTrue(shapeCode.contains("Codec<test.Shape> CODEC = MAP_CODEC.codec();"));

            String internalCode = ProcessorTestStubs.generatedSource(compilation, "test.InternalEntryCodec");
            assertTrue(internalCode.contains("final class InternalEntryCodec"));
            assertFalse(internalCode.contains("public final class InternalEntryCodec"));
        }

        @Test
        void wrapsOnlyTrueCyclesWithLazyInitialized() throws IOException {
            Compilation compilation = compile(
                    JavaFileObjects.forSourceString(
                            "test.Node",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.utils.codecs.annotations.GenerateCodec;
                            import java.util.Optional;
                            @GenerateCodec
                            public record Node(String name, Optional<Node> next) {}
                            """),
                    JavaFileObjects.forSourceString(
                            "test.Op",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.utils.codecs.annotations.*;
                            import java.util.List;
                            @GenerateDispatchCodec(subtypes = { Op.Single.class, Op.Group.class })
                            public interface Op {
                                @GenerateCodec @CodecKey("ns:single")
                                record Single(@DefaultDouble(Double.NaN) double weight) implements Op {}
                                @GenerateCodec @CodecKey("ns:group")
                                record Group(List<Op> ops) implements Op {}
                            }
                            """)
            );

            assertThat(compilation).succeededWithoutWarnings();
            assertTrue(ProcessorTestStubs.generatedSource(compilation, "test.NodeCodec")
                    .contains("Codec.lazyInitialized(() -> test.NodeCodec.CODEC)"));
            String opCode = ProcessorTestStubs.generatedSource(compilation, "test.OpCodec");
            assertTrue(opCode.contains("Codec.DOUBLE.optionalFieldOf(\"weight\", Double.NaN)"));
            assertTrue(opCode.contains("Codec.lazyInitialized(() -> test.OpCodec.CODEC).listOf()"));
            assertTrue(opCode.contains("default -> DataResult.error(() -> \"Unknown Op subtype: \" + value.getClass().getName());"));
        }
    }

    @Nested
    @DisplayName("Validation errors")
    class ValidationErrors {
        @ParameterizedTest(name = "{0}")
        @MethodSource("errorCases")
        void rejectsInvalidDeclarations(ErrorCase errorCase) {
            Compilation compilation = compile(errorCase.sources());
            assertThat(compilation).failed();
            assertThat(compilation).hadErrorContaining(errorCase.expectedError());
        }

        static Stream<ErrorCase> errorCases() {
            return Stream.of(
                    new ErrorCase(
                            "non-record class",
                            "only annotate records or enums",
                            JavaFileObjects.forSourceString(
                                    "test.NotARecord",
                                    "package test; import com.github.mkram17.bazaarutils.utils.codecs.annotations.GenerateCodec; @GenerateCodec public class NotARecord {}")),
                    new ErrorCase(
                            "non-sealed dispatch interface",
                            "without explicit subtypes can only annotate sealed interfaces",
                            JavaFileObjects.forSourceString(
                                    "test.NotSealed",
                                    "package test; import com.github.mkram17.bazaarutils.utils.codecs.annotations.GenerateDispatchCodec; @GenerateDispatchCodec public interface NotSealed {}")),
                    new ErrorCase(
                            "inline record with 2 components",
                            "requires exactly 1 record component",
                            JavaFileObjects.forSourceString(
                                    "test.BadInline",
                                    "package test; import com.github.mkram17.bazaarutils.utils.codecs.annotations.GenerateCodec; @GenerateCodec(inline = true) public record BadInline(int a, int b) {}")),
                    new ErrorCase(
                            "creator parameter mismatch",
                            "does not match any record component",
                            JavaFileObjects.forSourceString(
                                    "test.BadCreator",
                                    """
                                    package test;
                                    import com.github.mkram17.bazaarutils.utils.codecs.annotations.*;
                                    @GenerateCodec
                                    public record BadCreator(int amount) {
                                        @CodecCreator
                                        static BadCreator decode(int unknownParam) { return new BadCreator(unknownParam); }
                                    }
                                    """)),
                    new ErrorCase(
                            "unknown @DefaultEnum constant",
                            "Unknown enum constant 'BOGUS'",
                            JavaFileObjects.forSourceString("test.Mode", "package test; public enum Mode { FAST }"),
                            JavaFileObjects.forSourceString("test.Cfg", "package test; import com.github.mkram17.bazaarutils.utils.codecs.annotations.*; @GenerateCodec public record Cfg(@DefaultEnum(\"BOGUS\") Mode mode) {}")),
                    new ErrorCase(
                            "@UseDefault without @CodecDefault",
                            "requires a @CodecDefault static final field",
                            JavaFileObjects.forSourceString("test.Mode", "package test; public enum Mode { FAST }"),
                            JavaFileObjects.forSourceString("test.NoDefault", "package test; import com.github.mkram17.bazaarutils.utils.codecs.annotations.*; @GenerateCodec public record NoDefault(@UseDefault Mode mode) {}")),
                    new ErrorCase(
                            "private @CodecDefault field",
                            "@CodecDefault field must be static final and non-private",
                            JavaFileObjects.forSourceString(
                                    "test.PrivDefault",
                                    "package test; import com.github.mkram17.bazaarutils.utils.codecs.annotations.*; @GenerateCodec public record PrivDefault(@UseDefault int n) { @CodecDefault private static final PrivDefault DEFAULT = new PrivDefault(0); }")),
                    new ErrorCase(
                            "wrong-type @CodecDefault field",
                            "@CodecDefault field must have type test.WrongDefault",
                            JavaFileObjects.forSourceString(
                                    "test.WrongDefault",
                                    "package test; import com.github.mkram17.bazaarutils.utils.codecs.annotations.*; @GenerateCodec public record WrongDefault(@UseDefault int n) { @CodecDefault static final String DEFAULT = \"bad\"; }")),
                    new ErrorCase(
                            "multiple @CodecDefault fields",
                            "may declare at most one @CodecDefault field",
                            JavaFileObjects.forSourceString(
                                    "test.TwoDefaults",
                                    "package test; import com.github.mkram17.bazaarutils.utils.codecs.annotations.*; @GenerateCodec public record TwoDefaults(@UseDefault int n) { @CodecDefault static final TwoDefaults A = new TwoDefaults(0); @CodecDefault static final TwoDefaults B = new TwoDefaults(1); }")),
                    new ErrorCase(
                            "@CodecDefault on inline record",
                            "@CodecDefault is not supported on @GenerateCodec(inline = true) record test.InlineDefault",
                            JavaFileObjects.forSourceString(
                                    "test.InlineDefault",
                                    "package test; import com.github.mkram17.bazaarutils.utils.codecs.annotations.*; @GenerateCodec(inline = true) public record InlineDefault(@UseDefault int n) { @CodecDefault static final InlineDefault DEFAULT = new InlineDefault(0); }")),
                    new ErrorCase(
                            "@CodecDefault on 0-component record",
                            "@CodecDefault is not supported on 0-component record test.EmptyDefault",
                            JavaFileObjects.forSourceString(
                                    "test.EmptyDefault",
                                    "package test; import com.github.mkram17.bazaarutils.utils.codecs.annotations.*; @GenerateCodec public record EmptyDefault() { @CodecDefault static final EmptyDefault DEFAULT = new EmptyDefault(); }")),
                    new ErrorCase(
                            "non-final static @CodecDefault field",
                            "@CodecDefault field must be static final and non-private",
                            JavaFileObjects.forSourceString(
                                    "test.MutableDefault",
                                    "package test; import com.github.mkram17.bazaarutils.utils.codecs.annotations.*; @GenerateCodec public record MutableDefault(@UseDefault int n) { @CodecDefault static MutableDefault DEFAULT = new MutableDefault(0); }")),
                    new ErrorCase(
                            "@UseDefault combined with @DefaultInt",
                            "Multiple @Default* annotations",
                            JavaFileObjects.forSourceString(
                                    "test.ConflictingDefault",
                                    "package test; import com.github.mkram17.bazaarutils.utils.codecs.annotations.*; @GenerateCodec public record ConflictingDefault(@UseDefault @DefaultInt(1) int n) { @CodecDefault static final ConflictingDefault DEFAULT = new ConflictingDefault(0); }")),
                    new ErrorCase(
                            "@UseDefault combined with @Nullable",
                            "cannot be combined with @Nullable, Optional<T>, or OptionalLong",
                            JavaFileObjects.forSourceString(
                                    "test.NullableUseDefault",
                                    "package test; import com.github.mkram17.bazaarutils.utils.codecs.annotations.*; import org.jetbrains.annotations.Nullable; @GenerateCodec public record NullableUseDefault(@UseDefault @Nullable String s) { @CodecDefault static final NullableUseDefault DEFAULT = new NullableUseDefault(null); }")),
                    new ErrorCase(
                            "@UseDefault combined with Optional",
                            "cannot be combined with @Nullable, Optional<T>, or OptionalLong",
                            JavaFileObjects.forSourceString(
                                    "test.OptionalUseDefault",
                                    "package test; import com.github.mkram17.bazaarutils.utils.codecs.annotations.*; import java.util.Optional; @GenerateCodec public record OptionalUseDefault(@UseDefault Optional<String> s) { @CodecDefault static final OptionalUseDefault DEFAULT = new OptionalUseDefault(Optional.empty()); }")),
                    new ErrorCase(
                            "non-keyable map key",
                            "not keyable",
                            JavaFileObjects.forSourceString("test.BadKey", "package test; public final class BadKey {}"),
                            JavaFileObjects.forSourceString("test.Holder", "package test; import com.github.mkram17.bazaarutils.utils.codecs.annotations.GenerateCodec; import java.util.Map; @GenerateCodec public record Holder(Map<BadKey, String> map) {}")),
                    new ErrorCase(
                            "@Nullable on primitive",
                            "@Nullable cannot annotate primitive field",
                            JavaFileObjects.forSourceString(
                                    "test.NullPrim",
                                    "package test; import com.github.mkram17.bazaarutils.utils.codecs.annotations.GenerateCodec; import org.jetbrains.annotations.Nullable; @GenerateCodec public record NullPrim(@Nullable int count) {}")),
                    new ErrorCase(
                            "@Nullable combined with Optional",
                            "@Nullable cannot be combined with Optional<T>",
                            JavaFileObjects.forSourceString(
                                    "test.NullOpt",
                                    "package test; import com.github.mkram17.bazaarutils.utils.codecs.annotations.GenerateCodec; import org.jetbrains.annotations.Nullable; import java.util.Optional; @GenerateCodec public record NullOpt(@Nullable Optional<String> note) {}")),
                    new ErrorCase(
                            "@Nullable combined with OptionalLong",
                            "@Nullable cannot be combined with OptionalLong",
                            JavaFileObjects.forSourceString(
                                    "test.NullOptLong",
                                    "package test; import com.github.mkram17.bazaarutils.utils.codecs.annotations.GenerateCodec; import org.jetbrains.annotations.Nullable; import java.util.OptionalLong; @GenerateCodec public record NullOptLong(@Nullable OptionalLong expiresAt) {}")),
                    new ErrorCase(
                            "invalid @IncludedCodec without @GenerateCodec",
                            "must have type Codec<T> or MapCodec<T>",
                            JavaFileObjects.forSourceString(
                                    "test.BadIncludedOnly",
                                    """
                                    package test;
                                    import com.github.mkram17.bazaarutils.utils.codecs.annotations.IncludedCodec;
                                    public final class BadIncludedOnly {
                                        @IncludedCodec
                                        public static final String NOT_A_CODEC = "oops";
                                    }
                                    """)),
                    new ErrorCase(
                            "unknown @NamedCodec",
                            "Unknown @NamedCodec(\"missing\")",
                            JavaFileObjects.forSourceString(
                                    "test.MissingNamed",
                                    """
                                    package test;
                                    import com.github.mkram17.bazaarutils.utils.codecs.annotations.*;
                                    @GenerateCodec
                                    public record MissingNamed(@NamedCodec("missing") String value) {}
                                    """)),
                    new ErrorCase(
                            "@NamedCodec type mismatch",
                            "@NamedCodec(\"text\") provides java.lang.String but test.WrongType.count requires int",
                            JavaFileObjects.forSourceString(
                                    "test.Codecs",
                                    """
                                    package test;
                                    import com.github.mkram17.bazaarutils.utils.codecs.annotations.IncludedCodec;
                                    import com.mojang.serialization.Codec;
                                    public final class Codecs {
                                        @IncludedCodec(named = "text")
                                        public static final Codec<String> TEXT = null;
                                    }
                                    """),
                            JavaFileObjects.forSourceString(
                                    "test.WrongType",
                                    """
                                    package test;
                                    import com.github.mkram17.bazaarutils.utils.codecs.annotations.*;
                                    @GenerateCodec
                                    public record WrongType(@NamedCodec("text") int count) {}
                                    """)),
                    new ErrorCase(
                            "cross-package protected @GenerateCodec reference",
                            "Cannot reference package-private @GenerateCodec type pkg_a.Outer.ProtectedEntry from pkg_b.Sub.Consumer",
                            JavaFileObjects.forSourceString(
                                    "pkg_a.Outer",
                                    """
                                    package pkg_a;
                                    import com.github.mkram17.bazaarutils.utils.codecs.annotations.GenerateCodec;
                                    public class Outer {
                                        @GenerateCodec
                                        protected record ProtectedEntry(String token) {}
                                    }
                                    """),
                            JavaFileObjects.forSourceString(
                                    "pkg_b.Sub",
                                    """
                                    package pkg_b;
                                    import com.github.mkram17.bazaarutils.utils.codecs.annotations.GenerateCodec;
                                    import pkg_a.Outer;
                                    public class Sub extends Outer {
                                        @GenerateCodec
                                        public record Consumer(ProtectedEntry entry) {}
                                    }
                                    """))
            );
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private static Compilation compile(JavaFileObject... extra) {
        return ProcessorTestStubs.compileWith(
                new BazaarUtilsCodecProcessor(),
                ProcessorTestStubs.codecStubs(),
                extra);
    }

    record ErrorCase(String name, String expectedError, JavaFileObject... sources) {
        @Override
        public String toString() {
            return name;
        }
    }
}
