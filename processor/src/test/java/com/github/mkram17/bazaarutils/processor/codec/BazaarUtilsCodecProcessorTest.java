package com.github.mkram17.bazaarutils.processor.codec;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.JavaFileObjects;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import javax.tools.JavaFileObject;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BazaarUtilsCodecProcessorTest {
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
        String code = generatedSource(compilation, "test.SampleCodec");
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
        String shapeCode = generatedSource(compilation, "test.ShapeCodec");
        assertTrue(shapeCode.contains("public static final class Unit"));
        assertTrue(shapeCode.contains("MapCodec.unit(test.Shape.Unit.INSTANCE)"));
        assertTrue(shapeCode.contains("MapCodec<test.Shape> MAP_CODEC = com.github.mkram17.bazaarutils.utils.codecs.CodecUtils.partialDispatchMap("));
        assertTrue(shapeCode.contains("DataResult.success(test.ShapeCodec.Box.MAP_CODEC)"));
        assertTrue(shapeCode.contains("case test.Shape.CustomLeaf _ -> \"custom_box\";"));
        assertTrue(shapeCode.contains("DataResult.success(test.Shape.CustomLeaf.CODEC)"));
        assertTrue(shapeCode.contains("Codec<test.Shape> CODEC = MAP_CODEC.codec();"));

        String internalCode = generatedSource(compilation, "test.InternalEntryCodec");
        assertTrue(internalCode.contains("final class InternalEntryCodec"));
        assertFalse(internalCode.contains("public final class InternalEntryCodec"));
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
        String code = generatedSource(compilation, "test.RangePriceCodec");
        assertTrue(code.contains("java.util.Optional.of(recordValue.minPrice())"));
        assertTrue(code.contains("java.util.Optional.of(recordValue.maxPrice())"));
        assertTrue(code.contains("test.RangePrice.decode(value, volume, minPrice.orElse(null), maxPrice.orElse(null))"));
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
        assertTrue(generatedSource(compilation, "test.NodeCodec").contains("Codec.lazyInitialized(() -> test.NodeCodec.CODEC)"));
        String opCode = generatedSource(compilation, "test.OpCodec");
        assertTrue(opCode.contains("Codec.DOUBLE.optionalFieldOf(\"weight\", Double.NaN)"));
        assertTrue(opCode.contains("Codec.lazyInitialized(() -> test.OpCodec.CODEC).listOf()"));
        assertTrue(opCode.contains("default -> DataResult.error(() -> \"Unknown Op subtype: \" + value.getClass().getName());"));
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
        String taxCode = generatedSource(compilation, "test.TaxCodec");
        assertTrue(taxCode.contains("CodecUtils.catching(Codec.DOUBLE.xmap(test.Tax::new, test.Tax::percent))"));
        assertFalse(taxCode.contains("import com.mojang.serialization.DataResult;"));
        assertFalse(taxCode.contains("import com.mojang.serialization.MapCodec;"));
        assertFalse(taxCode.contains("import com.mojang.serialization.codecs.RecordCodecBuilder;"));

        String tierCode = generatedSource(compilation, "test.TierCodec");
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
        String modeCode = generatedSource(compilation, "test.ModeCodec");
        assertTrue(modeCode.contains("CodecUtils.stringRepresentableCodec(test.Mode::values)"));
        String settingsCode = generatedSource(compilation, "test.SettingsCodec");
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
        String code = generatedSource(compilation, "test.WithInstanceCodec");
        assertTrue(code.contains("codecInstance -> codecInstance.group("));
        assertTrue(code.contains("(instance, count) -> new test.WithInstance(instance.orElse(null), count)"));
    }

    @Test
    void rejectsInvalidDeclarations() {
        assertThat(compile(JavaFileObjects.forSourceString(
                "test.NotARecord",
                "package test; import com.github.mkram17.bazaarutils.utils.codecs.annotations.GenerateCodec; @GenerateCodec public class NotARecord {}")))
                .hadErrorContaining("only annotate records or enums");

        assertThat(compile(JavaFileObjects.forSourceString(
                "test.NotSealed",
                "package test; import com.github.mkram17.bazaarutils.utils.codecs.annotations.GenerateDispatchCodec; @GenerateDispatchCodec public interface NotSealed {}")))
                .hadErrorContaining("without explicit subtypes can only annotate sealed interfaces");

        assertThat(compile(JavaFileObjects.forSourceString(
                "test.BadInline",
                "package test; import com.github.mkram17.bazaarutils.utils.codecs.annotations.GenerateCodec; @GenerateCodec(inline = true) public record BadInline(int a, int b) {}")))
                .hadErrorContaining("requires exactly 1 record component");

        assertThat(compile(JavaFileObjects.forSourceString(
                "test.BadCreator",
                """
                package test;
                import com.github.mkram17.bazaarutils.utils.codecs.annotations.*;
                @GenerateCodec
                public record BadCreator(int amount) {
                    @CodecCreator
                    static BadCreator decode(int unknownParam) { return new BadCreator(unknownParam); }
                }
                """)))
                .hadErrorContaining("does not match any record component");

        assertThat(compile(
                JavaFileObjects.forSourceString("test.Mode", "package test; public enum Mode { FAST }"),
                JavaFileObjects.forSourceString("test.Cfg", "package test; import com.github.mkram17.bazaarutils.utils.codecs.annotations.*; @GenerateCodec public record Cfg(@DefaultEnum(\"BOGUS\") Mode mode) {}")))
                .hadErrorContaining("Unknown enum constant 'BOGUS'");

        assertThat(compile(
                JavaFileObjects.forSourceString("test.BadKey", "package test; public final class BadKey {}"),
                JavaFileObjects.forSourceString("test.Holder", "package test; import com.github.mkram17.bazaarutils.utils.codecs.annotations.GenerateCodec; import java.util.Map; @GenerateCodec public record Holder(Map<BadKey, String> map) {}")))
                .hadErrorContaining("not keyable");

        assertThat(compile(JavaFileObjects.forSourceString(
                "test.NullPrim",
                "package test; import com.github.mkram17.bazaarutils.utils.codecs.annotations.GenerateCodec; import org.jetbrains.annotations.Nullable; @GenerateCodec public record NullPrim(@Nullable int count) {}")))
                .hadErrorContaining("@Nullable cannot annotate primitive field");

        assertThat(compile(JavaFileObjects.forSourceString(
                "test.NullOpt",
                "package test; import com.github.mkram17.bazaarutils.utils.codecs.annotations.GenerateCodec; import org.jetbrains.annotations.Nullable; import java.util.Optional; @GenerateCodec public record NullOpt(@Nullable Optional<String> note) {}")))
                .hadErrorContaining("@Nullable cannot be combined with Optional<T>");
    }

    @Test
    void rejectsInvalidIncludedCodecWithoutAnyGenerateCodec() {
        Compilation compilation = compile(
                JavaFileObjects.forSourceString(
                        "test.BadIncludedOnly",
                        """
                        package test;
                        import com.github.mkram17.bazaarutils.utils.codecs.annotations.IncludedCodec;
                        public final class BadIncludedOnly {
                            @IncludedCodec
                            public static final String NOT_A_CODEC = "oops";
                        }
                        """)
        );

        assertThat(compilation).failed();
        assertThat(compilation).hadErrorContaining("must have type Codec<T> or MapCodec<T>");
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
        String code = generatedSource(compilation, "test.TrickyFieldCodec");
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
        String code = generatedSource(compilation, "test.AnnotatedListCodec");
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
        String prims = generatedSource(compilation, "test.DefaultPrimitivesCodec");
        assertTrue(prims.contains("Codec.BOOL.optionalFieldOf(\"flag\", true)"));
        assertTrue(prims.contains("Codec.INT.optionalFieldOf(\"count\", 42)"));
        assertTrue(prims.contains("Codec.LONG.optionalFieldOf(\"elapsed\", 99L)"));
        assertTrue(prims.contains("Codec.DOUBLE.optionalFieldOf(\"ratio\", 1.5d)"));

        String objs = generatedSource(compilation, "test.DefaultObjectsCodec");
        assertTrue(objs.contains("Codec.STRING.optionalFieldOf(\"display_label\", \"untitled\")"));
        assertTrue(objs.contains("Codec.STRING.listOf().optionalFieldOf(\"items\", java.util.List.of())"));
        assertTrue(objs.contains("optionalFieldOf(\"tags\", java.util.Set.of())"));
        assertTrue(objs.contains("optionalFieldOf(\"scores\", java.util.Map.of())"));
    }

    @Test
    void rejectsUnknownNamedCodecTypeMismatchAndCrossPackagePrivateCodec() {
        assertThat(compile(JavaFileObjects.forSourceString(
                "test.MissingNamed",
                """
                package test;
                import com.github.mkram17.bazaarutils.utils.codecs.annotations.*;
                @GenerateCodec
                public record MissingNamed(@NamedCodec("missing") String value) {}
                """)))
                .hadErrorContaining("Unknown @NamedCodec(\"missing\")");

        assertThat(compile(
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
                        """)))
                .hadErrorContaining("@NamedCodec(\"text\") provides java.lang.String but test.WrongType.count requires int");

        assertThat(compile(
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
                        """)))
                .hadErrorContaining("Cannot reference package-private @GenerateCodec type pkg_a.Outer.ProtectedEntry from pkg_b.Sub.Consumer");
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private static List<JavaFileObject> coreStubs() {
        return List.of(
                JavaFileObjects.forSourceString(
                        "com.mojang.serialization.DataResult",
                        """
                        package com.mojang.serialization;
                        import java.util.function.Supplier;
                        public interface DataResult<R> {
                            static <R> DataResult<R> success(R result) { return null; }
                            static <R> DataResult<R> error(Supplier<String> message) { return null; }
                        }
                        """),
                JavaFileObjects.forSourceString(
                        "com.mojang.serialization.MapCodec",
                        """
                        package com.mojang.serialization;
                        import com.mojang.serialization.codecs.RecordCodecBuilder;
                        import java.util.function.Function;
                        public abstract class MapCodec<A> {
                            public static <A> MapCodec<A> unit(A value) { return null; }
                            public Codec<A> codec() { return null; }
                            public <O> RecordCodecBuilder<O, A> forGetter(Function<O, A> getter) { return null; }
                        }
                        """),
                JavaFileObjects.forSourceString(
                        "com.mojang.serialization.Codec",
                        """
                        package com.mojang.serialization;
                        import java.util.List;
                        import java.util.Map;
                        import java.util.Optional;
                        import java.util.function.Function;
                        import java.util.function.Supplier;
                        public interface Codec<A> {
                            Codec<Boolean> BOOL = null;
                            Codec<Byte> BYTE = null;
                            Codec<Short> SHORT = null;
                            Codec<Integer> INT = null;
                            Codec<Long> LONG = null;
                            Codec<Float> FLOAT = null;
                            Codec<Double> DOUBLE = null;
                            Codec<String> STRING = null;
                            default Codec<List<A>> listOf() { return null; }
                            default <S> Codec<S> xmap(Function<? super A, ? extends S> to, Function<? super S, ? extends A> from) { return null; }
                            default MapCodec<A> fieldOf(String name) { return null; }
                            default MapCodec<Optional<A>> optionalFieldOf(String name) { return null; }
                            default MapCodec<A> optionalFieldOf(String name, A defaultValue) { return null; }
                            default <E> Codec<E> partialDispatch(String key, Function<? super E, ? extends DataResult<? extends A>> type, Function<? super A, ? extends DataResult<? extends MapCodec<? extends E>>> codec) { return null; }
                            static <K, V> Codec<Map<K, V>> unboundedMap(Codec<K> keyCodec, Codec<V> valueCodec) { return null; }
                            static <A> Codec<A> lazyInitialized(Supplier<Codec<A>> delegate) { return null; }
                        }
                        """),
                JavaFileObjects.forSourceString(
                        "com.mojang.serialization.codecs.RecordCodecBuilder",
                        """
                        package com.mojang.serialization.codecs;
                        import com.mojang.serialization.MapCodec;
                        import java.util.function.Function;
                        public final class RecordCodecBuilder<O, T> {
                            public static <O> MapCodec<O> mapCodec(Function<Instance<O>, ? extends App<O>> builder) { return null; }
                            public interface App<O> {}
                            public interface Instance<O> {
                                <T1> P1<O, T1> group(RecordCodecBuilder<O, T1> f1);
                                <T1, T2> P2<O, T1, T2> group(RecordCodecBuilder<O, T1> f1, RecordCodecBuilder<O, T2> f2);
                                <T1, T2, T3, T4> P4<O, T1, T2, T3, T4> group(
                                        RecordCodecBuilder<O, T1> f1, RecordCodecBuilder<O, T2> f2,
                                        RecordCodecBuilder<O, T3> f3, RecordCodecBuilder<O, T4> f4);
                                <T1, T2, T3, T4, T5, T6, T7, T8, T9> P9<O, T1, T2, T3, T4, T5, T6, T7, T8, T9> group(
                                        RecordCodecBuilder<O, T1> f1, RecordCodecBuilder<O, T2> f2, RecordCodecBuilder<O, T3> f3,
                                        RecordCodecBuilder<O, T4> f4, RecordCodecBuilder<O, T5> f5, RecordCodecBuilder<O, T6> f6,
                                        RecordCodecBuilder<O, T7> f7, RecordCodecBuilder<O, T8> f8, RecordCodecBuilder<O, T9> f9);
                            }
                            public interface Fn2<A, B, R> { R apply(A a, B b); }
                            public interface Fn4<A, B, C, D, R> { R apply(A a, B b, C c, D d); }
                            public interface Fn9<A, B, C, D, E, F, G, H, I, R> { R apply(A a, B b, C c, D d, E e, F f, G g, H h, I i); }
                            public interface P1<O, T1> { App<O> apply(Instance<O> instance, Function<T1, O> ctor); }
                            public interface P2<O, T1, T2> { App<O> apply(Instance<O> instance, Fn2<T1, T2, O> ctor); }
                            public interface P4<O, T1, T2, T3, T4> { App<O> apply(Instance<O> instance, Fn4<T1, T2, T3, T4, O> ctor); }
                            public interface P9<O, T1, T2, T3, T4, T5, T6, T7, T8, T9> { App<O> apply(Instance<O> instance, Fn9<T1, T2, T3, T4, T5, T6, T7, T8, T9, O> ctor); }
                        }
                        """),
                JavaFileObjects.forSourceString(
                        "org.jetbrains.annotations.Nullable",
                        """
                        package org.jetbrains.annotations;
                        import java.lang.annotation.*;
                        @Retention(RetentionPolicy.CLASS)
                        @Target({ElementType.METHOD, ElementType.FIELD, ElementType.PARAMETER, ElementType.LOCAL_VARIABLE, ElementType.TYPE_USE})
                        public @interface Nullable {}
                        """),
                JavaFileObjects.forSourceString(
                        "net.minecraft.util.StringRepresentable",
                        """
                        package net.minecraft.util;
                        import com.mojang.serialization.Codec;
                        public interface StringRepresentable {
                            String getSerializedName();
                            class EnumCodec<E extends Enum<E> & StringRepresentable> implements Codec<E> {}
                        }
                        """),
                JavaFileObjects.forSourceString(
                        "com.github.mkram17.bazaarutils.utils.codecs.CodecUtils",
                        """
                        package com.github.mkram17.bazaarutils.utils.codecs;
                        import com.mojang.serialization.Codec;
                        import com.mojang.serialization.DataResult;
                        import com.mojang.serialization.MapCodec;
                        import net.minecraft.util.StringRepresentable;
                        import java.util.Set;
                        import java.util.function.Function;
                        import java.util.function.Supplier;
                        public final class CodecUtils {
                            public static final Codec<Integer> INT_KEY = null;
                            public static final Codec<Long> LONG_KEY = null;
                            public static <E extends Enum<E>> Codec<E> enumCodec(Class<E> type) { return null; }
                            public static <E extends Enum<E> & StringRepresentable> StringRepresentable.EnumCodec<E> stringRepresentableCodec(Supplier<E[]> values) { return null; }
                            public static <T> Codec<T> catching(Codec<T> delegate) { return null; }
                            public static <T> MapCodec<T> catching(MapCodec<T> delegate) { return null; }
                            public static <K, V> MapCodec<V> partialDispatchMap(
                                    String typeKey,
                                    Codec<K> keyCodec,
                                    Function<? super V, ? extends DataResult<? extends K>> type,
                                    Function<? super K, ? extends DataResult<? extends MapCodec<? extends V>>> codec) { return null; }
                            public static <T> Codec<Set<T>> immutableSet(Codec<T> elementCodec) { return null; }
                        }
                        """),
                JavaFileObjects.forSourceString(
                        "com.github.mkram17.bazaarutils.utils.codecs.annotations.GenerateCodec",
                        """
                        package com.github.mkram17.bazaarutils.utils.codecs.annotations;
                        import java.lang.annotation.*;
                        @Retention(RetentionPolicy.SOURCE) @Target(ElementType.TYPE)
                        public @interface GenerateCodec { boolean inline() default false; }
                        """),
                JavaFileObjects.forSourceString(
                        "com.github.mkram17.bazaarutils.utils.codecs.annotations.GenerateDispatchCodec",
                        """
                        package com.github.mkram17.bazaarutils.utils.codecs.annotations;
                        import java.lang.annotation.*;
                        @Retention(RetentionPolicy.SOURCE) @Target(ElementType.TYPE)
                        public @interface GenerateDispatchCodec {
                            String field() default "type";
                            Class<?>[] subtypes() default {};
                        }
                        """),
                JavaFileObjects.forSourceString(
                        "com.github.mkram17.bazaarutils.utils.codecs.annotations.CodecKey",
                        """
                        package com.github.mkram17.bazaarutils.utils.codecs.annotations;
                        import java.lang.annotation.*;
                        @Retention(RetentionPolicy.SOURCE) @Target(ElementType.TYPE)
                        public @interface CodecKey { String value(); }
                        """),
                JavaFileObjects.forSourceString(
                        "com.github.mkram17.bazaarutils.utils.codecs.annotations.CodecCreator",
                        """
                        package com.github.mkram17.bazaarutils.utils.codecs.annotations;
                        import java.lang.annotation.*;
                        @Retention(RetentionPolicy.SOURCE) @Target(ElementType.METHOD)
                        public @interface CodecCreator {}
                        """),
                JavaFileObjects.forSourceString(
                        "com.github.mkram17.bazaarutils.utils.codecs.annotations.FieldName",
                        """
                        package com.github.mkram17.bazaarutils.utils.codecs.annotations;
                        import java.lang.annotation.*;
                        @Retention(RetentionPolicy.SOURCE) @Target({ElementType.RECORD_COMPONENT, ElementType.FIELD, ElementType.PARAMETER})
                        public @interface FieldName { String value(); }
                        """),
                JavaFileObjects.forSourceString(
                        "com.github.mkram17.bazaarutils.utils.codecs.annotations.IncludedCodec",
                        """
                        package com.github.mkram17.bazaarutils.utils.codecs.annotations;
                        import java.lang.annotation.*;
                        @Retention(RetentionPolicy.SOURCE) @Target(ElementType.FIELD)
                        public @interface IncludedCodec { String named() default ""; boolean keyable() default false; }
                        """),
                JavaFileObjects.forSourceString(
                        "com.github.mkram17.bazaarutils.utils.codecs.annotations.NamedCodec",
                        """
                        package com.github.mkram17.bazaarutils.utils.codecs.annotations;
                        import java.lang.annotation.*;
                        @Retention(RetentionPolicy.SOURCE) @Target({ElementType.RECORD_COMPONENT, ElementType.FIELD, ElementType.PARAMETER})
                        public @interface NamedCodec { String value(); }
                        """),
                JavaFileObjects.forSourceString(
                        "com.github.mkram17.bazaarutils.utils.codecs.annotations.DefaultInt",
                        """
                        package com.github.mkram17.bazaarutils.utils.codecs.annotations;
                        import java.lang.annotation.*;
                        @Retention(RetentionPolicy.SOURCE) @Target({ElementType.RECORD_COMPONENT, ElementType.FIELD, ElementType.PARAMETER})
                        public @interface DefaultInt { int value() default 0; }
                        """),
                JavaFileObjects.forSourceString(
                        "com.github.mkram17.bazaarutils.utils.codecs.annotations.DefaultLong",
                        """
                        package com.github.mkram17.bazaarutils.utils.codecs.annotations;
                        import java.lang.annotation.*;
                        @Retention(RetentionPolicy.SOURCE) @Target({ElementType.RECORD_COMPONENT, ElementType.FIELD, ElementType.PARAMETER})
                        public @interface DefaultLong { long value() default 0L; }
                        """),
                JavaFileObjects.forSourceString(
                        "com.github.mkram17.bazaarutils.utils.codecs.annotations.DefaultDouble",
                        """
                        package com.github.mkram17.bazaarutils.utils.codecs.annotations;
                        import java.lang.annotation.*;
                        @Retention(RetentionPolicy.SOURCE) @Target({ElementType.RECORD_COMPONENT, ElementType.FIELD, ElementType.PARAMETER})
                        public @interface DefaultDouble { double value() default 0.0; }
                        """),
                JavaFileObjects.forSourceString(
                        "com.github.mkram17.bazaarutils.utils.codecs.annotations.DefaultBoolean",
                        """
                        package com.github.mkram17.bazaarutils.utils.codecs.annotations;
                        import java.lang.annotation.*;
                        @Retention(RetentionPolicy.SOURCE) @Target({ElementType.RECORD_COMPONENT, ElementType.FIELD, ElementType.PARAMETER})
                        public @interface DefaultBoolean { boolean value() default false; }
                        """),
                JavaFileObjects.forSourceString(
                        "com.github.mkram17.bazaarutils.utils.codecs.annotations.DefaultString",
                        """
                        package com.github.mkram17.bazaarutils.utils.codecs.annotations;
                        import java.lang.annotation.*;
                        @Retention(RetentionPolicy.SOURCE) @Target({ElementType.RECORD_COMPONENT, ElementType.FIELD, ElementType.PARAMETER})
                        public @interface DefaultString { String value() default ""; }
                        """),
                JavaFileObjects.forSourceString(
                        "com.github.mkram17.bazaarutils.utils.codecs.annotations.DefaultEnum",
                        """
                        package com.github.mkram17.bazaarutils.utils.codecs.annotations;
                        import java.lang.annotation.*;
                        @Retention(RetentionPolicy.SOURCE) @Target({ElementType.RECORD_COMPONENT, ElementType.FIELD, ElementType.PARAMETER})
                        public @interface DefaultEnum { String value(); }
                        """),
                JavaFileObjects.forSourceString(
                        "com.github.mkram17.bazaarutils.utils.codecs.annotations.DefaultEmpty",
                        """
                        package com.github.mkram17.bazaarutils.utils.codecs.annotations;
                        import java.lang.annotation.*;
                        @Retention(RetentionPolicy.SOURCE) @Target({ElementType.RECORD_COMPONENT, ElementType.FIELD, ElementType.PARAMETER})
                        public @interface DefaultEmpty {}
                        """)
        );
    }

    private static Compilation compile(JavaFileObject... extra) {
        List<JavaFileObject> sources = new ArrayList<>(coreStubs());
        sources.addAll(List.of(extra));
        return javac()
                .withProcessors(new BazaarUtilsCodecProcessor())
                .compile(sources);
    }

    private static String generatedSource(Compilation compilation, String fqcn) throws IOException {
        return compilation
                .generatedSourceFile(fqcn)
                .orElseThrow()
                .getCharContent(false)
                .toString();
    }
}
