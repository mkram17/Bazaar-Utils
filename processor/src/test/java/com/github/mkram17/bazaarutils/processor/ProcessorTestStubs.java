package com.github.mkram17.bazaarutils.processor;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.JavaFileObjects;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import javax.annotation.processing.Processor;
import javax.tools.JavaFileObject;

import static com.google.testing.compile.Compiler.javac;

/** Shared annotation-processor stub sources and compilation helpers for APT unit tests. */
public final class ProcessorTestStubs {
    private ProcessorTestStubs() {}

    public static Compilation compileWith(Processor processor, List<JavaFileObject> baseStubs, JavaFileObject... extra) {
        List<JavaFileObject> sources = new ArrayList<>(baseStubs);
        sources.addAll(List.of(extra));

        return javac().withProcessors(processor).compile(sources);
    }

    public static String generatedSource(Compilation compilation, String fqcn) throws IOException {
        return compilation
                .generatedSourceFile(fqcn)
                .orElseThrow()
                .getCharContent(false)
                .toString();
    }

    public static List<JavaFileObject> moduleStubs() {
        return List.of(
                JavaFileObjects.forSourceString(
                        "com.github.mkram17.bazaarutils.core.module.InitPhase",
                        """
                        package com.github.mkram17.bazaarutils.core.module;
                        public enum InitPhase { PRE_INIT, MAIN, LATE_INIT }
                        """),
                JavaFileObjects.forSourceString(
                        "com.github.mkram17.bazaarutils.core.module.BazaarUtilsBinding",
                        """
                        package com.github.mkram17.bazaarutils.core.module;
                        import java.lang.annotation.*;
                        @Retention(RetentionPolicy.CLASS)
                        @Target({ElementType.TYPE, ElementType.FIELD, ElementType.METHOD, ElementType.ANNOTATION_TYPE})
                        public @interface BazaarUtilsBinding {
                            InitPhase phase() default InitPhase.MAIN;
                            Class<?>[] dependsOn() default {};
                            int priority() default 0;
                            Class<?> contract() default Object.class;
                        }
                        """),
                JavaFileObjects.forSourceString(
                        "com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule",
                        """
                        package com.github.mkram17.bazaarutils.core.module;
                        import java.lang.annotation.*;
                        @BazaarUtilsBinding
                        @Retention(RetentionPolicy.CLASS)
                        @Target(ElementType.TYPE)
                        public @interface BazaarUtilsModule {
                            InitPhase phase() default InitPhase.MAIN;
                            Class<?>[] dependsOn() default {};
                            int priority() default 0;
                        }
                        """),
                JavaFileObjects.forSourceString(
                        "com.github.mkram17.bazaarutils.core.lifecycle.OnModuleInit",
                        """
                        package com.github.mkram17.bazaarutils.core.lifecycle;
                        public interface OnModuleInit { void onModuleInit(); }
                        """),
                JavaFileObjects.forSourceString(
                        "com.github.mkram17.bazaarutils.core.module.BootstrapSummary",
                        """
                        package com.github.mkram17.bazaarutils.core.module;
                        import com.google.common.collect.ImmutableMap;
                        public record BootstrapSummary(
                                ImmutableMap<InitPhase, Integer> bindingsByPhase,
                                ImmutableMap<String, Integer> stereotypeCounts,
                                ImmutableMap<Class<?>, Integer> injectedCollectionCounts
                        ) {
                            public static final BootstrapSummary EMPTY =
                                    new BootstrapSummary(ImmutableMap.of(), ImmutableMap.of(), ImmutableMap.of());
                        }
                        """),
                JavaFileObjects.forSourceString(
                        "com.github.mkram17.bazaarutils.core.module.ModuleBootstrapPlan",
                        """
                        package com.github.mkram17.bazaarutils.core.module;
                        import com.google.common.collect.ImmutableList;
                        public interface ModuleBootstrapPlan {
                            ImmutableList<ModuleEntry> createPhase(InitPhase phase);
                            default BootstrapSummary summary() { return BootstrapSummary.EMPTY; }
                        }
                        """),
                JavaFileObjects.forSourceString(
                        "com.github.mkram17.bazaarutils.core.module.ModuleEntry",
                        """
                        package com.github.mkram17.bazaarutils.core.module;
                        import com.github.mkram17.bazaarutils.core.lifecycle.OnModuleInit;
                        public record ModuleEntry(Object instance, OnModuleInit initHook, boolean hasEventBusSubscriptions) {}
                        """),
                JavaFileObjects.forSourceString(
                        "tech.thatgravyboat.skyblockapi.api.events.base.Subscription",
                        """
                        package tech.thatgravyboat.skyblockapi.api.events.base;
                        import java.lang.annotation.*;
                        @Retention(RetentionPolicy.RUNTIME)
                        @Target(ElementType.METHOD)
                        public @interface Subscription {
                            boolean inherited() default false;
                        }
                        """)
        );
    }

    public static List<JavaFileObject> compatStubs() {
        return List.of(
                JavaFileObjects.forSourceString(
                        "com.github.mkram17.bazaarutils.core.compat.CompatFactory",
                        """
                        package com.github.mkram17.bazaarutils.core.compat;
                        public interface CompatFactory<S> { S create(); }
                        """),
                JavaFileObjects.forSourceString(
                        "com.github.mkram17.bazaarutils.core.compat.CompatEntry",
                        """
                        package com.github.mkram17.bazaarutils.core.compat;
                        import net.fabricmc.loader.api.metadata.version.VersionPredicate;
                        public interface CompatEntry<S> {
                            String modId();
                            VersionPredicate versionRange();
                            int priority();
                            String implementationName();
                            Class<S> type();
                            CompatFactory<S> factory();
                        }
                        """),
                JavaFileObjects.forSourceString(
                        "com.github.mkram17.bazaarutils.core.compat.CompatProvider",
                        """
                        package com.github.mkram17.bazaarutils.core.compat;
                        import java.lang.annotation.*;
                        @Retention(RetentionPolicy.SOURCE)
                        @Target(ElementType.TYPE)
                        public @interface CompatProvider {
                            String modId();
                            String versionRange() default "*";
                            int priority() default 0;
                            Class<?> service();
                        }
                        """),
                JavaFileObjects.forSourceString(
                        "com.github.mkram17.bazaarutils.core.compat.CompatVersionPredicates",
                        """
                        package com.github.mkram17.bazaarutils.core.compat;
                        import net.fabricmc.loader.api.VersionParsingException;
                        import net.fabricmc.loader.api.metadata.version.VersionPredicate;
                        public final class CompatVersionPredicates {
                            public static VersionPredicate parse(String range) {
                                try { return VersionPredicate.parse(range); }
                                catch (VersionParsingException exception) { throw new IllegalArgumentException(exception); }
                            }
                        }
                        """)
        );
    }

    public static List<JavaFileObject> codecStubs() {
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
                                <T1, T2, T3> P3<O, T1, T2, T3> group(
                                        RecordCodecBuilder<O, T1> f1, RecordCodecBuilder<O, T2> f2, RecordCodecBuilder<O, T3> f3);
                                <T1, T2, T3, T4> P4<O, T1, T2, T3, T4> group(
                                        RecordCodecBuilder<O, T1> f1, RecordCodecBuilder<O, T2> f2,
                                        RecordCodecBuilder<O, T3> f3, RecordCodecBuilder<O, T4> f4);
                                <T1, T2, T3, T4, T5, T6> P6<O, T1, T2, T3, T4, T5, T6> group(
                                        RecordCodecBuilder<O, T1> f1, RecordCodecBuilder<O, T2> f2, RecordCodecBuilder<O, T3> f3,
                                        RecordCodecBuilder<O, T4> f4, RecordCodecBuilder<O, T5> f5, RecordCodecBuilder<O, T6> f6);
                                <T1, T2, T3, T4, T5, T6, T7, T8, T9> P9<O, T1, T2, T3, T4, T5, T6, T7, T8, T9> group(
                                        RecordCodecBuilder<O, T1> f1, RecordCodecBuilder<O, T2> f2, RecordCodecBuilder<O, T3> f3,
                                        RecordCodecBuilder<O, T4> f4, RecordCodecBuilder<O, T5> f5, RecordCodecBuilder<O, T6> f6,
                                        RecordCodecBuilder<O, T7> f7, RecordCodecBuilder<O, T8> f8, RecordCodecBuilder<O, T9> f9);
                            }
                            public interface Fn2<A, B, R> { R apply(A a, B b); }
                            public interface Fn3<A, B, C, R> { R apply(A a, B b, C c); }
                            public interface Fn4<A, B, C, D, R> { R apply(A a, B b, C c, D d); }
                            public interface Fn6<A, B, C, D, E, F, R> { R apply(A a, B b, C c, D d, E e, F f); }
                            public interface Fn9<A, B, C, D, E, F, G, H, I, R> { R apply(A a, B b, C c, D d, E e, F f, G g, H h, I i); }
                            public interface P1<O, T1> { App<O> apply(Instance<O> instance, Function<T1, O> ctor); }
                            public interface P2<O, T1, T2> { App<O> apply(Instance<O> instance, Fn2<T1, T2, O> ctor); }
                            public interface P3<O, T1, T2, T3> { App<O> apply(Instance<O> instance, Fn3<T1, T2, T3, O> ctor); }
                            public interface P4<O, T1, T2, T3, T4> { App<O> apply(Instance<O> instance, Fn4<T1, T2, T3, T4, O> ctor); }
                            public interface P6<O, T1, T2, T3, T4, T5, T6> { App<O> apply(Instance<O> instance, Fn6<T1, T2, T3, T4, T5, T6, O> ctor); }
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
                        "net.minecraft.util.ExtraCodecs",
                        """
                        package net.minecraft.util;
                        import com.mojang.serialization.MapCodec;
                        import java.util.Optional;
                        import java.util.OptionalLong;
                        public final class ExtraCodecs {
                            public static MapCodec<OptionalLong> asOptionalLong(MapCodec<Optional<Long>> codec) { return null; }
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
                        """),
                JavaFileObjects.forSourceString(
                        "com.github.mkram17.bazaarutils.utils.codecs.annotations.CodecDefault",
                        """
                        package com.github.mkram17.bazaarutils.utils.codecs.annotations;
                        import java.lang.annotation.*;
                        @Retention(RetentionPolicy.SOURCE) @Target(ElementType.FIELD)
                        public @interface CodecDefault {}
                        """),
                JavaFileObjects.forSourceString(
                        "com.github.mkram17.bazaarutils.utils.codecs.annotations.UseDefault",
                        """
                        package com.github.mkram17.bazaarutils.utils.codecs.annotations;
                        import java.lang.annotation.*;
                        @Retention(RetentionPolicy.SOURCE) @Target({ElementType.RECORD_COMPONENT, ElementType.FIELD, ElementType.PARAMETER})
                        public @interface UseDefault {}
                        """)
        );
    }
}
