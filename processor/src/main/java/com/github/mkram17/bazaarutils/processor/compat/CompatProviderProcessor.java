package com.github.mkram17.bazaarutils.processor.compat;

import com.github.mkram17.bazaarutils.processor.common.AptUtils;

import net.fabricmc.loader.api.VersionParsingException;
import net.fabricmc.loader.api.metadata.version.VersionPredicate;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.Filer;
import javax.annotation.processing.Messager;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.annotation.processing.SupportedSourceVersion;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import javax.tools.Diagnostic;
import javax.tools.FileObject;
import javax.tools.JavaFileObject;
import javax.tools.StandardLocation;

/**
 * Validates {@code @CompatProvider} declarations (including compile-time {@link VersionPredicate}
 * parsing) and emits per-provider {@code CompatEntry} classes across rounds, writing the merged
 * {@code META-INF/services/com.github.mkram17.bazaarutils.core.compat.CompatEntry} manifest on the final round.
 */
@NullMarked
@SupportedSourceVersion(SourceVersion.RELEASE_25)
public final class CompatProviderProcessor extends AbstractProcessor {
    private static final String COMPAT_ANNOTATION = "com.github.mkram17.bazaarutils.core.compat.CompatProvider";
    private static final String COMPAT_ENTRY_INTERFACE = "com.github.mkram17.bazaarutils.core.compat.CompatEntry";
    private static final String COMPAT_FACTORY_INTERFACE = "com.github.mkram17.bazaarutils.core.compat.CompatFactory";
    private static final String COMPAT_PREDICATES_CLASS = "com.github.mkram17.bazaarutils.core.compat.CompatVersionPredicates";
    private static final String COMPAT_SERVICE_FILE = "META-INF/services/" + COMPAT_ENTRY_INTERFACE;

    @SuppressWarnings("NotNullFieldNotInitialized")
    private Elements elements;
    @SuppressWarnings("NotNullFieldNotInitialized")
    private Types types;
    @SuppressWarnings("NotNullFieldNotInitialized")
    private Filer filer;
    @SuppressWarnings("NotNullFieldNotInitialized")
    private Messager messager;
    private final Set<String> generatedEntryFqcns = new TreeSet<>();
    private final List<Element> originatingElements = new ArrayList<>();
    private boolean hasErrors;

    @Override
    public synchronized void init(ProcessingEnvironment processingEnv) {
        super.init(processingEnv);
        this.elements = processingEnv.getElementUtils();
        this.types = processingEnv.getTypeUtils();
        this.filer = processingEnv.getFiler();
        this.messager = processingEnv.getMessager();
    }

    @Override
    public Set<String> getSupportedAnnotationTypes() {
        return Set.of(COMPAT_ANNOTATION);
    }

    @Override
    public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {
        if (roundEnv.processingOver()) {
            emitServiceFileIfReady();
            return false;
        }

        TypeElement compatAnnType = elements.getTypeElement(COMPAT_ANNOTATION);
        if (compatAnnType == null) {
            return false;
        }

        Set<? extends Element> annotatedCompat = roundEnv.getElementsAnnotatedWith(compatAnnType);
        if (annotatedCompat.isEmpty()) {
            return false;
        }

        processCompatProviders(annotatedCompat);

        return false;
    }

    private void processCompatProviders(Set<? extends Element> annotatedElements) {
        boolean hasJSpecifyNullMarked = elements.getTypeElement(AptUtils.JSPECIFY_NULL_MARKED) != null;

        for (Element rawElement : annotatedElements) {
            if (!(rawElement instanceof TypeElement typeElement)) {
                messager.printMessage(Diagnostic.Kind.ERROR, "@CompatProvider can only annotate classes", rawElement);
                hasErrors = true;
                continue;
            }

            String entryFqcn = processSingleCompatProvider(typeElement, hasJSpecifyNullMarked);
            if (entryFqcn == null) {
                hasErrors = true;
                continue;
            }

            generatedEntryFqcns.add(entryFqcn);
            originatingElements.add(typeElement);
        }
    }

    private void emitServiceFileIfReady() {
        if (hasErrors || generatedEntryFqcns.isEmpty()) {
            return;
        }

        try {
            FileObject serviceFile = filer.createResource(
                    StandardLocation.CLASS_OUTPUT,
                    "",
                    COMPAT_SERVICE_FILE,
                    originatingElements.toArray(Element[]::new));
            try (Writer writer = serviceFile.openWriter()) {
                for (String entryFqcn : generatedEntryFqcns) {
                    writer.write(entryFqcn);
                    writer.write('\n');
                }
            }
        } catch (IOException exception) {
            messager.printMessage(
                    Diagnostic.Kind.ERROR,
                    "Failed to write " + COMPAT_SERVICE_FILE + ": " + exception.getMessage());
        }
    }

    private @Nullable String processSingleCompatProvider(TypeElement typeElement, boolean hasJSpecifyNullMarked) {
        if (typeElement.getKind() != ElementKind.CLASS || typeElement.getModifiers().contains(Modifier.ABSTRACT)) {
            messager.printMessage(Diagnostic.Kind.ERROR, "@CompatProvider requires a concrete class", typeElement);

            return null;
        }

        if (!typeElement.getTypeParameters().isEmpty()) {
            messager.printMessage(
                    Diagnostic.Kind.ERROR,
                    "@CompatProvider class " + typeElement.getQualifiedName() + " cannot declare type parameters",
                    typeElement);

            return null;
        }

        if (typeElement.getEnclosingElement().getKind() != ElementKind.PACKAGE
                && !typeElement.getModifiers().contains(Modifier.STATIC)) {
            messager.printMessage(Diagnostic.Kind.ERROR, "Nested @CompatProvider class must be static", typeElement);

            return null;
        }

        if (!AptUtils.isPublicChain(typeElement)) {
            messager.printMessage(Diagnostic.Kind.ERROR, "@CompatProvider class must be public", typeElement);
            return null;
        }

        ExecutableElement noArgCtor = ElementFilter.constructorsIn(typeElement.getEnclosedElements()).stream()
                .filter(ctor -> ctor.getModifiers().contains(Modifier.PUBLIC) && ctor.getParameters().isEmpty())
                .findFirst()
                .orElse(null);
        if (noArgCtor == null) {
            messager.printMessage(
                    Diagnostic.Kind.ERROR,
                    "@CompatProvider class " + typeElement.getQualifiedName() + " must have a public no-arg constructor",
                    typeElement);

            return null;
        }

        if (AptUtils.hasCheckedThrows(noArgCtor, elements, types)) {
            messager.printMessage(
                    Diagnostic.Kind.ERROR,
                    "@CompatProvider constructor on " + typeElement.getQualifiedName() + " cannot declare checked exceptions",
                    noArgCtor);

            return null;
        }

        AnnotationMirror mirror = AptUtils.findAnnotation(typeElement, COMPAT_ANNOTATION);
        String modId = AptUtils.getStringAttr(typeElement, COMPAT_ANNOTATION, "modId", "", elements);
        String versionRange = AptUtils.getStringAttr(typeElement, COMPAT_ANNOTATION, "versionRange", "*", elements);
        int priority = AptUtils.getAttrValue(mirror, "priority", 0, elements) instanceof Integer value ? value : 0;
        TypeMirror serviceType = AptUtils.getAttrValue(mirror, "service", null, elements) instanceof TypeMirror value ? value : null;

        if (modId.isBlank()) {
            messager.printMessage(Diagnostic.Kind.ERROR, "@CompatProvider modId must not be blank", typeElement);
            return null;
        }

        if (serviceType == null || !(types.asElement(serviceType) instanceof TypeElement serviceElement)) {
            messager.printMessage(
                    Diagnostic.Kind.ERROR,
                    "@CompatProvider service must be a public class or interface",
                    typeElement);

            return null;
        }

        if (!AptUtils.isPublicChain(serviceElement)) {
            messager.printMessage(
                    Diagnostic.Kind.ERROR,
                    "@CompatProvider service " + serviceElement.getQualifiedName() + " must be public",
                    typeElement);

            return null;
        }

        if (!serviceElement.getTypeParameters().isEmpty()) {
            messager.printMessage(
                    Diagnostic.Kind.ERROR,
                    "@CompatProvider service " + serviceElement.getQualifiedName() + " cannot declare type parameters",
                    typeElement);

            return null;
        }

        try {
            VersionPredicate.parse(versionRange);
        } catch (VersionParsingException exception) {
            messager.printMessage(
                    Diagnostic.Kind.ERROR,
                    "Invalid @CompatProvider versionRange '" + versionRange + "': " + exception.getMessage(),
                    typeElement);

            return null;
        }

        if (!types.isAssignable(types.erasure(typeElement.asType()), types.erasure(serviceType))) {
            messager.printMessage(
                    Diagnostic.Kind.ERROR,
                    "@CompatProvider class " + typeElement.getQualifiedName()
                            + " does not implement service " + serviceElement.getQualifiedName(),
                    typeElement);

            return null;
        }

        String pkgName = AptUtils.packageNameOf(typeElement, elements);
        String binaryName = elements.getBinaryName(typeElement).toString();
        String relativeName = pkgName.isEmpty() ? binaryName : binaryName.substring(pkgName.length() + 1);
        String entrySimpleName = relativeName.replace('$', '_') + "Entry";
        String entryFqcn = pkgName.isEmpty() ? entrySimpleName : pkgName + "." + entrySimpleName;
        String implFqcn = typeElement.getQualifiedName().toString();
        String serviceFqcn = serviceElement.getQualifiedName().toString();

        StringBuilder source = new StringBuilder();
        if (!pkgName.isEmpty()) {
            source.append("package ").append(pkgName).append(";\n\n");
        }

        source.append("import ").append(COMPAT_ENTRY_INTERFACE).append(";\n");
        source.append("import ").append(COMPAT_FACTORY_INTERFACE).append(";\n");
        source.append("import ").append(COMPAT_PREDICATES_CLASS).append(";\n");
        source.append("import net.fabricmc.loader.api.metadata.version.VersionPredicate;\n");
        if (hasJSpecifyNullMarked) {
            source.append("import ").append(AptUtils.JSPECIFY_NULL_MARKED).append(";\n");
        }

        source.append("\n/** Generated by CompatProviderProcessor — do not edit manually. */\n");
        if (hasJSpecifyNullMarked) {
            source.append("@NullMarked\n");
        }

        source.append("public final class ").append(entrySimpleName)
                .append(" implements CompatEntry<").append(serviceFqcn).append("> {\n");
        source.append("    private static final VersionPredicate VERSION_RANGE = CompatVersionPredicates.parse(\"")
                .append(AptUtils.escapeJava(versionRange)).append("\");\n\n");

        source.append("    @Override\n");
        source.append("    public String modId() {\n");
        source.append("        return \"").append(AptUtils.escapeJava(modId)).append("\";\n");
        source.append("    }\n\n");

        source.append("    @Override\n");
        source.append("    public VersionPredicate versionRange() {\n");
        source.append("        return VERSION_RANGE;\n");
        source.append("    }\n\n");

        source.append("    @Override\n");
        source.append("    public int priority() {\n");
        source.append("        return ").append(priority).append(";\n");
        source.append("    }\n\n");

        source.append("    @Override\n");
        source.append("    public String implementationName() {\n");
        source.append("        return \"").append(AptUtils.escapeJava(implFqcn)).append("\";\n");
        source.append("    }\n\n");

        source.append("    @Override\n");
        source.append("    public Class<").append(serviceFqcn).append("> type() {\n");
        source.append("        return ").append(serviceFqcn).append(".class;\n");
        source.append("    }\n\n");

        source.append("    @Override\n");
        source.append("    public CompatFactory<").append(serviceFqcn).append("> factory() {\n");
        source.append("        return Holder.INSTANCE;\n");
        source.append("    }\n\n");

        source.append("    private static final class Holder implements CompatFactory<").append(serviceFqcn).append("> {\n");
        source.append("        private static final Holder INSTANCE = new Holder();\n\n");
        source.append("        @Override\n");
        source.append("        public ").append(serviceFqcn).append(" create() {\n");
        source.append("            return new ").append(implFqcn).append("();\n");
        source.append("        }\n");
        source.append("    }\n");
        source.append("}\n");

        try {
            JavaFileObject file = filer.createSourceFile(entryFqcn, typeElement);
            try (Writer writer = file.openWriter()) {
                writer.write(source.toString());
            }

            return entryFqcn;
        } catch (IOException exception) {
            messager.printMessage(
                    Diagnostic.Kind.ERROR,
                    "Failed to write " + entryFqcn + ": " + exception.getMessage(),
                    typeElement);

            return null;
        }
    }
}
