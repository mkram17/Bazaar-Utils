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

    static final Comparator<BindingNode> BINDING_ORDER = Comparator
            .comparingInt((BindingNode node) -> node.phase().ordinal())
            .thenComparingInt(BindingNode::priority)
            .thenComparing(BindingNode::id);

    static final Comparator<BindingNode> LIST_INJECTION_ORDER = Comparator
            .comparingInt(BindingNode::priority)
            .thenComparing(BindingNode::id);

    record BindingSpec(
            Phase phase,
            int priority,
            List<String> dependsOnBinaryNames,
            String contractFqcn
    ) {
        static final BindingSpec DEFAULTS = new BindingSpec(Phase.MAIN, 0, List.of(), JAVA_LANG_OBJECT);
    }

    record ResolvedBindingAnnotation(AnnotationMirror mirror, BindingSpec spec) {}

    sealed interface BindingNode permits ClassBinding, FieldBinding, StaticMethodBinding, InstanceMethodBinding {
        String id();

        String label();

        Element element();

        TypeMirror providedType();

        Phase phase();

        int priority();

        List<String> dependsOnBinaryNames();

        boolean implementsOnModuleInit();

        boolean hasEventBusSubscriptions();

        @Nullable String stereotypeName();

        default boolean emitModuleEntry() {
            return this instanceof ClassBinding || implementsOnModuleInit() || hasEventBusSubscriptions();
        }
    }

    record ClassBinding(
            String id,
            String binaryName,
            String qualifiedSourceName,
            TypeElement element,
            TypeMirror providedType,
            Phase phase,
            int priority,
            List<String> dependsOnBinaryNames,
            ExecutableElement constructor,
            boolean implementsOnModuleInit,
            boolean hasEventBusSubscriptions,
            @Nullable String stereotypeName
    ) implements BindingNode {
        @Override
        public String label() {
            return element.getSimpleName() + "\n(" + phase.name() + ")";
        }
    }

    record FieldBinding(
            String id,
            String ownerQualifiedName,
            String fieldName,
            VariableElement element,
            TypeMirror providedType,
            Phase phase,
            int priority,
            List<String> dependsOnBinaryNames,
            boolean implementsOnModuleInit,
            boolean hasEventBusSubscriptions,
            @Nullable String stereotypeName
    ) implements BindingNode {
        @Override
        public String label() {
            return element.getEnclosingElement().getSimpleName() + "." + fieldName + "\n[field, " + phase.name() + "]";
        }
    }

    record StaticMethodBinding(
            String id,
            String ownerQualifiedName,
            String methodName,
            ExecutableElement element,
            TypeMirror providedType,
            Phase phase,
            int priority,
            List<String> dependsOnBinaryNames,
            boolean implementsOnModuleInit,
            boolean hasEventBusSubscriptions,
            @Nullable String stereotypeName
    ) implements BindingNode {
        @Override
        public String label() {
            return element.getEnclosingElement().getSimpleName() + "." + methodName + "()\n[static, " + phase.name() + "]";
        }
    }

    record InstanceMethodBinding(
            String id,
            String ownerBinaryName,
            String methodName,
            ExecutableElement element,
            TypeMirror providedType,
            Phase phase,
            int priority,
            List<String> dependsOnBinaryNames,
            boolean implementsOnModuleInit,
            boolean hasEventBusSubscriptions,
            @Nullable String stereotypeName
    ) implements BindingNode {
        @Override
        public String label() {
            return element.getEnclosingElement().getSimpleName() + "#" + methodName + "()\n[method, " + phase.name() + "]";
        }
    }

    sealed interface ParamBinding permits SingleBinding, ListBinding {}

    record SingleBinding(BindingNode provider) implements ParamBinding {}

    record ListBinding(TypeMirror elementType, List<BindingNode> providers) implements ParamBinding {}

    record ExplicitDependency(BindingNode target, BindingNode consumer) {}
}
