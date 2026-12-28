package com.github.mkram17.bazaarutils.processor.compat;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.JavaFileObjects;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.RoundEnvironment;
import javax.annotation.processing.SupportedAnnotationTypes;
import javax.annotation.processing.SupportedSourceVersion;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.TypeElement;
import javax.tools.JavaFileObject;
import javax.tools.StandardLocation;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CompatProviderProcessorTest {
    @Test
    void rejectsInvalidCompatVersionPredicate() {
        Compilation compilation = compile(
                JavaFileObjects.forSourceString(
                        "test.MyCompat",
                        "package test; public interface MyCompat {}"),
                JavaFileObjects.forSourceString(
                        "test.BadCompat",
                        """
                        package test;
                        import com.github.mkram17.bazaarutils.core.compat.CompatProvider;
                        @CompatProvider(modId = "example", versionRange = ">>>not-a-version", service = MyCompat.class)
                        public final class BadCompat implements MyCompat {}
                        """)
        );

        assertThat(compilation).failed();
        assertThat(compilation).hadErrorContaining("Invalid @CompatProvider versionRange");
    }

    @Test
    void rejectsNonStaticNestedCompatProvider() {
        Compilation compilation = compile(
                JavaFileObjects.forSourceString(
                        "test.MyCompat",
                        "package test; public interface MyCompat {}"),
                JavaFileObjects.forSourceString(
                        "test.Outer",
                        """
                        package test;
                        import com.github.mkram17.bazaarutils.core.compat.CompatProvider;
                        public final class Outer {
                            @CompatProvider(modId = "example", service = MyCompat.class)
                            public final class Inner implements MyCompat {}
                        }
                        """)
        );

        assertThat(compilation).failed();
        assertThat(compilation).hadErrorContaining("Nested @CompatProvider class must be static");
    }

    @Test
    void rejectsPrimitiveServiceType() {
        Compilation compilation = compile(
                JavaFileObjects.forSourceString(
                        "test.BadService",
                        """
                        package test;
                        import com.github.mkram17.bazaarutils.core.compat.CompatProvider;
                        @CompatProvider(modId = "example", service = int.class)
                        public final class BadService {}
                        """)
        );

        assertThat(compilation).failed();
        assertThat(compilation).hadErrorContaining("@CompatProvider service must be a public class or interface");
    }

    @Test
    void emitsCompatEntryWithHolderAndServiceFile() throws IOException {
        Compilation compilation = compile(
                JavaFileObjects.forSourceString(
                        "test.MyCompat",
                        "package test; public interface MyCompat {}"),
                JavaFileObjects.forSourceString(
                        "test.GoodCompat",
                        """
                        package test;
                        import com.github.mkram17.bazaarutils.core.compat.CompatProvider;
                        @CompatProvider(modId = "skyblocker", versionRange = ">=6.0.0", service = MyCompat.class)
                        public final class GoodCompat implements MyCompat {}
                        """)
        );

        assertThat(compilation).succeeded();
        String entrySource = compilation
                .generatedSourceFile("test.GoodCompatEntry")
                .orElseThrow()
                .getCharContent(false)
                .toString();
        assertTrue(entrySource.contains("private static final class Holder implements CompatFactory<test.MyCompat>"));
        assertTrue(entrySource.contains("CompatVersionPredicates.parse(\">=6.0.0\")"));

        String services = compilation
                .generatedFile(StandardLocation.CLASS_OUTPUT, "META-INF/services/com.github.mkram17.bazaarutils.core.compat.CompatEntry")
                .orElseThrow()
                .getCharContent(false)
                .toString();
        assertTrue(services.contains("test.GoodCompatEntry"));
    }

    @Test
    void rejectsGenericCompatProviderAndServiceAndCheckedConstructor() {
        assertThat(compile(
                JavaFileObjects.forSourceString("test.MyCompat", "package test; public interface MyCompat {}"),
                JavaFileObjects.forSourceString(
                        "test.GenericCompat",
                        """
                        package test;
                        import com.github.mkram17.bazaarutils.core.compat.CompatProvider;
                        @CompatProvider(modId = "example", service = MyCompat.class)
                        public final class GenericCompat<T> implements MyCompat {}
                        """)))
                .hadErrorContaining("cannot declare type parameters");

        assertThat(compile(
                JavaFileObjects.forSourceString("test.GenericService", "package test; public interface GenericService<T> {}"),
                JavaFileObjects.forSourceString(
                        "test.ImplCompat",
                        """
                        package test;
                        import com.github.mkram17.bazaarutils.core.compat.CompatProvider;
                        @CompatProvider(modId = "example", service = GenericService.class)
                        public final class ImplCompat implements GenericService<String> {}
                        """)))
                .hadErrorContaining("cannot declare type parameters");

        assertThat(compile(
                JavaFileObjects.forSourceString("test.MyCompat", "package test; public interface MyCompat {}"),
                JavaFileObjects.forSourceString(
                        "test.ThrowingCompat",
                        """
                        package test;
                        import com.github.mkram17.bazaarutils.core.compat.CompatProvider;
                        import java.io.IOException;
                        @CompatProvider(modId = "example", service = MyCompat.class)
                        public final class ThrowingCompat implements MyCompat {
                            public ThrowingCompat() throws IOException {}
                        }
                        """)))
                .hadErrorContaining("cannot declare checked exceptions");
    }

    @Test
    void mergesCompatProvidersAcrossMultipleProcessingRounds() throws IOException {
        @SupportedAnnotationTypes("*")
        @SupportedSourceVersion(SourceVersion.RELEASE_25)
        class RoundOneGenerator extends AbstractProcessor {
            private boolean generated;

            @Override
            public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {
                if (generated || roundEnv.processingOver()) {
                    return false;
                }

                generated = true;
                try {
                    JavaFileObject file = processingEnv.getFiler().createSourceFile("test.GeneratedCompat");
                    try (Writer writer = file.openWriter()) {
                        writer.write("""
                                package test;
                                import com.github.mkram17.bazaarutils.core.compat.CompatProvider;
                                @CompatProvider(modId = "other", service = MyCompat.class)
                                public final class GeneratedCompat implements MyCompat {}
                                """);
                    }
                } catch (IOException exception) {
                    throw new RuntimeException(exception);
                }

                return false;
            }
        }

        List<JavaFileObject> sources = new ArrayList<>(coreStubs());
        sources.add(JavaFileObjects.forSourceString("test.MyCompat", "package test; public interface MyCompat {}"));
        sources.add(JavaFileObjects.forSourceString(
                "test.RoundOneCompat",
                """
                package test;
                import com.github.mkram17.bazaarutils.core.compat.CompatProvider;
                @CompatProvider(modId = "skyblocker", service = MyCompat.class)
                public final class RoundOneCompat implements MyCompat {}
                """));

        Compilation compilation = javac()
                .withProcessors(new RoundOneGenerator(), new CompatProviderProcessor())
                .compile(sources);

        assertThat(compilation).succeeded();
        String services = compilation
                .generatedFile(StandardLocation.CLASS_OUTPUT, "META-INF/services/com.github.mkram17.bazaarutils.core.compat.CompatEntry")
                .orElseThrow()
                .getCharContent(false)
                .toString();
        assertTrue(services.contains("test.GeneratedCompatEntry"));
        assertTrue(services.contains("test.RoundOneCompatEntry"));
    }

    @Test
    void rejectsBlankModIdNonPublicServiceUnimplementedServiceAndMissingNoArgCtor() {
        assertThat(compile(
                JavaFileObjects.forSourceString("test.MyCompat", "package test; public interface MyCompat {}"),
                JavaFileObjects.forSourceString(
                        "test.BlankModId",
                        """
                        package test;
                        import com.github.mkram17.bazaarutils.core.compat.CompatProvider;
                        @CompatProvider(modId = "   ", service = MyCompat.class)
                        public final class BlankModId implements MyCompat {}
                        """)))
                .hadErrorContaining("@CompatProvider modId must not be blank");

        assertThat(compile(
                JavaFileObjects.forSourceString("test.HiddenCompat", "package test; interface HiddenCompat {}"),
                JavaFileObjects.forSourceString(
                        "test.UsesHidden",
                        """
                        package test;
                        import com.github.mkram17.bazaarutils.core.compat.CompatProvider;
                        @CompatProvider(modId = "example", service = HiddenCompat.class)
                        public final class UsesHidden implements HiddenCompat {}
                        """)))
                .hadErrorContaining("must be public");

        assertThat(compile(
                JavaFileObjects.forSourceString("test.MyCompat", "package test; public interface MyCompat {}"),
                JavaFileObjects.forSourceString(
                        "test.WrongImpl",
                        """
                        package test;
                        import com.github.mkram17.bazaarutils.core.compat.CompatProvider;
                        @CompatProvider(modId = "example", service = MyCompat.class)
                        public final class WrongImpl {}
                        """)))
                .hadErrorContaining("does not implement service test.MyCompat");

        assertThat(compile(
                JavaFileObjects.forSourceString("test.MyCompat", "package test; public interface MyCompat {}"),
                JavaFileObjects.forSourceString(
                        "test.ArgOnlyCompat",
                        """
                        package test;
                        import com.github.mkram17.bazaarutils.core.compat.CompatProvider;
                        @CompatProvider(modId = "example", service = MyCompat.class)
                        public final class ArgOnlyCompat implements MyCompat {
                            public ArgOnlyCompat(String arg) {}
                        }
                        """)))
                .hadErrorContaining("must have a public no-arg constructor");
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private static List<JavaFileObject> coreStubs() {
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

    private static Compilation compile(JavaFileObject... extra) {
        var sources = new ArrayList<>(coreStubs());
        sources.addAll(List.of(extra));
        return javac()
                .withProcessors(new CompatProviderProcessor())
                .compile(sources);
    }
}
