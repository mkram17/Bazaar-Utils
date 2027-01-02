package com.github.mkram17.bazaarutils.processor.module;

import com.github.mkram17.bazaarutils.processor.common.AptUtils;
import com.github.mkram17.bazaarutils.processor.common.JavaImportScope;

import com.google.common.collect.ImmutableListMultimap;
import com.google.common.collect.Multimaps;
import com.google.common.graph.EndpointPair;
import com.google.common.graph.ImmutableValueGraph;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;
import javax.annotation.processing.Filer;
import javax.annotation.processing.Messager;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.Element;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import javax.tools.Diagnostic;
import javax.tools.FileObject;
import javax.tools.JavaFileObject;
import javax.tools.StandardLocation;

/** Emits {@code BazaarUtilsBootstrapPlan.java} and phase-clustered {@code META-INF/bazaarutils/module-graph.dot}. */
@NullMarked
final class BootstrapPlanEmitter {
    private static final int IMMUTABLE_LIST_MAX_FIXED_ARITY = BindingModel.CollectionKind.IMMUTABLE_LIST.maxFixedArity;

    private final Elements elements;
    private final Types types;
    private final Filer filer;
    private final Messager messager;

    BootstrapPlanEmitter(Elements elements, Types types, Filer filer, Messager messager) {
        this.elements = elements;
        this.types = types;
        this.filer = filer;
        this.messager = messager;
    }

    private record CollectionSummaryEntry(String erasedFqcn, TypeMirror erasedType, int maxCount) {}

    private record EmissionPlan(
            List<BindingModel.BindingNode> sorted,
            ImmutableListMultimap<BindingModel.Phase, BindingModel.BindingNode> byPhase,
            Map<BindingModel.BindingNode, List<BindingModel.ParamBinding>> bindingsByNode,
            Map<String, BindingModel.ClassBinding> classesByBinaryName,
            Map<BindingModel.BindingNode, String> varNames,
            Set<BindingModel.BindingNode> crossPhaseProviders,
            Map<String, Integer> stereotypeCounts,
            List<CollectionSummaryEntry> collectionSummaryEntries,
            JavaImportScope imports,
            boolean hasNullMarked,
            boolean hasNullable
    ) {}

    void emitBootstrapPlan(
            List<BindingModel.BindingNode> sorted,
            Map<BindingModel.BindingNode, List<BindingModel.ParamBinding>> bindingsByNode,
            Map<String, BindingModel.ClassBinding> classesByBinaryName,
            Collection<TypeElement> stereotypeTypes
    ) {
        EmissionPlan plan = buildEmissionPlan(sorted, bindingsByNode, classesByBinaryName);
        String source = renderPlanSource(plan);
        Element[] originating = collectOriginating(sorted, stereotypeTypes);

        try {
            JavaFileObject file = filer.createSourceFile(
                    BindingModel.BOOTSTRAP_PLAN_PACKAGE + "." + BindingModel.BOOTSTRAP_PLAN_NAME,
                    originating);
            try (Writer writer = file.openWriter()) {
                writer.write(source);
            }
        } catch (IOException exception) {
            messager.printMessage(
                    Diagnostic.Kind.ERROR,
                    "Failed to write " + BindingModel.BOOTSTRAP_PLAN_NAME + ": " + exception.getMessage());
        }
    }

    void emitModuleGraphDot(
            ImmutableValueGraph<BindingModel.BindingNode, BindingModel.EdgeKind> graph,
            List<BindingModel.BindingNode> sorted,
            Collection<TypeElement> stereotypeTypes
    ) {
        ImmutableListMultimap<BindingModel.Phase, BindingModel.BindingNode> byPhase = Multimaps.index(sorted, BindingModel.BindingNode::phase);
        StringBuilder dot = new StringBuilder();
        dot.append("digraph BazaarUtilsModules {\n");
        dot.append("    rankdir=LR;\n");

        for (BindingModel.Phase phase : BindingModel.Phase.values()) {
            List<BindingModel.BindingNode> phaseNodes = byPhase.get(phase);
            if (phaseNodes.isEmpty()) {
                continue;
            }

            dot.append("    subgraph cluster_").append(phase.name()).append(" {\n");
            dot.append("        label=\"").append(phase.name()).append("\";\n");
            for (BindingModel.BindingNode node : phaseNodes) {
                dot.append("        \"")
                        .append(AptUtils.escapeDotLabel(node.id()))
                        .append("\" [label=\"")
                        .append(AptUtils.escapeDotLabel(node.label()))
                        .append("\"];\n");
            }

            dot.append("    }\n");
        }

        for (EndpointPair<BindingModel.BindingNode> edge : graph.edges()) {
            BindingModel.EdgeKind kind = graph.edgeValueOrDefault(edge.source(), edge.target(), BindingModel.EdgeKind.INJECTION);
            dot.append("    \"")
                    .append(AptUtils.escapeDotLabel(edge.source().id()))
                    .append("\" -> \"")
                    .append(AptUtils.escapeDotLabel(edge.target().id()))
                    .append("\" [style=")
                    .append(kind.dotStyle)
                    .append("];\n");
        }

        dot.append("}\n");

        Element[] originating = collectOriginating(sorted, stereotypeTypes);
        try {
            FileObject resource = filer.createResource(
                    StandardLocation.CLASS_OUTPUT, "", "META-INF/bazaarutils/module-graph.dot", originating);
            try (Writer writer = resource.openWriter()) {
                writer.write(dot.toString());
            }
        } catch (IOException exception) {
            messager.printMessage(
                    Diagnostic.Kind.ERROR,
                    "Failed to write module-graph.dot: " + exception.getMessage());
        }
    }

    // ── Pass 1: Build EmissionPlan & Freeze Imports ───────────────────────────

    private EmissionPlan buildEmissionPlan(
            List<BindingModel.BindingNode> sorted,
            Map<BindingModel.BindingNode, List<BindingModel.ParamBinding>> bindingsByNode,
            Map<String, BindingModel.ClassBinding> classesByBinaryName
    ) {
        boolean hasNullMarked = elements.getTypeElement(AptUtils.JSPECIFY_NULL_MARKED) != null;
        boolean hasNullable = elements.getTypeElement(AptUtils.JSPECIFY_NULLABLE) != null;

        ImmutableListMultimap<BindingModel.Phase, BindingModel.BindingNode> byPhase = Multimaps.index(sorted, BindingModel.BindingNode::phase);
        Set<BindingModel.BindingNode> crossPhaseProviders = detectCrossPhaseProviders(sorted, bindingsByNode, classesByBinaryName);

        Map<String, Integer> stereotypeCounts = new TreeMap<>();
        boolean hasFieldBinding = false;
        for (BindingModel.BindingNode node : sorted) {
            if (node instanceof BindingModel.FieldBinding) {
                hasFieldBinding = true;
            }

            if (node.stereotypeName() != null) {
                stereotypeCounts.merge(node.stereotypeName(), 1, Integer::sum);
            }
        }

        List<CollectionSummaryEntry> summaryEntries = computeCollectionSummaryEntries(sorted, bindingsByNode);

        JavaImportScope imports = new JavaImportScope(BindingModel.BOOTSTRAP_PLAN_PACKAGE, elements, types);
        // Pre-register built-in names so colliding user types fall back to FQCNs instead of shadowing them.
        imports.registerFqcn("java.lang.String");
        imports.registerFqcn("java.lang.Integer");
        imports.registerFqcn("java.lang.Object");
        imports.registerFqcn("java.lang.Class");
        imports.registerFqcn(BindingModel.BOOTSTRAP_PLAN_PACKAGE + "." + BindingModel.BOOTSTRAP_PLAN_NAME);

        // Framework types always referenced by generated plan.
        imports.registerFqcn(BindingModel.BOOTSTRAP_SUMMARY_CLASS);
        imports.registerFqcn(BindingModel.INIT_PHASE_ENUM);
        imports.registerFqcn(BindingModel.MODULE_BOOTSTRAP_PLAN_CLASS);
        imports.registerFqcn(BindingModel.MODULE_ENTRY_CLASS);
        imports.registerFqcn(BindingModel.IMMUTABLE_LIST_CLASS);
        imports.registerFqcn(BindingModel.IMMUTABLE_MAP_CLASS);

        if (hasNullMarked) {
            imports.registerFqcn(AptUtils.JSPECIFY_NULL_MARKED);
        }

        if (hasNullable && !crossPhaseProviders.isEmpty()) {
            imports.registerFqcn(AptUtils.JSPECIFY_NULLABLE);
        }

        if (hasFieldBinding) {
            imports.registerFqcn(BindingModel.JAVA_UTIL_OBJECTS);
        }

        for (BindingModel.BindingNode node : sorted) {
            switch (node) {
                case BindingModel.ClassBinding classBinding -> {
                    imports.registerTypeElement(classBinding.element());
                    imports.registerType(classBinding.providedType());
                }
                case BindingModel.FieldBinding fieldBinding -> imports.registerTypeElement(fieldBinding.ownerType());
                case BindingModel.StaticMethodBinding methodBinding -> {
                    imports.registerTypeElement(methodBinding.ownerType());
                    imports.registerType(methodBinding.providedType());
                }
                case BindingModel.InstanceMethodBinding methodBinding -> imports.registerType(methodBinding.providedType());
            }

            for (BindingModel.ParamBinding binding : bindingsByNode.get(node)) {
                switch (binding) {
                    case BindingModel.SingleBinding _ -> {}
                    case BindingModel.CollectionBinding(var kind, var elementType, var providers) -> {
                        imports.registerFqcn(kind.fqcn);
                        if (!providers.isEmpty()) {
                            imports.registerType(elementType);
                        }
                    }
                    case BindingModel.ClassMapBinding(var baseType, var providers) -> {
                        imports.registerFqcn(BindingModel.IMMUTABLE_CLASS_TO_INSTANCE_MAP_CLASS);
                        if (providers.size() >= 2) {
                            imports.registerType(baseType);
                        }

                        for (BindingModel.BindingNode provider : providers) {
                            imports.registerType(types.erasure(provider.providedType()));
                        }
                    }
                    case BindingModel.OptionalBinding(_, _) -> imports.registerFqcn(BindingModel.JAVA_UTIL_OPTIONAL);
                }
            }
        }

        for (CollectionSummaryEntry entry : summaryEntries) {
            imports.registerType(entry.erasedType());
        }

        imports.freeze();

        Map<BindingModel.BindingNode, String> varNames = assignVariableNames(sorted, imports);

        return new EmissionPlan(
                sorted,
                byPhase,
                bindingsByNode,
                classesByBinaryName,
                varNames,
                crossPhaseProviders,
                stereotypeCounts,
                summaryEntries,
                imports,
                hasNullMarked,
                hasNullable
        );
    }

    private Set<BindingModel.BindingNode> detectCrossPhaseProviders(
            List<BindingModel.BindingNode> sorted,
            Map<BindingModel.BindingNode, List<BindingModel.ParamBinding>> bindingsByNode,
            Map<String, BindingModel.ClassBinding> classesByBinaryName
    ) {
        Set<BindingModel.BindingNode> crossPhaseProviders = new LinkedHashSet<>();
        for (BindingModel.BindingNode consumer : sorted) {
            if (consumer instanceof BindingModel.InstanceMethodBinding instanceMethod) {
                BindingModel.ClassBinding owner = classesByBinaryName.get(instanceMethod.ownerBinaryName());
                if (owner != null && owner.phase().ordinal() < consumer.phase().ordinal()) {
                    crossPhaseProviders.add(owner);
                }
            }

            for (BindingModel.ParamBinding binding : bindingsByNode.get(consumer)) {
                switch (binding) {
                    case BindingModel.SingleBinding(var provider) -> markCrossPhaseIfNeeded(provider, consumer, crossPhaseProviders);
                    case BindingModel.CollectionBinding(_, _, var providers) -> {
                        for (BindingModel.BindingNode provider : providers) {
                            markCrossPhaseIfNeeded(provider, consumer, crossPhaseProviders);
                        }
                    }
                    case BindingModel.ClassMapBinding(_, var providers) -> {
                        for (BindingModel.BindingNode provider : providers) {
                            markCrossPhaseIfNeeded(provider, consumer, crossPhaseProviders);
                        }
                    }
                    case BindingModel.OptionalBinding(_, var provider) -> {
                        if (provider != null) {
                            markCrossPhaseIfNeeded(provider, consumer, crossPhaseProviders);
                        }
                    }
                }
            }
        }

        return crossPhaseProviders;
    }

    private List<CollectionSummaryEntry> computeCollectionSummaryEntries(
            List<BindingModel.BindingNode> sorted,
            Map<BindingModel.BindingNode, List<BindingModel.ParamBinding>> bindingsByNode
    ) {
        Map<String, CollectionSummaryEntry> byErasedFqcn = new LinkedHashMap<>();
        for (BindingModel.BindingNode consumer : sorted) {
            for (BindingModel.ParamBinding binding : bindingsByNode.get(consumer)) {
                TypeMirror keyType;
                int count;
                switch (binding) {
                    case BindingModel.CollectionBinding(_, var elementType, var providers) -> {
                        keyType = elementType;
                        count = providers.size();
                    }
                    case BindingModel.ClassMapBinding(var baseType, var providers) -> {
                        keyType = baseType;
                        count = providers.size();
                    }
                    case BindingModel.SingleBinding _, BindingModel.OptionalBinding _ -> {
                        continue;
                    }
                }

                String erasedFqcn = AptUtils.renderErasedType(keyType, types);
                TypeMirror erasedType = types.erasure(keyType);
                byErasedFqcn.merge(
                        erasedFqcn,
                        new CollectionSummaryEntry(erasedFqcn, erasedType, count),
                        (existing, incoming) -> existing.maxCount() >= incoming.maxCount() ? existing : incoming
                );
            }
        }

        return byErasedFqcn.values().stream()
                .sorted(Comparator
                        .comparing((CollectionSummaryEntry entry) -> simpleNameOf(entry.erasedFqcn()))
                        .thenComparing(CollectionSummaryEntry::erasedFqcn))
                .toList();
    }

    // ── Pass 2: Render Java Source ────────────────────────────────────────────

    private String renderPlanSource(EmissionPlan plan) {
        JavaImportScope imports = plan.imports();
        StringBuilder source = new StringBuilder();
        source.append("package ").append(BindingModel.BOOTSTRAP_PLAN_PACKAGE).append(";\n\n");

        String importBlock = imports.emitImports();
        if (!importBlock.isEmpty()) {
            source.append(importBlock).append('\n');
        }

        source.append("/** Generated by BazaarUtilsModuleProcessor — do not edit manually. */\n");
        if (plan.hasNullMarked()) {
            source.append('@').append(imports.renderFqcn(AptUtils.JSPECIFY_NULL_MARKED)).append('\n');
        }

        source.append("public final class ").append(BindingModel.BOOTSTRAP_PLAN_NAME)
                .append(" implements ModuleBootstrapPlan {\n");
        appendSummaryConstant(source, plan);
        source.append('\n');

        if (!plan.crossPhaseProviders().isEmpty()) {
            for (BindingModel.BindingNode node : plan.sorted()) {
                if (!plan.crossPhaseProviders().contains(node)) {
                    continue;
                }

                String renderedType = plan.hasNullable()
                        ? imports.renderNullableType(node.providedType(), AptUtils.JSPECIFY_NULLABLE)
                        : imports.renderType(node.providedType());
                source.append("    private ")
                        .append(renderedType)
                        .append(' ')
                        .append(plan.varNames().get(node))
                        .append(";\n");
            }

            source.append('\n');
        }

        source.append("    @Override\n");
        source.append("    public BootstrapSummary summary() {\n");
        source.append("        return SUMMARY;\n");
        source.append("    }\n\n");
        source.append("    @Override\n");
        source.append("    public ImmutableList<ModuleEntry> createPhase(InitPhase phase) {\n");
        source.append("        return switch (phase) {\n");
        for (BindingModel.Phase phase : BindingModel.Phase.values()) {
            source.append("            case ").append(phase.name())
                    .append(" -> ").append(phase.factoryMethod).append("();\n");
        }

        source.append("        };\n");
        source.append("    }\n");

        for (BindingModel.Phase phase : BindingModel.Phase.values()) {
            appendPhaseMethod(source, plan, phase);
        }

        source.append("}\n");

        return source.toString();
    }

    private void appendSummaryConstant(StringBuilder source, EmissionPlan plan) {
        JavaImportScope imports = plan.imports();
        source.append("    private static final BootstrapSummary SUMMARY = new BootstrapSummary(\n");
        source.append("            ImmutableMap.<InitPhase, Integer>builderWithExpectedSize(")
                .append(BindingModel.Phase.values().length).append(")\n");
        for (BindingModel.Phase phase : BindingModel.Phase.values()) {
            source.append("                    .put(InitPhase.").append(phase.name()).append(", ")
                    .append(plan.byPhase().get(phase).size()).append(")\n");
        }

        source.append("                    .build(),\n");

        if (plan.stereotypeCounts().isEmpty()) {
            source.append("            ImmutableMap.of(),\n");
        } else {
            source.append("            ImmutableMap.<String, Integer>builderWithExpectedSize(")
                    .append(plan.stereotypeCounts().size()).append(")\n");
            for (var entry : plan.stereotypeCounts().entrySet()) {
                source.append("                    .put(\"").append(AptUtils.escapeJava(entry.getKey())).append("\", ")
                        .append(entry.getValue()).append(")\n");
            }

            source.append("                    .build(),\n");
        }

        if (plan.collectionSummaryEntries().isEmpty()) {
            source.append("            ImmutableMap.of()\n");
        } else {
            source.append("            ImmutableMap.<Class<?>, Integer>builderWithExpectedSize(")
                    .append(plan.collectionSummaryEntries().size()).append(")\n");
            for (CollectionSummaryEntry entry : plan.collectionSummaryEntries()) {
                source.append("                    .put(")
                        .append(imports.renderErasedType(entry.erasedType()))
                        .append(".class, ")
                        .append(entry.maxCount())
                        .append(")\n");
            }

            source.append("                    .build()\n");
        }

        source.append("    );\n");
    }

    private void appendPhaseMethod(StringBuilder source, EmissionPlan plan, BindingModel.Phase phase) {
        JavaImportScope imports = plan.imports();
        List<BindingModel.BindingNode> phaseNodes = plan.byPhase().get(phase);
        source.append("\n    private ImmutableList<ModuleEntry> ")
                .append(phase.factoryMethod).append("() {\n");
        if (phaseNodes.isEmpty()) {
            source.append("        return ImmutableList.of();\n");
            source.append("    }\n");

            return;
        }

        String objectsName = null;
        for (BindingModel.BindingNode node : phaseNodes) {
            if (node instanceof BindingModel.FieldBinding fieldBinding) {
                if (objectsName == null) {
                    objectsName = imports.renderFqcn(BindingModel.JAVA_UTIL_OBJECTS);
                }

                // Read static final field in its declared phase to trigger <clinit> deterministically.
                String ref = plan.varNames().get(fieldBinding);
                source.append("        ")
                        .append(objectsName)
                        .append(".requireNonNull(")
                        .append(ref)
                        .append(", \"Binding ")
                        .append(AptUtils.escapeJava(fieldBinding.id()))
                        .append(" was null\");\n");
                continue;
            }

            String varName = plan.varNames().get(node);
            boolean isCrossPhase = plan.crossPhaseProviders().contains(node);
            source.append("        ");
            if (isCrossPhase) {
                source.append("this.").append(varName);
            } else {
                source.append("final ").append(imports.renderType(node.providedType())).append(' ').append(varName);
            }

            source.append(" = ");
            switch (node) {
                case BindingModel.ClassBinding classBinding -> {
                    source.append("new ").append(imports.renderTypeElement(classBinding.element())).append('(');
                    appendArguments(source, plan, plan.bindingsByNode().get(node));
                    source.append(");\n");
                }
                case BindingModel.StaticMethodBinding methodBinding -> {
                    source.append(imports.renderTypeElement(methodBinding.ownerType()))
                            .append('.')
                            .append(methodBinding.methodName())
                            .append('(');
                    appendArguments(source, plan, plan.bindingsByNode().get(node));
                    source.append(");\n");
                }
                case BindingModel.InstanceMethodBinding methodBinding -> {
                    BindingModel.ClassBinding owner = plan.classesByBinaryName().get(methodBinding.ownerBinaryName());
                    String ownerRef = referenceExpr(owner, plan);
                    source.append(ownerRef)
                            .append('.')
                            .append(methodBinding.methodName())
                            .append('(');
                    appendArguments(source, plan, plan.bindingsByNode().get(node));
                    source.append(");\n");
                }
                case BindingModel.FieldBinding _ -> throw new AssertionError("handled above");
            }
        }

        List<BindingModel.BindingNode> moduleEntries = phaseNodes.stream()
                .filter(BindingModel.BindingNode::emitModuleEntry)
                .toList();

        if (moduleEntries.isEmpty()) {
            source.append("\n        return ImmutableList.of();\n");
        } else if (moduleEntries.size() <= IMMUTABLE_LIST_MAX_FIXED_ARITY) {
            source.append("\n        return ImmutableList.of(\n");
            for (int index = 0; index < moduleEntries.size(); index++) {
                BindingModel.BindingNode entry = moduleEntries.get(index);
                source.append("                ");
                appendModuleEntryExpr(source, entry, plan);
                source.append(index + 1 < moduleEntries.size() ? "," : "").append('\n');
            }

            source.append("        );\n");
        } else {
            source.append("\n        return ImmutableList.<ModuleEntry>builderWithExpectedSize(")
                    .append(moduleEntries.size()).append(")\n");
            for (BindingModel.BindingNode entry : moduleEntries) {
                source.append("                .add(");
                appendModuleEntryExpr(source, entry, plan);
                source.append(")\n");
            }

            source.append("                .build();\n");
        }

        source.append("    }\n");
    }

    private static void appendModuleEntryExpr(StringBuilder source, BindingModel.BindingNode entry, EmissionPlan plan) {
        String ref = referenceExpr(entry, plan);
        source.append("new ModuleEntry(")
                .append(ref)
                .append(", ")
                .append(entry.implementsOnModuleInit() ? ref : "null")
                .append(", ")
                .append(entry.hasEventBusSubscriptions())
                .append(')');
    }

    private void appendArguments(StringBuilder source, EmissionPlan plan, List<BindingModel.ParamBinding> bindings) {
        for (int index = 0; index < bindings.size(); index++) {
            if (index > 0) {
                source.append(", ");
            }

            switch (bindings.get(index)) {
                case BindingModel.SingleBinding(var provider) -> source.append(referenceExpr(provider, plan));
                case BindingModel.CollectionBinding(var kind, var elementType, var providers) ->
                        appendCollectionArgument(source, plan, kind, elementType, providers);
                case BindingModel.ClassMapBinding(var baseType, var providers) ->
                        appendClassMapArgument(source, plan, baseType, providers);
                case BindingModel.OptionalBinding(_, var provider) ->
                        appendOptionalArgument(source, plan, provider);
            }
        }
    }

    private void appendCollectionArgument(
            StringBuilder source,
            EmissionPlan plan,
            BindingModel.CollectionKind kind,
            TypeMirror elementType,
            List<BindingModel.BindingNode> providers
    ) {
        JavaImportScope imports = plan.imports();
        String kindName = imports.renderFqcn(kind.fqcn);
        if (providers.isEmpty()) {
            source.append(kindName).append(".of()");
            return;
        }

        String renderedElement = imports.renderType(elementType);
        int size = providers.size();
        if (size > kind.maxFixedArity && kind.usesExpectedSizeBuilder) {
            source.append(kindName).append(".<").append(renderedElement)
                    .append(">builderWithExpectedSize(").append(size).append(")\n");
            for (BindingModel.BindingNode provider : providers) {
                source.append("                .add(").append(referenceExpr(provider, plan)).append(")\n");
            }

            source.append("                .build()");

            return;
        }

        source.append(kindName).append(".<").append(renderedElement).append(">of(");
        if (size <= 2) {
            for (int index = 0; index < size; index++) {
                if (index > 0) {
                    source.append(", ");
                }

                source.append(referenceExpr(providers.get(index), plan));
            }

            source.append(')');
        } else {
            source.append('\n');
            for (int index = 0; index < size; index++) {
                source.append("                ")
                        .append(referenceExpr(providers.get(index), plan))
                        .append(index + 1 < size ? "," : "")
                        .append('\n');
            }

            source.append("        )");
        }
    }

    private void appendClassMapArgument(
            StringBuilder source,
            EmissionPlan plan,
            TypeMirror baseType,
            List<BindingModel.BindingNode> providers
    ) {
        JavaImportScope imports = plan.imports();
        String mapName = imports.renderFqcn(BindingModel.IMMUTABLE_CLASS_TO_INSTANCE_MAP_CLASS);
        int size = providers.size();
        if (size == 0) {
            source.append(mapName).append(".of()");
            return;
        }

        if (size == 1) {
            BindingModel.BindingNode provider = providers.getFirst();
            source.append(mapName)
                    .append(".of(")
                    .append(imports.renderErasedType(provider.providedType()))
                    .append(".class, ")
                    .append(referenceExpr(provider, plan))
                    .append(')');

            return;
        }

        String renderedBase = imports.renderType(baseType);
        source.append(mapName).append(".<").append(renderedBase).append(">builder()");
        if (size == 2) {
            for (BindingModel.BindingNode provider : providers) {
                source.append(".put(")
                        .append(imports.renderErasedType(provider.providedType()))
                        .append(".class, ")
                        .append(referenceExpr(provider, plan))
                        .append(')');
            }

            source.append(".build()");
        } else {
            source.append('\n');
            for (BindingModel.BindingNode provider : providers) {
                source.append("                .put(")
                        .append(imports.renderErasedType(provider.providedType()))
                        .append(".class, ")
                        .append(referenceExpr(provider, plan))
                        .append(")\n");
            }

            source.append("                .build()");
        }
    }

    private static void appendOptionalArgument(
            StringBuilder source,
            EmissionPlan plan,
            BindingModel.@Nullable BindingNode provider
    ) {
        String optionalName = plan.imports().renderFqcn(BindingModel.JAVA_UTIL_OPTIONAL);
        if (provider == null) {
            source.append(optionalName).append(".empty()");
        } else {
            source.append(optionalName).append(".of(").append(referenceExpr(provider, plan)).append(')');
        }
    }

    // ── Naming & Helpers ──────────────────────────────────────────────────────

    private static Map<BindingModel.BindingNode, String> assignVariableNames(List<BindingModel.BindingNode> sorted, JavaImportScope imports) {
        Map<BindingModel.BindingNode, String> varNames = new LinkedHashMap<>();
        Set<String> usedNames = new HashSet<>();

        for (BindingModel.BindingNode node : sorted) {
            if (node instanceof BindingModel.FieldBinding fieldBinding) {
                varNames.put(node, imports.renderTypeElement(fieldBinding.ownerType()) + "." + fieldBinding.fieldName());
                continue;
            }

            String base = switch (node) {
                case BindingModel.ClassBinding classBinding -> classBindingVarBase(classBinding.element());
                case BindingModel.StaticMethodBinding methodBinding -> methodBindingVarBase(methodBinding.methodName());
                case BindingModel.InstanceMethodBinding methodBinding -> methodBindingVarBase(methodBinding.methodName());
                case BindingModel.FieldBinding _ -> throw new AssertionError("handled above");
            };

            if (base.isEmpty()) {
                base = "binding";
            }

            if (!SourceVersion.isName(base)) {
                base = base + "Binding";
            }

            String candidate = base;
            int suffix = 2;
            while (!usedNames.add(candidate)) {
                candidate = base + suffix++;
            }

            varNames.put(node, candidate);
        }

        return varNames;
    }

    private static String classBindingVarBase(TypeElement typeElement) {
        List<String> parts = new ArrayList<>();
        Element current = typeElement;
        while (current instanceof TypeElement currentType) {
            parts.add(currentType.getSimpleName().toString());
            current = current.getEnclosingElement();
        }

        StringBuilder combined = new StringBuilder();
        for (String part : parts.reversed()) {
            combined.append(part);
        }

        return toLowerCamelCase(combined.toString());
    }

    private static String methodBindingVarBase(String methodName) {
        String stripped = stripPrefix(methodName, "provide");
        if (stripped.equals(methodName)) {
            stripped = stripPrefix(methodName, "create");
        }

        return toLowerCamelCase(stripped);
    }

    private static String stripPrefix(String name, String prefix) {
        if (name.startsWith(prefix) && name.length() > prefix.length() && Character.isUpperCase(name.charAt(prefix.length()))) {
            return name.substring(prefix.length());
        }

        return name;
    }

    private static String toLowerCamelCase(String input) {
        if (input.isEmpty() || Character.isLowerCase(input.charAt(0))) {
            return input;
        }

        int upperRun = 0;
        while (upperRun < input.length() && Character.isUpperCase(input.charAt(upperRun))) {
            upperRun++;
        }

        if (upperRun == input.length()) {
            return input.toLowerCase(Locale.ROOT);
        }

        int lowerCount = upperRun > 1 ? upperRun - 1 : 1;

        return input.substring(0, lowerCount).toLowerCase(Locale.ROOT) + input.substring(lowerCount);
    }

    private static void markCrossPhaseIfNeeded(
            BindingModel.BindingNode provider,
            BindingModel.BindingNode consumer,
            Set<BindingModel.BindingNode> crossPhaseProviders
    ) {
        if (provider instanceof BindingModel.FieldBinding) {
            return;
        }

        if (provider.phase().ordinal() < consumer.phase().ordinal()) {
            crossPhaseProviders.add(provider);
        }
    }

    private static String referenceExpr(BindingModel.BindingNode node, EmissionPlan plan) {
        String varName = plan.varNames().get(node);
        return plan.crossPhaseProviders().contains(node) ? "this." + varName : varName;
    }

    private static Element[] collectOriginating(List<BindingModel.BindingNode> sorted, Collection<TypeElement> stereotypeTypes) {
        return Stream.concat(
                        sorted.stream().map(BindingModel.BindingNode::element),
                        stereotypeTypes.stream().sorted(Comparator.comparing(type -> type.getQualifiedName().toString())))
                .distinct()
                .toArray(Element[]::new);
    }

    private static String simpleNameOf(String qualifiedName) {
        int lastDot = qualifiedName.lastIndexOf('.');
        return lastDot >= 0 ? qualifiedName.substring(lastDot + 1) : qualifiedName;
    }
}
