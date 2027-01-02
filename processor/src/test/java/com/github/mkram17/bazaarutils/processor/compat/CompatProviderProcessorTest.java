package com.github.mkram17.bazaarutils.processor.compat;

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
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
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

@Tag("unit")
@DisplayName("CompatProviderProcessor")
class CompatProviderProcessorTest {
    private static final JavaFileObject MY_COMPAT = JavaFileObjects.forSourceString(
            "test.MyCompat", "package test; public interface MyCompat {}");

    @Nested
    @DisplayName("Code generation & multi-round merging")
    class CodeGenerationAndMultiRound {
        @Test
        void emitsCompatEntryWithHolderAndServiceFile() throws IOException {
            Compilation compilation = compile(
                    MY_COMPAT,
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
            String entrySource = ProcessorTestStubs.generatedSource(compilation, "test.GoodCompatEntry");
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

            List<JavaFileObject> sources = new ArrayList<>(ProcessorTestStubs.compatStubs());
            sources.add(MY_COMPAT);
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
    }

    @Nested
    @DisplayName("Validation errors")
    class ValidationErrors {
        @ParameterizedTest(name = "{0}")
        @MethodSource("errorCases")
        void rejectsInvalidCompatProviderDeclarations(ErrorCase errorCase) {
            Compilation compilation = compile(errorCase.sources());
            assertThat(compilation).failed();
            assertThat(compilation).hadErrorContaining(errorCase.expectedError());
        }

        static Stream<ErrorCase> errorCases() {
            return Stream.of(
                    new ErrorCase(
                            "invalid version predicate",
                            "Invalid @CompatProvider versionRange",
                            MY_COMPAT,
                            JavaFileObjects.forSourceString(
                                    "test.BadCompat",
                                    """
                                    package test;
                                    import com.github.mkram17.bazaarutils.core.compat.CompatProvider;
                                    @CompatProvider(modId = "example", versionRange = ">>>not-a-version", service = MyCompat.class)
                                    public final class BadCompat implements MyCompat {}
                                    """)),
                    new ErrorCase(
                            "non-static nested provider",
                            "Nested @CompatProvider class must be static",
                            MY_COMPAT,
                            JavaFileObjects.forSourceString(
                                    "test.Outer",
                                    """
                                    package test;
                                    import com.github.mkram17.bazaarutils.core.compat.CompatProvider;
                                    public final class Outer {
                                        @CompatProvider(modId = "example", service = MyCompat.class)
                                        public final class Inner implements MyCompat {}
                                    }
                                    """)),
                    new ErrorCase(
                            "primitive service type",
                            "@CompatProvider service must be a public class or interface",
                            JavaFileObjects.forSourceString(
                                    "test.BadService",
                                    """
                                    package test;
                                    import com.github.mkram17.bazaarutils.core.compat.CompatProvider;
                                    @CompatProvider(modId = "example", service = int.class)
                                    public final class BadService {}
                                    """)),
                    new ErrorCase(
                            "generic provider class",
                            "cannot declare type parameters",
                            MY_COMPAT,
                            JavaFileObjects.forSourceString(
                                    "test.GenericCompat",
                                    """
                                    package test;
                                    import com.github.mkram17.bazaarutils.core.compat.CompatProvider;
                                    @CompatProvider(modId = "example", service = MyCompat.class)
                                    public final class GenericCompat<T> implements MyCompat {}
                                    """)),
                    new ErrorCase(
                            "generic service interface",
                            "cannot declare type parameters",
                            JavaFileObjects.forSourceString("test.GenericService", "package test; public interface GenericService<T> {}"),
                            JavaFileObjects.forSourceString(
                                    "test.ImplCompat",
                                    """
                                    package test;
                                    import com.github.mkram17.bazaarutils.core.compat.CompatProvider;
                                    @CompatProvider(modId = "example", service = GenericService.class)
                                    public final class ImplCompat implements GenericService<String> {}
                                    """)),
                    new ErrorCase(
                            "constructor with checked exception",
                            "cannot declare checked exceptions",
                            MY_COMPAT,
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
                                    """)),
                    new ErrorCase(
                            "blank modId",
                            "@CompatProvider modId must not be blank",
                            MY_COMPAT,
                            JavaFileObjects.forSourceString(
                                    "test.BlankModId",
                                    """
                                    package test;
                                    import com.github.mkram17.bazaarutils.core.compat.CompatProvider;
                                    @CompatProvider(modId = "   ", service = MyCompat.class)
                                    public final class BlankModId implements MyCompat {}
                                    """)),
                    new ErrorCase(
                            "non-public service interface",
                            "must be public",
                            JavaFileObjects.forSourceString("test.HiddenCompat", "package test; interface HiddenCompat {}"),
                            JavaFileObjects.forSourceString(
                                    "test.UsesHidden",
                                    """
                                    package test;
                                    import com.github.mkram17.bazaarutils.core.compat.CompatProvider;
                                    @CompatProvider(modId = "example", service = HiddenCompat.class)
                                    public final class UsesHidden implements HiddenCompat {}
                                    """)),
                    new ErrorCase(
                            "does not implement service",
                            "does not implement service test.MyCompat",
                            MY_COMPAT,
                            JavaFileObjects.forSourceString(
                                    "test.WrongImpl",
                                    """
                                    package test;
                                    import com.github.mkram17.bazaarutils.core.compat.CompatProvider;
                                    @CompatProvider(modId = "example", service = MyCompat.class)
                                    public final class WrongImpl {}
                                    """)),
                    new ErrorCase(
                            "missing public no-arg constructor",
                            "must have a public no-arg constructor",
                            MY_COMPAT,
                            JavaFileObjects.forSourceString(
                                    "test.ArgOnlyCompat",
                                    """
                                    package test;
                                    import com.github.mkram17.bazaarutils.core.compat.CompatProvider;
                                    @CompatProvider(modId = "example", service = MyCompat.class)
                                    public final class ArgOnlyCompat implements MyCompat {
                                        public ArgOnlyCompat(String arg) {}
                                    }
                                    """))
            );
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private static Compilation compile(JavaFileObject... extra) {
        return ProcessorTestStubs.compileWith(
                new CompatProviderProcessor(),
                ProcessorTestStubs.compatStubs(),
                extra);
    }

    record ErrorCase(String name, String expectedError, JavaFileObject... sources) {
        @Override
        public String toString() {
            return name;
        }
    }
}
