package com.github.mkram17.bazaarutils.processor.common;

import com.google.common.collect.HashMultimap;
import com.google.common.collect.Multimap;
import org.jspecify.annotations.NullMarked;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import javax.lang.model.element.Element;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.TypeVariable;
import javax.lang.model.type.WildcardType;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;

/**
 * Two-pass Java import manager and type renderer scoped to a single generated source file.
 *
 * <p>Pass 1 registers every referenced type, element, or top-level FQCN, and optionally reserves
 * simple names declared locally inside the emitted file (such as nested companion classes). After
 * {@link #freeze()}, Pass 2 renders types using imported top-level names (so nested types render as
 * {@code Outer.Inner}) and fails fast if an unregistered type is rendered. Any top-level simple
 * name claimed by two or more distinct FQCNs — or shadowed by a reserved local simple name — falls
 * back to full qualification for all sides.
 */
@NullMarked
public final class JavaImportScope {
    private static final String JAVA_LANG_PACKAGE = "java.lang";
    private static final String JAVA_LANG_OBJECT = "java.lang.Object";

    private final String targetPackage;
    private final Elements elements;
    private final Types types;

    private final Set<String> registeredTopLevelFqcns = new LinkedHashSet<>();
    private final Set<String> reservedLocalSimpleNames = new HashSet<>();
    private final Set<String> explicitImports = new TreeSet<>();
    private final Set<String> shortRenderableFqcns = new HashSet<>();
    private boolean frozen;

    public JavaImportScope(String targetPackage, Elements elements, Types types) {
        this.targetPackage = targetPackage;
        this.elements = elements;
        this.types = types;
    }

    // ── Pass 1: Registration ──────────────────────────────────────────────────

    public void reserveLocalSimpleName(String simpleName) {
        requireUnfrozen();
        reservedLocalSimpleNames.add(simpleName);
    }

    public void registerFqcn(String topLevelFqcn) {
        requireUnfrozen();
        registeredTopLevelFqcns.add(topLevelFqcn);
    }

    public void registerTypeElement(TypeElement element) {
        requireUnfrozen();
        TypeElement topLevel = topLevelOf(element);
        registeredTopLevelFqcns.add(topLevel.getQualifiedName().toString());
    }

    public void registerType(TypeMirror type) {
        requireUnfrozen();
        registerType(type, new HashSet<>());
    }

    private void registerType(TypeMirror type, Set<String> activeTypeVars) {
        switch (type) {
            case DeclaredType declared -> {
                if (declared.asElement() instanceof TypeElement typeElement) {
                    registerTypeElement(typeElement);
                }

                for (TypeMirror arg : declared.getTypeArguments()) {
                    registerType(arg, activeTypeVars);
                }
            }
            case ArrayType array -> registerType(array.getComponentType(), activeTypeVars);
            case WildcardType wildcard -> {
                if (wildcard.getExtendsBound() != null) {
                    registerType(wildcard.getExtendsBound(), activeTypeVars);
                }

                if (wildcard.getSuperBound() != null) {
                    registerType(wildcard.getSuperBound(), activeTypeVars);
                }
            }
            case TypeVariable typeVar -> {
                String varKey = typeVar.asElement().toString();
                if (!activeTypeVars.add(varKey)) {
                    registerType(types.erasure(typeVar.getUpperBound()), activeTypeVars);
                    return;
                }

                try {
                    registerType(typeVar.getUpperBound(), activeTypeVars);
                } finally {
                    activeTypeVars.remove(varKey);
                }
            }
            default -> {
                // Primitives, void, error, and null types require no imports.
            }
        }
    }

    public void freeze() {
        requireUnfrozen();

        Multimap<String, String> bySimpleName = HashMultimap.create();
        for (String fqcn : registeredTopLevelFqcns) {
            bySimpleName.put(simpleNameOf(fqcn), fqcn);
        }

        for (var entry : bySimpleName.asMap().entrySet()) {
            String simpleName = entry.getKey();
            Collection<String> fqcns = entry.getValue();
            if (fqcns.size() >= 2 || reservedLocalSimpleNames.contains(simpleName)) {
                // Colliding or locally shadowed simple name: keep every side fully qualified.
                continue;
            }

            String fqcn = fqcns.iterator().next();
            String pkg = packageOf(fqcn);
            if (pkg.isEmpty()) {
                if (targetPackage.isEmpty()) {
                    shortRenderableFqcns.add(fqcn);
                }

                continue;
            }

            if (pkg.equals(JAVA_LANG_PACKAGE) || pkg.equals(targetPackage)) {
                shortRenderableFqcns.add(fqcn);
                continue;
            }

            explicitImports.add(fqcn);
            shortRenderableFqcns.add(fqcn);
        }

        frozen = true;
    }

    // ── Pass 2: Rendering ─────────────────────────────────────────────────────

    public String renderFqcn(String topLevelFqcn) {
        requireFrozen();
        if (!registeredTopLevelFqcns.contains(topLevelFqcn)) {
            throw new IllegalStateException("Unregistered type rendered after freeze: " + topLevelFqcn);
        }

        return shortRenderableFqcns.contains(topLevelFqcn) ? simpleNameOf(topLevelFqcn) : topLevelFqcn;
    }

    public String renderTypeElement(TypeElement element) {
        requireFrozen();
        List<TypeElement> chain = enclosingChain(element);
        TypeElement topLevel = chain.getFirst();
        String topLevelFqcn = topLevel.getQualifiedName().toString();
        if (!registeredTopLevelFqcns.contains(topLevelFqcn)) {
            throw new IllegalStateException("Unregistered type rendered after freeze: " + topLevelFqcn);
        }

        if (!shortRenderableFqcns.contains(topLevelFqcn)) {
            return element.getQualifiedName().toString();
        }

        if (chain.size() == 1) {
            return topLevel.getSimpleName().toString();
        }

        StringBuilder out = new StringBuilder();
        for (int index = 0; index < chain.size(); index++) {
            if (index > 0) {
                out.append('.');
            }

            out.append(chain.get(index).getSimpleName());
        }

        return out.toString();
    }

    public String renderType(TypeMirror type) {
        requireFrozen();
        return renderType(type, new HashSet<>());
    }

    private String renderType(TypeMirror type, Set<String> activeTypeVars) {
        return switch (type) {
            case DeclaredType declared -> {
                if (!(declared.asElement() instanceof TypeElement typeElement)) {
                    yield renderErasedType(type);
                }

                String base = renderTypeElement(typeElement);
                List<? extends TypeMirror> args = declared.getTypeArguments();
                if (args.isEmpty()) {
                    yield base;
                }

                StringBuilder out = new StringBuilder(base).append('<');
                for (int index = 0; index < args.size(); index++) {
                    if (index > 0) {
                        out.append(", ");
                    }

                    out.append(renderType(args.get(index), activeTypeVars));
                }

                yield out.append('>').toString();
            }
            case ArrayType array -> renderType(array.getComponentType(), activeTypeVars) + "[]";
            case WildcardType wildcard -> {
                if (wildcard.getExtendsBound() != null) {
                    yield "? extends " + renderType(wildcard.getExtendsBound(), activeTypeVars);
                }

                if (wildcard.getSuperBound() != null) {
                    yield "? super " + renderType(wildcard.getSuperBound(), activeTypeVars);
                }

                yield "?";
            }
            case TypeVariable typeVar -> {
                String varKey = typeVar.asElement().toString();
                if (!activeTypeVars.add(varKey)) {
                    yield renderErasedType(typeVar.getUpperBound());
                }

                try {
                    yield renderType(typeVar.getUpperBound(), activeTypeVars);
                } finally {
                    activeTypeVars.remove(varKey);
                }
            }
            default -> {
                if (type.getKind().isPrimitive()) {
                    yield type.getKind().name().toLowerCase(Locale.ROOT);
                }

                yield renderErasedType(type);
            }
        };
    }

    public String renderErasedType(TypeMirror type) {
        requireFrozen();
        TypeMirror erased = types.erasure(type);
        if (erased instanceof DeclaredType declared && declared.asElement() instanceof TypeElement typeElement) {
            return renderTypeElement(typeElement);
        }

        if (erased instanceof ArrayType array) {
            return renderErasedType(array.getComponentType()) + "[]";
        }

        if (erased.getKind().isPrimitive()) {
            return erased.getKind().name().toLowerCase(Locale.ROOT);
        }

        return renderFqcn(JAVA_LANG_OBJECT);
    }

    /**
     * Renders {@code type} with a JLS §9.7.4 {@code TYPE_USE} annotation placed immediately before
     * the innermost simple type name (or array brackets), avoiding illegal scoping annotations such
     * as {@code @Nullable Outer.Inner} or {@code @Nullable pkg.Dup}.
     */
    public String renderNullableType(TypeMirror type, String nullableAnnFqcn) {
        requireFrozen();
        String ann = "@" + renderFqcn(nullableAnnFqcn);

        return renderNullableType(type, ann, new HashSet<>());
    }

    private String renderNullableType(TypeMirror type, String ann, Set<String> activeTypeVars) {
        return switch (type) {
            case DeclaredType declared -> {
                if (!(declared.asElement() instanceof TypeElement typeElement)) {
                    yield annotateQualifiedName(renderErasedType(type), ann);
                }

                String base = annotateQualifiedName(renderTypeElement(typeElement), ann);
                List<? extends TypeMirror> args = declared.getTypeArguments();
                if (args.isEmpty()) {
                    yield base;
                }

                StringBuilder out = new StringBuilder(base).append('<');
                for (int index = 0; index < args.size(); index++) {
                    if (index > 0) {
                        out.append(", ");
                    }

                    out.append(renderType(args.get(index), activeTypeVars));
                }

                yield out.append('>').toString();
            }
            case ArrayType array -> {
                int dims = 0;
                TypeMirror component = array;
                while (component instanceof ArrayType nested) {
                    dims++;
                    component = nested.getComponentType();
                }

                yield renderType(component, activeTypeVars) + " " + ann + "[]" + "[]".repeat(dims - 1);
            }
            case TypeVariable typeVar -> {
                String varKey = typeVar.asElement().toString();
                if (!activeTypeVars.add(varKey)) {
                    yield annotateQualifiedName(renderErasedType(typeVar.getUpperBound()), ann);
                }

                try {
                    yield renderNullableType(typeVar.getUpperBound(), ann, activeTypeVars);
                } finally {
                    activeTypeVars.remove(varKey);
                }
            }
            default -> ann + " " + renderType(type, activeTypeVars);
        };
    }

    public String emitImports() {
        requireFrozen();
        if (explicitImports.isEmpty()) {
            return "";
        }

        List<String> nonJava = new ArrayList<>();
        List<String> javaImports = new ArrayList<>();
        for (String fqcn : explicitImports) {
            if (fqcn.startsWith("java.")) {
                javaImports.add(fqcn);
            } else {
                nonJava.add(fqcn);
            }
        }

        StringBuilder out = new StringBuilder();
        for (String fqcn : nonJava) {
            out.append("import ").append(fqcn).append(";\n");
        }

        if (!nonJava.isEmpty() && !javaImports.isEmpty()) {
            out.append('\n');
        }

        for (String fqcn : javaImports) {
            out.append("import ").append(fqcn).append(";\n");
        }

        return out.toString();
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private void requireUnfrozen() {
        if (frozen) {
            throw new IllegalStateException("JavaImportScope is already frozen; cannot register additional types");
        }
    }

    private void requireFrozen() {
        if (!frozen) {
            throw new IllegalStateException("JavaImportScope must be frozen before rendering types or imports");
        }
    }

    private static TypeElement topLevelOf(TypeElement element) {
        TypeElement current = element;
        while (current.getEnclosingElement() instanceof TypeElement enclosing) {
            current = enclosing;
        }

        return current;
    }

    private static List<TypeElement> enclosingChain(TypeElement element) {
        List<TypeElement> reversed = new ArrayList<>();
        Element current = element;
        while (current instanceof TypeElement typeElement) {
            reversed.add(typeElement);
            current = typeElement.getEnclosingElement();
        }

        return reversed.reversed();
    }

    private static String annotateQualifiedName(String renderedName, String ann) {
        int lastDot = renderedName.lastIndexOf('.');
        if (lastDot >= 0) {
            return renderedName.substring(0, lastDot + 1) + ann + " " + renderedName.substring(lastDot + 1);
        }

        return ann + " " + renderedName;
    }

    private static String simpleNameOf(String fqcn) {
        int lastDot = fqcn.lastIndexOf('.');
        return lastDot >= 0 ? fqcn.substring(lastDot + 1) : fqcn;
    }

    private static String packageOf(String fqcn) {
        int lastDot = fqcn.lastIndexOf('.');
        return lastDot >= 0 ? fqcn.substring(0, lastDot) : "";
    }
}
