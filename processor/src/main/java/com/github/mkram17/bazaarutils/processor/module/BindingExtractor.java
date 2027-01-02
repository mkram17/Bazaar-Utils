package com.github.mkram17.bazaarutils.processor.module;

import com.github.mkram17.bazaarutils.processor.common.AptUtils;
import com.github.mkram17.bazaarutils.processor.module.BindingModel.BindingMeta;
import com.github.mkram17.bazaarutils.processor.module.BindingModel.BindingNode;
import com.github.mkram17.bazaarutils.processor.module.BindingModel.BindingSpec;
import com.github.mkram17.bazaarutils.processor.module.BindingModel.ClassBinding;
import com.github.mkram17.bazaarutils.processor.module.BindingModel.ClassMapBinding;
import com.github.mkram17.bazaarutils.processor.module.BindingModel.CollectionBinding;
import com.github.mkram17.bazaarutils.processor.module.BindingModel.CollectionKind;
import com.github.mkram17.bazaarutils.processor.module.BindingModel.FieldBinding;
import com.github.mkram17.bazaarutils.processor.module.BindingModel.InstanceMethodBinding;
import com.github.mkram17.bazaarutils.processor.module.BindingModel.OptionalBinding;
import com.github.mkram17.bazaarutils.processor.module.BindingModel.ParamBinding;
import com.github.mkram17.bazaarutils.processor.module.BindingModel.Phase;
import com.github.mkram17.bazaarutils.processor.module.BindingModel.ResolvedBindingAnnotation;
import com.github.mkram17.bazaarutils.processor.module.BindingModel.SingleBinding;
import com.github.mkram17.bazaarutils.processor.module.BindingModel.StaticMethodBinding;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.annotation.processing.Messager;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.PackageElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.WildcardType;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import javax.tools.Diagnostic;

/** Extracts, validates, and resolves {@code @BazaarUtilsBinding} stereotypes, declarations, and parameters. */
@NullMarked
final class BindingExtractor {
    private static final String SUBSCRIPTION_ANNOTATION = "tech.thatgravyboat.skyblockapi.api.events.base.Subscription";
    private static final int MAX_STEREOTYPE_DEPTH = 4;

    private static final Set<String> LOMBOK_CTOR_ANNOTATIONS = Set.of(
            "lombok.RequiredArgsConstructor",
            "lombok.AllArgsConstructor",
            "lombok.NoArgsConstructor",
            "lombok.Data",
            "lombok.Value"
    );

    private final Elements elements;
    private final Types types;
    private final Messager messager;

    BindingExtractor(Elements elements, Types types, Messager messager) {
        this.elements = elements;
        this.types = types;
        this.messager = messager;
    }

    /** Erased container type mirrors resolved once per processing run (missing types are omitted/null). */
    record ContainerTypes(
            Map<CollectionKind, TypeMirror> collectionErasures,
            @Nullable TypeMirror classToInstanceMapErasure,
            @Nullable TypeMirror optionalErasure
    ) {}

    ContainerTypes resolveContainerTypes() {
        Map<CollectionKind, TypeMirror> collectionErasures = new EnumMap<>(CollectionKind.class);
        for (CollectionKind kind : CollectionKind.values()) {
            TypeMirror erasure = erasedMirrorOf(kind.fqcn);
            if (erasure != null) {
                collectionErasures.put(kind, erasure);
            }
        }

        return new ContainerTypes(
                collectionErasures,
                erasedMirrorOf(BindingModel.IMMUTABLE_CLASS_TO_INSTANCE_MAP_CLASS),
                erasedMirrorOf(BindingModel.JAVA_UTIL_OPTIONAL)
        );
    }

    @Nullable BindingSpec resolveStereotypeSpec(TypeElement annType, Set<String> visited, int depth) {
        if (depth > MAX_STEREOTYPE_DEPTH || !visited.add(annType.getQualifiedName().toString())) {
            return null;
        }

        for (AnnotationMirror mirror : annType.getAnnotationMirrors()) {
            if (!(mirror.getAnnotationType().asElement() instanceof TypeElement metaType)) {
                continue;
            }

            String metaFqcn = metaType.getQualifiedName().toString();
            if (BindingModel.BINDING_ANNOTATION.equals(metaFqcn)) {
                return applyMirrorOverrides(BindingSpec.DEFAULTS, mirror, true);
            }

            if (metaFqcn.startsWith("java.lang.annotation.")) {
                continue;
            }

            BindingSpec parentSpec = resolveStereotypeSpec(metaType, visited, depth + 1);
            if (parentSpec != null) {
                return applyMirrorOverrides(parentSpec, mirror, false);
            }
        }

        return null;
    }

    @Nullable ResolvedBindingAnnotation resolveElementBinding(
            Element target,
            Map<TypeElement, BindingSpec> discoveredBindingAnnotations
    ) {
        List<ResolvedBindingAnnotation> matches = new ArrayList<>();
        for (AnnotationMirror mirror : target.getAnnotationMirrors()) {
            if (!(mirror.getAnnotationType().asElement() instanceof TypeElement annType)) {
                continue;
            }

            BindingSpec metaSpec = discoveredBindingAnnotations.get(annType);
            if (metaSpec != null) {
                boolean isDirectBinding = annType.getQualifiedName().contentEquals(BindingModel.BINDING_ANNOTATION);
                BindingSpec effective = applyMirrorOverrides(metaSpec, mirror, isDirectBinding);
                matches.add(new ResolvedBindingAnnotation(mirror, effective));
            }
        }

        if (matches.isEmpty()) {
            return null;
        }

        if (matches.size() > 1) {
            String names = matches.stream()
                    .map(match -> "@" + ((TypeElement) match.mirror().getAnnotationType().asElement()).getSimpleName())
                    .reduce((first, second) -> first + ", " + second)
                    .orElse("");
            messager.printMessage(
                    Diagnostic.Kind.ERROR,
                    "Multiple conflicting @BazaarUtilsBinding annotations on " + target.getSimpleName() + ": " + names,
                    target);

            return null;
        }

        return matches.getFirst();
    }

    @Nullable BindingNode extractNode(Element target, ResolvedBindingAnnotation resolved) {
        String stereotypeName = resolveStereotypeName(resolved.mirror());
        return switch (target.getKind()) {
            case CLASS, RECORD -> validateClassBinding((TypeElement) target, resolved.spec(), stereotypeName);
            case FIELD -> validateFieldBinding((VariableElement) target, resolved.spec(), stereotypeName);
            case METHOD -> validateMethodBinding((ExecutableElement) target, resolved.spec(), stereotypeName);
            default -> {
                messager.printMessage(
                        Diagnostic.Kind.ERROR,
                        "@BazaarUtilsBinding can only annotate classes, records, fields, or methods (found "
                                + target.getKind() + ")",
                        target);
                yield null;
            }
        };
    }

    @Nullable ParamBinding resolveParameter(
            BindingNode consumer,
            VariableElement param,
            List<BindingNode> allNodes,
            ContainerTypes containers
    ) {
        TypeMirror paramType = param.asType();
        if (paramType.getKind() == TypeKind.ERROR) {
            // Let javac report the unresolved symbol without secondary DI noise.
            return null;
        }

        TypeMirror erasedParam = types.erasure(paramType);

        for (var entry : containers.collectionErasures().entrySet()) {
            if (types.isSameType(erasedParam, entry.getValue())) {
                return resolveCollectionParameter(consumer, param, paramType, entry.getKey(), allNodes);
            }
        }

        if (containers.classToInstanceMapErasure() != null
                && types.isSameType(erasedParam, containers.classToInstanceMapErasure())) {
            return resolveClassMapParameter(consumer, param, paramType, allNodes);
        }

        if (containers.optionalErasure() != null
                && types.isSameType(erasedParam, containers.optionalErasure())) {
            return resolveOptionalParameter(consumer, param, paramType, allNodes);
        }

        return resolveSingleParameter(consumer, param, paramType, allNodes);
    }

    private @Nullable CollectionBinding resolveCollectionParameter(
            BindingNode consumer,
            VariableElement param,
            TypeMirror paramType,
            CollectionKind kind,
            List<BindingNode> allNodes
    ) {
        String simpleName = simpleNameOf(kind.fqcn);
        if (!(paramType instanceof DeclaredType declared) || declared.getTypeArguments().isEmpty()) {
            messager.printMessage(
                    Diagnostic.Kind.ERROR,
                    "Raw " + simpleName + " parameter is not allowed on binding " + consumer.id()
                            + "; use " + simpleName + "<T> or " + simpleName + "<? extends T>",
                    param);
            return null;
        }

        TypeMirror typeArg = declared.getTypeArguments().getFirst();
        TypeMirror elementType = switch (typeArg) {
            case WildcardType wildcard -> {
                if (wildcard.getSuperBound() != null) {
                    messager.printMessage(
                            Diagnostic.Kind.ERROR,
                            "Contravariant wildcard " + simpleName + "<? super ...> is not supported on "
                                    + consumer.id(),
                            param);
                    yield null;
                }

                yield wildcard.getExtendsBound() != null
                        ? wildcard.getExtendsBound()
                        : elements.getTypeElement(BindingModel.JAVA_LANG_OBJECT).asType();
            }
            default -> typeArg;
        };

        if (elementType == null) {
            return null;
        }

        List<BindingNode> matches = allNodes.stream()
                .filter(candidate -> !candidate.equals(consumer))
                .filter(candidate -> matchesDependencyType(candidate.providedType(), elementType))
                .sorted(BindingModel.COLLECTION_INJECTION_ORDER)
                .toList();

        return new CollectionBinding(kind, elementType, matches);
    }

    private @Nullable ClassMapBinding resolveClassMapParameter(
            BindingNode consumer,
            VariableElement param,
            TypeMirror paramType,
            List<BindingNode> allNodes
    ) {
        if (!(paramType instanceof DeclaredType declared) || declared.getTypeArguments().isEmpty()) {
            messager.printMessage(
                    Diagnostic.Kind.ERROR,
                    "Raw ImmutableClassToInstanceMap parameter is not allowed on binding " + consumer.id()
                            + "; use ImmutableClassToInstanceMap<B>",
                    param);
            return null;
        }

        TypeMirror baseType = declared.getTypeArguments().getFirst();
        if (baseType instanceof WildcardType) {
            messager.printMessage(
                    Diagnostic.Kind.ERROR,
                    "Wildcard ImmutableClassToInstanceMap parameter is not supported on " + consumer.id()
                            + "; ImmutableClassToInstanceMap.Builder<B> is invariant in B",
                    param);
            return null;
        }

        List<BindingNode> matches = allNodes.stream()
                .filter(candidate -> !candidate.equals(consumer))
                .filter(candidate -> matchesDependencyType(candidate.providedType(), baseType))
                .sorted(BindingModel.COLLECTION_INJECTION_ORDER)
                .toList();

        return new ClassMapBinding(baseType, matches);
    }

    private @Nullable OptionalBinding resolveOptionalParameter(
            BindingNode consumer,
            VariableElement param,
            TypeMirror paramType,
            List<BindingNode> allNodes
    ) {
        if (!(paramType instanceof DeclaredType declared) || declared.getTypeArguments().isEmpty()) {
            messager.printMessage(
                    Diagnostic.Kind.ERROR,
                    "Raw Optional parameter is not allowed on binding " + consumer.id()
                            + "; use Optional<T>",
                    param);
            return null;
        }

        TypeMirror targetType = declared.getTypeArguments().getFirst();
        if (targetType instanceof WildcardType) {
            messager.printMessage(
                    Diagnostic.Kind.ERROR,
                    "Wildcard Optional parameter is not supported on " + consumer.id()
                            + "; use Optional<T>",
                    param);
            return null;
        }

        List<BindingNode> matches = allNodes.stream()
                .filter(candidate -> !candidate.equals(consumer))
                .filter(candidate -> matchesDependencyType(candidate.providedType(), targetType))
                .sorted(BindingModel.COLLECTION_INJECTION_ORDER)
                .toList();

        if (matches.isEmpty()) {
            return new OptionalBinding(targetType, null);
        }

        if (matches.size() > 1) {
            String candidates = matches.stream()
                    .map(BindingNode::id)
                    .sorted()
                    .reduce((first, second) -> first + ", " + second)
                    .orElse("");
            messager.printMessage(
                    Diagnostic.Kind.ERROR,
                    "Ambiguous @BazaarUtilsBinding dependency for Optional parameter '" + param.getSimpleName()
                            + "' (" + AptUtils.renderType(paramType, types) + ") on " + consumer.id()
                            + ": " + candidates,
                    param);

            return null;
        }

        return new OptionalBinding(targetType, matches.getFirst());
    }

    private @Nullable SingleBinding resolveSingleParameter(
            BindingNode consumer,
            VariableElement param,
            TypeMirror paramType,
            List<BindingNode> allNodes
    ) {
        List<BindingNode> matches = allNodes.stream()
                .filter(candidate -> matchesDependencyType(candidate.providedType(), paramType))
                .toList();

        if (matches.isEmpty()) {
            messager.printMessage(
                    Diagnostic.Kind.ERROR,
                    "No @BazaarUtilsBinding matches parameter '" + param.getSimpleName()
                            + "' (" + AptUtils.renderType(paramType, types) + ") on " + consumer.id(),
                    param);
            return null;
        }

        if (matches.size() > 1) {
            String candidates = matches.stream()
                    .map(BindingNode::id)
                    .sorted()
                    .reduce((first, second) -> first + ", " + second)
                    .orElse("");
            messager.printMessage(
                    Diagnostic.Kind.ERROR,
                    "Ambiguous @BazaarUtilsBinding dependency for parameter '" + param.getSimpleName()
                            + "' (" + AptUtils.renderType(paramType, types) + ") on " + consumer.id()
                            + ": " + candidates,
                    param);

            return null;
        }

        return new SingleBinding(matches.getFirst());
    }

    private BindingSpec applyMirrorOverrides(BindingSpec base, AnnotationMirror mirror, boolean includeContract) {
        Phase phase = base.phase();
        int priority = base.priority();
        List<String> dependsOnBinaryNames = base.dependsOnBinaryNames();
        String contractFqcn = base.contractFqcn();

        for (var entry : mirror.getElementValues().entrySet()) {
            String attrName = entry.getKey().getSimpleName().toString();
            Object value = entry.getValue().getValue();
            switch (attrName) {
                case "phase" -> {
                    if (value instanceof VariableElement enumConst
                            && enumConst.getEnclosingElement() instanceof TypeElement enumType
                            && enumType.getQualifiedName().contentEquals(BindingModel.INIT_PHASE_ENUM)) {
                        Phase parsed = Phase.parse(enumConst.getSimpleName().toString());
                        if (parsed != null) {
                            phase = parsed;
                        } else {
                            messager.printMessage(
                                    Diagnostic.Kind.ERROR,
                                    "Unsupported InitPhase constant: " + enumConst.getSimpleName(),
                                    enumConst);
                        }
                    }
                }
                case "priority" -> {
                    if (value instanceof Integer intVal) {
                        priority = intVal;
                    }
                }
                case "dependsOn" -> {
                    if (value instanceof List<?> classValues) {
                        List<String> extracted = new ArrayList<>();
                        for (Object item : classValues) {
                            if (item instanceof AnnotationValue classValue
                                    && classValue.getValue() instanceof TypeMirror depType
                                    && types.asElement(depType) instanceof TypeElement depElement) {
                                extracted.add(elements.getBinaryName(depElement).toString());
                            }
                        }

                        dependsOnBinaryNames = List.copyOf(extracted);
                    }
                }
                case "contract" -> {
                    if (includeContract
                            && value instanceof TypeMirror contractMirror
                            && types.asElement(contractMirror) instanceof TypeElement contractElement) {
                        contractFqcn = contractElement.getQualifiedName().toString();
                    }
                }
                default -> {}
            }
        }

        return new BindingSpec(phase, priority, dependsOnBinaryNames, contractFqcn);
    }

    private @Nullable ClassBinding validateClassBinding(TypeElement typeElement, BindingSpec spec, @Nullable String stereotypeName) {
        if (typeElement.getModifiers().contains(Modifier.ABSTRACT)) {
            messager.printMessage(Diagnostic.Kind.ERROR, "@BazaarUtilsBinding class requires a concrete class", typeElement);
            return null;
        }

        if (!typeElement.getTypeParameters().isEmpty()) {
            messager.printMessage(Diagnostic.Kind.ERROR, "@BazaarUtilsBinding class cannot declare type parameters", typeElement);
            return null;
        }

        PackageElement pkg = elements.getPackageOf(typeElement);
        if (pkg.isUnnamed()) {
            messager.printMessage(Diagnostic.Kind.ERROR, "@BazaarUtilsBinding class cannot be in the unnamed package", typeElement);
            return null;
        }

        if (!AptUtils.isPublicChain(typeElement)) {
            messager.printMessage(
                    Diagnostic.Kind.ERROR,
                    "Class binding (and any enclosing classes) must be public so "
                            + BindingModel.BOOTSTRAP_PLAN_NAME + " can instantiate it",
                    typeElement);
            return null;
        }

        if (typeElement.getEnclosingElement().getKind() != ElementKind.PACKAGE
                && typeElement.getKind() != ElementKind.RECORD
                && !typeElement.getModifiers().contains(Modifier.STATIC)) {
            messager.printMessage(Diagnostic.Kind.ERROR, "Nested class binding must be static", typeElement);
            return null;
        }

        for (AnnotationMirror mirror : typeElement.getAnnotationMirrors()) {
            if (mirror.getAnnotationType().asElement() instanceof TypeElement annType) {
                String annFqcn = annType.getQualifiedName().toString();
                if (LOMBOK_CTOR_ANNOTATIONS.contains(annFqcn)) {
                    messager.printMessage(
                            Diagnostic.Kind.ERROR,
                            "Class binding does not allow @" + annType.getSimpleName()
                                    + "; declare an explicit public constructor so APT resolves injection in round 1",
                            typeElement);
                    return null;
                }
            }
        }

        if (hasStaticSubscription(typeElement)) {
            return null;
        }

        if (!checkContract(typeElement.asType(), spec.contractFqcn(), typeElement)) {
            return null;
        }

        List<ExecutableElement> candidateConstructors = ElementFilter.constructorsIn(typeElement.getEnclosedElements())
                .stream()
                .filter(ctor -> ctor.getModifiers().contains(Modifier.PUBLIC))
                .toList();

        if (candidateConstructors.size() != 1) {
            messager.printMessage(
                    Diagnostic.Kind.ERROR,
                    "Class binding " + typeElement.getQualifiedName()
                            + " must declare exactly one public constructor (found "
                            + candidateConstructors.size() + ")",
                    typeElement);
            return null;
        }

        ExecutableElement ctor = candidateConstructors.getFirst();
        if (AptUtils.hasCheckedThrows(ctor, elements, types)) {
            messager.printMessage(
                    Diagnostic.Kind.ERROR,
                    "Class binding constructor on " + typeElement.getQualifiedName() + " cannot declare checked exceptions",
                    ctor);
            return null;
        }

        String binaryName = elements.getBinaryName(typeElement).toString();
        BindingMeta meta = new BindingMeta(
                spec.phase(),
                spec.priority(),
                spec.dependsOnBinaryNames(),
                implementsOnModuleInit(typeElement),
                hasInstanceSubscriptionInHierarchy(typeElement),
                stereotypeName
        );

        return new ClassBinding(binaryName, binaryName, typeElement, typeElement.asType(), ctor, meta);
    }

    private @Nullable FieldBinding validateFieldBinding(VariableElement field, BindingSpec spec, @Nullable String stereotypeName) {
        if (!AptUtils.isPublicStaticFinal(field)) {
            messager.printMessage(Diagnostic.Kind.ERROR, "Field binding " + field.getSimpleName() + " must be public static final", field);
            return null;
        }

        if (!(field.getEnclosingElement() instanceof TypeElement enclosing) || !AptUtils.isPublicChain(enclosing)) {
            messager.printMessage(Diagnostic.Kind.ERROR, "Enclosing class of field binding " + field.getSimpleName() + " must be public", field);
            return null;
        }

        TypeMirror fieldType = field.asType();
        if (fieldType.getKind().isPrimitive() || fieldType.getKind() == TypeKind.VOID) {
            messager.printMessage(Diagnostic.Kind.ERROR, "Field binding " + field.getSimpleName() + " cannot have a primitive or void type", field);
            return null;
        }

        if (!isTypeAccessible(fieldType)) {
            messager.printMessage(
                    Diagnostic.Kind.ERROR,
                    "Field binding type " + AptUtils.renderType(fieldType, types) + " must be public",
                    field);
            return null;
        }

        if (!checkContract(fieldType, spec.contractFqcn(), field)) {
            return null;
        }

        String ownerBinary = elements.getBinaryName(enclosing).toString();
        String fieldName = field.getSimpleName().toString();
        BindingMeta meta = new BindingMeta(
                spec.phase(),
                spec.priority(),
                spec.dependsOnBinaryNames(),
                declaredImplementsOnModuleInit(fieldType),
                declaredHasSubscriptions(fieldType),
                stereotypeName
        );

        return new FieldBinding(ownerBinary + "#" + fieldName, enclosing, fieldName, field, fieldType, meta);
    }

    private @Nullable BindingNode validateMethodBinding(ExecutableElement method, BindingSpec spec, @Nullable String stereotypeName) {
        Set<Modifier> mods = method.getModifiers();
        if (!mods.contains(Modifier.PUBLIC)) {
            messager.printMessage(Diagnostic.Kind.ERROR, "Method binding " + method.getSimpleName() + " must be public", method);
            return null;
        }

        if (!method.getTypeParameters().isEmpty()) {
            messager.printMessage(Diagnostic.Kind.ERROR, "Method binding " + method.getSimpleName() + " cannot declare type parameters", method);
            return null;
        }

        if (AptUtils.hasCheckedThrows(method, elements, types)) {
            messager.printMessage(Diagnostic.Kind.ERROR, "Method binding " + method.getSimpleName() + " cannot declare checked exceptions", method);
            return null;
        }

        if (!(method.getEnclosingElement() instanceof TypeElement enclosing) || !AptUtils.isPublicChain(enclosing)) {
            messager.printMessage(Diagnostic.Kind.ERROR, "Enclosing class of method binding " + method.getSimpleName() + " must be public", method);
            return null;
        }

        TypeMirror returnType = method.getReturnType();
        if (returnType.getKind() == TypeKind.VOID || returnType.getKind().isPrimitive()) {
            messager.printMessage(
                    Diagnostic.Kind.ERROR,
                    "Method binding " + method.getSimpleName() + " must return a reference type (not void or primitive)",
                    method);
            return null;
        }

        if (!isTypeAccessible(returnType)) {
            messager.printMessage(
                    Diagnostic.Kind.ERROR,
                    "Method binding return type " + AptUtils.renderType(returnType, types) + " must be public",
                    method);
            return null;
        }

        if (!checkContract(returnType, spec.contractFqcn(), method)) {
            return null;
        }

        String ownerBinary = elements.getBinaryName(enclosing).toString();
        String methodName = method.getSimpleName().toString();
        String paramSig = method.getParameters().stream()
                .map(param -> AptUtils.renderErasedType(param.asType(), types))
                .reduce((first, second) -> first + "," + second)
                .orElse("");
        String id = ownerBinary + "#" + methodName + "(" + paramSig + ")";
        BindingMeta meta = new BindingMeta(
                spec.phase(),
                spec.priority(),
                spec.dependsOnBinaryNames(),
                declaredImplementsOnModuleInit(returnType),
                declaredHasSubscriptions(returnType),
                stereotypeName
        );

        if (mods.contains(Modifier.STATIC)) {
            return new StaticMethodBinding(id, enclosing, methodName, method, returnType, meta);
        }

        return new InstanceMethodBinding(id, ownerBinary, enclosing, methodName, method, returnType, meta);
    }

    private @Nullable TypeMirror erasedMirrorOf(String fqcn) {
        TypeElement typeElement = elements.getTypeElement(fqcn);
        return typeElement != null ? types.erasure(typeElement.asType()) : null;
    }

    private boolean isTypeAccessible(TypeMirror type) {
        return switch (type) {
            case DeclaredType declared -> {
                if (!(declared.asElement() instanceof TypeElement typeElement) || !AptUtils.isPublicChain(typeElement)) {
                    yield false;
                }

                for (TypeMirror arg : declared.getTypeArguments()) {
                    if (!isTypeAccessible(arg)) {
                        yield false;
                    }
                }

                yield true;
            }
            case ArrayType array -> isTypeAccessible(array.getComponentType());
            case WildcardType wildcard -> (wildcard.getExtendsBound() == null || isTypeAccessible(wildcard.getExtendsBound()))
                    && (wildcard.getSuperBound() == null || isTypeAccessible(wildcard.getSuperBound()));
            default -> true;
        };
    }

    private boolean checkContract(TypeMirror providedType, String contractFqcn, Element anchor) {
        if (BindingModel.JAVA_LANG_OBJECT.equals(contractFqcn)) {
            return true;
        }

        TypeElement contractElement = elements.getTypeElement(contractFqcn);
        if (contractElement == null) {
            messager.printMessage(Diagnostic.Kind.ERROR, "Binding contract type " + contractFqcn + " could not be resolved", anchor);
            return false;
        }

        if (!types.isAssignable(types.erasure(providedType), types.erasure(contractElement.asType()))) {
            messager.printMessage(
                    Diagnostic.Kind.ERROR,
                    "Binding type " + AptUtils.renderType(providedType, types) + " does not satisfy contract " + contractFqcn,
                    anchor);
            return false;
        }

        return true;
    }

    private boolean hasStaticSubscription(TypeElement typeElement) {
        boolean found = false;
        for (ExecutableElement method : ElementFilter.methodsIn(typeElement.getEnclosedElements())) {
            if (method.getModifiers().contains(Modifier.STATIC)
                    && AptUtils.findAnnotation(method, SUBSCRIPTION_ANNOTATION) != null) {
                messager.printMessage(
                        Diagnostic.Kind.ERROR,
                        "@Subscription methods on @BazaarUtilsBinding classes cannot be static",
                        method);
                found = true;
            }
        }

        return found;
    }

    private boolean declaredImplementsOnModuleInit(TypeMirror type) {
        return type instanceof DeclaredType declared
                && declared.asElement() instanceof TypeElement typeElement
                && implementsOnModuleInit(typeElement);
    }

    private boolean implementsOnModuleInit(TypeElement typeElement) {
        TypeElement onModuleInitElement = elements.getTypeElement(BindingModel.ON_MODULE_INIT_CLASS);
        return onModuleInitElement != null
                && types.isAssignable(types.erasure(typeElement.asType()), onModuleInitElement.asType());
    }

    private boolean declaredHasSubscriptions(TypeMirror type) {
        return type instanceof DeclaredType declared
                && declared.asElement() instanceof TypeElement typeElement
                && hasInstanceSubscriptionInHierarchy(typeElement);
    }

    private boolean hasInstanceSubscriptionInHierarchy(TypeElement typeElement) {
        TypeElement current = typeElement;
        while (current != null && !current.getQualifiedName().contentEquals(BindingModel.JAVA_LANG_OBJECT)) {
            for (ExecutableElement method : ElementFilter.methodsIn(current.getEnclosedElements())) {
                if (!method.getModifiers().contains(Modifier.STATIC)
                        && AptUtils.findAnnotation(method, SUBSCRIPTION_ANNOTATION) != null) {
                    return true;
                }
            }

            TypeMirror superMirror = current.getSuperclass();
            if (!(superMirror instanceof DeclaredType superDeclared)
                    || !(superDeclared.asElement() instanceof TypeElement superElement)) {
                break;
            }

            current = superElement;
        }

        return false;
    }

    private boolean matchesDependencyType(TypeMirror candidateType, TypeMirror targetType) {
        if (targetType instanceof DeclaredType declaredTarget && !declaredTarget.getTypeArguments().isEmpty()) {
            return types.isAssignable(candidateType, targetType);
        }

        return types.isAssignable(types.erasure(candidateType), types.erasure(targetType));
    }

    private static @Nullable String resolveStereotypeName(AnnotationMirror mirror) {
        if (!(mirror.getAnnotationType().asElement() instanceof TypeElement annType)) {
            return null;
        }

        String fqcn = annType.getQualifiedName().toString();
        if (BindingModel.BINDING_ANNOTATION.equals(fqcn) || BindingModel.MODULE_ANNOTATION.equals(fqcn)) {
            return null;
        }

        return annType.getSimpleName().toString();
    }

    private static String simpleNameOf(String fqcn) {
        int lastDot = fqcn.lastIndexOf('.');
        return lastDot >= 0 ? fqcn.substring(lastDot + 1) : fqcn;
    }
}
