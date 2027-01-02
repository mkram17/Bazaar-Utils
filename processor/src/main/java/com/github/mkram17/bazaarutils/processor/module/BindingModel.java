package com.github.mkram17.bazaarutils.processor.module;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.TypeMirror;

import java.util.Comparator;
import java.util.List;

/** Immutable model records shared across the {@code processor.module} pipeline. */
@NullMarked
final class BindingModel {
    static final String BINDING_ANNOTATION = "com.github.mkram17.bazaarutils.core.module.BazaarUtilsBinding";
    static final String MODULE_ANNOTATION = "com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule";
    static final String INIT_PHASE_ENUM = "com.github.mkram17.bazaarutils.core.module.InitPhase";
    static final String MODULE_BOOTSTRAP_PLAN_CLASS = "com.github.mkram17.bazaarutils.core.module.ModuleBootstrapPlan";
    static final String BOOTSTRAP_SUMMARY_CLASS = "com.github.mkram17.bazaarutils.core.module.BootstrapSummary";
    static final String MODULE_ENTRY_CLASS = "com.github.mkram17.bazaarutils.core.module.ModuleEntry";
    static final String ON_MODULE_INIT_CLASS = "com.github.mkram17.bazaarutils.core.lifecycle.OnModuleInit";
    static final String BOOTSTRAP_PLAN_PACKAGE = "com.github.mkram17.bazaarutils.core.module.generated";
    static final String BOOTSTRAP_PLAN_NAME = "BazaarUtilsBootstrapPlan";
    static final String JAVA_LANG_OBJECT = "java.lang.Object";

    static final String IMMUTABLE_LIST_CLASS = "com.google.common.collect.ImmutableList";
    static final String IMMUTABLE_SET_CLASS = "com.google.common.collect.ImmutableSet";
    static final String IMMUTABLE_MAP_CLASS = "com.google.common.collect.ImmutableMap";
    static final String IMMUTABLE_CLASS_TO_INSTANCE_MAP_CLASS = "com.google.common.collect.ImmutableClassToInstanceMap";
    static final String JAVA_UTIL_LIST = "java.util.List";
    static final String JAVA_UTIL_SET = "java.util.Set";
    static final String JAVA_UTIL_OPTIONAL = "java.util.Optional";
    static final String JAVA_UTIL_OBJECTS = "java.util.Objects";

    private BindingModel() {}

    enum Phase {
        PRE_INIT("createPreInit"),
        MAIN("createMain"),
        LATE_INIT("createLateInit");

        final String factoryMethod;

        Phase(String factoryMethod) {
            this.factoryMethod = factoryMethod;
        }

        static @Nullable Phase parse(String name) {
            for (Phase phase : values()) {
                if (phase.name().equals(name)) {
                    return phase;
                }
            }

            return null;
        }
    }

    enum CollectionKind {
        IMMUTABLE_LIST(IMMUTABLE_LIST_CLASS, 12, true),
        IMMUTABLE_SET(IMMUTABLE_SET_CLASS, 6, true),
        JDK_LIST(JAVA_UTIL_LIST, 10, false),
        JDK_SET(JAVA_UTIL_SET, 10, false);

        final String fqcn;
        final int maxFixedArity;
        final boolean usesExpectedSizeBuilder;

        CollectionKind(String fqcn, int maxFixedArity, boolean usesExpectedSizeBuilder) {
            this.fqcn = fqcn;
            this.maxFixedArity = maxFixedArity;
            this.usesExpectedSizeBuilder = usesExpectedSizeBuilder;
        }
    }

    enum EdgeKind {
        INJECTION("solid", true),
        OWNER("dashed", true),
        EXPLICIT_DEPENDS_ON("dotted", false),
        INJECTION_AND_EXPLICIT("bold", true);

        final String dotStyle;
        final boolean structural;

        EdgeKind(String dotStyle, boolean structural) {
            this.dotStyle = dotStyle;
            this.structural = structural;
        }

        static EdgeKind merge(EdgeKind existing, EdgeKind incoming) {
            if (existing == incoming) {
                return existing;
            }

            if (existing == INJECTION_AND_EXPLICIT || incoming == INJECTION_AND_EXPLICIT) {
                return INJECTION_AND_EXPLICIT;
            }

            if ((existing == EXPLICIT_DEPENDS_ON && incoming.structural)
                    || (incoming == EXPLICIT_DEPENDS_ON && existing.structural)) {
                return INJECTION_AND_EXPLICIT;
            }

            // OWNER + INJECTION on the same pair remains structural INJECTION.
            return INJECTION;
        }
    }

    /**
     * Canonical node ordering. Every {@link BindingNode} in a graph has a unique {@code id()},
     * so this comparator is consistent with {@code equals} for Guava
     * {@code ElementOrder.sorted(BINDING_ORDER)}.
     */
    static final Comparator<BindingNode> BINDING_ORDER = Comparator
            .comparingInt((BindingNode node) -> node.phase().ordinal())
            .thenComparingInt(BindingNode::priority)
            .thenComparing(BindingNode::id);

    static final Comparator<BindingNode> COLLECTION_INJECTION_ORDER = Comparator
            .comparingInt(BindingNode::priority)
            .thenComparing(BindingNode::id);

    record BindingSpec(
            Phase phase,
            int priority,
            List<String> dependsOnBinaryNames,
            String contractFqcn
    ) {
        static final BindingSpec DEFAULTS = new BindingSpec(Phase.MAIN, 0, List.of(), JAVA_LANG_OBJECT);

        BindingSpec {
            dependsOnBinaryNames = List.copyOf(dependsOnBinaryNames);
        }
    }

    record BindingMeta(
            Phase phase,
            int priority,
            List<String> dependsOnBinaryNames,
            boolean implementsOnModuleInit,
            boolean hasEventBusSubscriptions,
            @Nullable String stereotypeName
    ) {
        BindingMeta {
            dependsOnBinaryNames = List.copyOf(dependsOnBinaryNames);
        }
    }

    record ResolvedBindingAnnotation(AnnotationMirror mirror, BindingSpec spec) {}

    sealed interface BindingNode permits ClassBinding, FieldBinding, StaticMethodBinding, InstanceMethodBinding {
        String id();

        String label();

        Element element();

        TypeMirror providedType();

        BindingMeta meta();

        default Phase phase() {
            return meta().phase();
        }

        default int priority() {
            return meta().priority();
        }

        default List<String> dependsOnBinaryNames() {
            return meta().dependsOnBinaryNames();
        }

        default boolean implementsOnModuleInit() {
            return meta().implementsOnModuleInit();
        }

        default boolean hasEventBusSubscriptions() {
            return meta().hasEventBusSubscriptions();
        }

        default @Nullable String stereotypeName() {
            return meta().stereotypeName();
        }

        default boolean emitModuleEntry() {
            return this instanceof ClassBinding || implementsOnModuleInit() || hasEventBusSubscriptions();
        }
    }

    record ClassBinding(
            String id,
            String binaryName,
            TypeElement element,
            TypeMirror providedType,
            ExecutableElement constructor,
            BindingMeta meta
    ) implements BindingNode {
        @Override
        public String label() {
            return element.getSimpleName() + "\n(" + phase().name() + ")";
        }
    }

    record FieldBinding(
            String id,
            TypeElement ownerType,
            String fieldName,
            VariableElement element,
            TypeMirror providedType,
            BindingMeta meta
    ) implements BindingNode {
        @Override
        public String label() {
            return ownerType.getSimpleName() + "." + fieldName + "\n[field, " + phase().name() + "]";
        }
    }

    record StaticMethodBinding(
            String id,
            TypeElement ownerType,
            String methodName,
            ExecutableElement element,
            TypeMirror providedType,
            BindingMeta meta
    ) implements BindingNode {
        @Override
        public String label() {
            return ownerType.getSimpleName() + "." + methodName + "()\n[static, " + phase().name() + "]";
        }
    }

    record InstanceMethodBinding(
            String id,
            String ownerBinaryName,
            TypeElement ownerType,
            String methodName,
            ExecutableElement element,
            TypeMirror providedType,
            BindingMeta meta
    ) implements BindingNode {
        @Override
        public String label() {
            return ownerType.getSimpleName() + "#" + methodName + "()\n[method, " + phase().name() + "]";
        }
    }

    sealed interface ParamBinding permits SingleBinding, CollectionBinding, ClassMapBinding, OptionalBinding {}

    record SingleBinding(BindingNode provider) implements ParamBinding {}

    record CollectionBinding(
            CollectionKind kind,
            TypeMirror elementType,
            List<BindingNode> providers
    ) implements ParamBinding {}

    record ClassMapBinding(
            TypeMirror baseType,
            List<BindingNode> providers
    ) implements ParamBinding {}

    record OptionalBinding(
            TypeMirror targetType,
            @Nullable BindingNode provider
    ) implements ParamBinding {}
}
