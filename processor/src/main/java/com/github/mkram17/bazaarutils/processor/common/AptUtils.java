package com.github.mkram17.bazaarutils.processor.common;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.PackageElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.TypeVariable;
import javax.lang.model.type.WildcardType;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Shared element, type-rendering, annotation-value, and escaping helpers for Bazaar Utils annotation processors. */
@NullMarked
public final class AptUtils {
    public static final String JSPECIFY_NULL_MARKED = "org.jspecify.annotations.NullMarked";
    public static final String JSPECIFY_NULLABLE = "org.jspecify.annotations.Nullable";
    private static final String JAVA_LANG_OBJECT = "java.lang.Object";

    private AptUtils() {}

    public static @Nullable AnnotationMirror findAnnotation(Element element, String targetFqcn) {
        for (AnnotationMirror mirror : element.getAnnotationMirrors()) {
            if (mirror.getAnnotationType().asElement() instanceof TypeElement typeElement
                    && typeElement.getQualifiedName().contentEquals(targetFqcn)) {
                return mirror;
            }
        }

        return null;
    }

    public static @Nullable Object getAttrValue(@Nullable AnnotationMirror mirror, String attrName, @Nullable Object fallback, Elements elements) {
        if (mirror == null) {
            return fallback;
        }

        for (var entry : elements.getElementValuesWithDefaults(mirror).entrySet()) {
            if (entry.getKey().getSimpleName().contentEquals(attrName)) {
                return entry.getValue().getValue();
            }
        }

        return fallback;
    }

    public static String getStringAttr(
            Element element,
            String annFqcn,
            String attrName,
            String fallback,
            Elements elements
    ) {
        Object value = getAttrValue(findAnnotation(element, annFqcn), attrName, fallback, elements);
        return value instanceof String text ? text : fallback;
    }

    public static boolean getBooleanAttr(
            Element element,
            String annFqcn,
            String attrName,
            boolean fallback,
            Elements elements
    ) {
        Object value = getAttrValue(findAnnotation(element, annFqcn), attrName, fallback, elements);
        return Boolean.TRUE.equals(value);
    }

    public static List<TypeMirror> getTypeListAttr(
            Element element,
            String annFqcn,
            String attrName,
            Elements elements
    ) {
        Object raw = getAttrValue(findAnnotation(element, annFqcn), attrName, List.of(), elements);
        if (!(raw instanceof List<?> items) || items.isEmpty()) {
            return List.of();
        }

        List<TypeMirror> result = new ArrayList<>(items.size());
        for (Object item : items) {
            if (item instanceof AnnotationValue annVal && annVal.getValue() instanceof TypeMirror typeMirror) {
                result.add(typeMirror);
            }
        }

        return result;
    }

    public static boolean isPublicStaticFinal(Element element) {
        Set<Modifier> modifiers = element.getModifiers();
        return modifiers.contains(Modifier.PUBLIC)
                && modifiers.contains(Modifier.STATIC)
                && modifiers.contains(Modifier.FINAL);
    }

    /** Returns {@code true} if {@code typeElement} and every enclosing type up to its package are {@code public}. */
    public static boolean isPublicChain(TypeElement typeElement) {
        Element current = typeElement;
        while (current != null && current.getKind() != ElementKind.PACKAGE) {
            if (!current.getModifiers().contains(Modifier.PUBLIC)) {
                return false;
            }

            current = current.getEnclosingElement();
        }

        return true;
    }

    /** Returns {@code true} if neither {@code typeElement} nor any enclosing type is {@code private}. */
    public static boolean isAccessibleInPackage(TypeElement typeElement) {
        Element current = typeElement;
        while (current != null && !(current instanceof PackageElement)) {
            if (current.getModifiers().contains(Modifier.PRIVATE)) {
                return false;
            }

            current = current.getEnclosingElement();
        }

        return true;
    }

    public static String packageNameOf(TypeElement typeElement, Elements elements) {
        PackageElement pkg = elements.getPackageOf(typeElement);
        return pkg.isUnnamed() ? "" : pkg.getQualifiedName().toString();
    }

    public static boolean hasCheckedThrows(ExecutableElement executable, Elements elements, Types types) {
        TypeElement runtimeException = elements.getTypeElement("java.lang.RuntimeException");
        TypeElement error = elements.getTypeElement("java.lang.Error");
        for (TypeMirror thrown : executable.getThrownTypes()) {
            boolean isUnchecked = (runtimeException != null && types.isAssignable(thrown, runtimeException.asType()))
                    || (error != null && types.isAssignable(thrown, error.asType()));
            if (!isUnchecked) {
                return true;
            }
        }

        return false;
    }

    /** Canonical structural type key stripping JDK 25 {@code TYPE_USE} annotations. */
    public static String canonicalTypeKey(TypeMirror type, Types types) {
        return switch (type) {
            case DeclaredType declared -> {
                if (!(declared.asElement() instanceof TypeElement typeElement)) {
                    yield renderErasedType(type, types);
                }

                String raw = typeElement.getQualifiedName().toString();
                List<? extends TypeMirror> args = declared.getTypeArguments();
                if (args.isEmpty()) {
                    yield raw;
                }

                StringBuilder out = new StringBuilder(raw).append('<');
                for (int index = 0; index < args.size(); index++) {
                    if (index > 0) {
                        out.append(',');
                    }

                    out.append(canonicalTypeKey(args.get(index), types));
                }

                yield out.append('>').toString();
            }
            case ArrayType array -> canonicalTypeKey(array.getComponentType(), types) + "[]";
            case WildcardType wildcard -> {
                if (wildcard.getExtendsBound() != null) {
                    yield "? extends " + canonicalTypeKey(wildcard.getExtendsBound(), types);
                }

                if (wildcard.getSuperBound() != null) {
                    yield "? super " + canonicalTypeKey(wildcard.getSuperBound(), types);
                }

                yield "?";
            }
            default -> {
                if (type.getKind().isPrimitive()) {
                    yield type.getKind().name().toLowerCase(Locale.ROOT);
                }

                yield renderErasedType(type, types);
            }
        };
    }

    /** Renders a {@link TypeMirror} cleanly without JDK 25 {@code TYPE_USE} annotations, guarding F-bounded recursion. */
    public static String renderType(TypeMirror type, Types types) {
        return renderType(type, types, new HashSet<>());
    }

    private static String renderType(TypeMirror type, Types types, Set<String> activeTypeVars) {
        return switch (type) {
            case DeclaredType declared -> {
                if (!(declared.asElement() instanceof TypeElement typeElement)) {
                    yield renderErasedType(type, types);
                }

                String base = typeElement.getQualifiedName().toString();
                List<? extends TypeMirror> args = declared.getTypeArguments();
                if (args.isEmpty()) {
                    yield base;
                }

                StringBuilder out = new StringBuilder(base).append('<');
                for (int index = 0; index < args.size(); index++) {
                    if (index > 0) {
                        out.append(", ");
                    }

                    out.append(renderType(args.get(index), types, activeTypeVars));
                }

                yield out.append('>').toString();
            }
            case ArrayType array -> renderType(array.getComponentType(), types, activeTypeVars) + "[]";
            case WildcardType wildcard -> {
                if (wildcard.getExtendsBound() != null) {
                    yield "? extends " + renderType(wildcard.getExtendsBound(), types, activeTypeVars);
                }

                if (wildcard.getSuperBound() != null) {
                    yield "? super " + renderType(wildcard.getSuperBound(), types, activeTypeVars);
                }

                yield "?";
            }
            case TypeVariable typeVar -> {
                String varKey = typeVar.asElement().toString();
                if (!activeTypeVars.add(varKey)) {
                    yield renderErasedType(typeVar.getUpperBound(), types);
                }

                try {
                    yield renderType(typeVar.getUpperBound(), types, activeTypeVars);
                } finally {
                    activeTypeVars.remove(varKey);
                }
            }
            default -> {
                if (type.getKind().isPrimitive()) {
                    yield type.getKind().name().toLowerCase(Locale.ROOT);
                }

                yield renderErasedType(type, types);
            }
        };
    }

    public static String renderErasedType(TypeMirror type, Types types) {
        TypeMirror erased = types.erasure(type);
        if (erased instanceof DeclaredType declared && declared.asElement() instanceof TypeElement typeElement) {
            return typeElement.getQualifiedName().toString();
        }

        if (erased instanceof ArrayType array) {
            return renderErasedType(array.getComponentType(), types) + "[]";
        }

        if (erased.getKind().isPrimitive()) {
            return erased.getKind().name().toLowerCase(Locale.ROOT);
        }

        return JAVA_LANG_OBJECT;
    }

    public static String escapeJava(String input) {
        return input
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
                .replace("\t", "\\t");
    }

    /** Escapes a Graphviz DOT quoted label while turning real newlines into single {@code \n} escapes. */
    public static String escapeDotLabel(String input) {
        return input
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "");
    }
}
