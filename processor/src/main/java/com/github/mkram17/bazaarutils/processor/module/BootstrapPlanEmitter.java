package com.github.mkram17.bazaarutils.processor.module;

import com.github.mkram17.bazaarutils.processor.common.AptUtils;
import com.github.mkram17.bazaarutils.processor.module.BindingModel.BindingNode;
import com.github.mkram17.bazaarutils.processor.module.BindingModel.ClassBinding;
import com.github.mkram17.bazaarutils.processor.module.BindingModel.FieldBinding;
import com.github.mkram17.bazaarutils.processor.module.BindingModel.InstanceMethodBinding;
import com.github.mkram17.bazaarutils.processor.module.BindingModel.ListBinding;
import com.github.mkram17.bazaarutils.processor.module.BindingModel.ParamBinding;
import com.github.mkram17.bazaarutils.processor.module.BindingModel.Phase;
import com.github.mkram17.bazaarutils.processor.module.BindingModel.SingleBinding;
import com.github.mkram17.bazaarutils.processor.module.BindingModel.StaticMethodBinding;
import com.google.common.graph.MutableGraph;

import javax.annotation.processing.Filer;
import javax.annotation.processing.Messager;
import javax.lang.model.element.Element;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import javax.tools.Diagnostic;
import javax.tools.FileObject;
import javax.tools.JavaFileObject;
import javax.tools.StandardLocation;

import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Emits {@code BazaarUtilsBootstrapPlan.java} and {@code META-INF/bazaarutils/module-graph.dot}. */
final class BootstrapPlanEmitter {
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

    void emitBootstrapPlan(
            List<BindingNode> sorted,
            Map<BindingNode, List<ParamBinding>> bindingsByNode,
            Map<String, ClassBinding> classesByBinaryName
    ) {
        boolean hasJetBrainsNotNull = elements.getTypeElement(AptUtils.JETBRAINS_NOT_NULL) != null;
        String notNull = hasJetBrainsNotNull ? "@NotNull " : "";

        Map<BindingNode, String> varNames = new LinkedHashMap<>();
        int moduleCounter = 0;
        int bindingCounter = 0;
        for (BindingNode node : sorted) {
            if (node instanceof FieldBinding fieldBinding) {
                varNames.put(node, fieldBinding.ownerQualifiedName() + "." + fieldBinding.fieldName());
            } else if (node instanceof ClassBinding) {
                varNames.put(node, "module" + moduleCounter++);
            } else {
                varNames.put(node, "binding" + bindingCounter++);
            }
        }

        Map<Phase, List<BindingNode>> byPhase = new EnumMap<>(Phase.class);
        for (Phase phase : Phase.values()) {
            byPhase.put(phase, new ArrayList<>());
        }

        for (BindingNode node : sorted) {
            byPhase.get(node.phase()).add(node);
        }

        // Only hoist non-constant instances/factory results consumed by a strictly later phase.
        Set<BindingNode> crossPhaseProviders = new LinkedHashSet<>();
        for (BindingNode consumer : sorted) {
            if (consumer instanceof InstanceMethodBinding instanceMethod) {
                ClassBinding owner = classesByBinaryName.get(instanceMethod.ownerBinaryName());
                if (owner != null && owner.phase().ordinal() < consumer.phase().ordinal()) {
                    crossPhaseProviders.add(owner);
                }
            }

            for (ParamBinding binding : bindingsByNode.get(consumer)) {
                switch (binding) {
                    case SingleBinding single -> markCrossPhaseIfNeeded(single.provider(), consumer, crossPhaseProviders);
                    case ListBinding list -> {
                        for (BindingNode provider : list.providers()) {
                            markCrossPhaseIfNeeded(provider, consumer, crossPhaseProviders);
                        }
                    }
                }
            }
        }

        StringBuilder source = new StringBuilder();
        source.append("package ").append(BindingModel.BOOTSTRAP_PLAN_PACKAGE).append(";\n\n");
        source.append("import ").append(BindingModel.BOOTSTRAP_SUMMARY_CLASS).append(";\n");
        source.append("import ").append(BindingModel.INIT_PHASE_ENUM).append(";\n");
        source.append("import ").append(BindingModel.MODULE_BOOTSTRAP_PLAN_CLASS).append(";\n");
        source.append("import ").append(BindingModel.MODULE_ENTRY_CLASS).append(";\n");
        source.append("import com.google.common.collect.ImmutableMap;\n");
        if (hasJetBrainsNotNull) {
            source.append("import ").append(AptUtils.JETBRAINS_NOT_NULL).append(";\n");
        }

        source.append("import java.util.List;\n\n");
        source.append("/** Generated by BazaarUtilsModuleProcessor — do not edit manually. */\n");
        source.append("public final class ").append(BindingModel.BOOTSTRAP_PLAN_NAME)
                .append(" implements ModuleBootstrapPlan {\n");
        appendSummaryConstant(source, sorted, byPhase, bindingsByNode);
        source.append("\n");

        if (!crossPhaseProviders.isEmpty()) {
            for (BindingNode node : sorted) {
                if (crossPhaseProviders.contains(node)) {
                    source.append("    private ")
                            .append(AptUtils.renderType(node.providedType(), types))
                            .append(" ")
                            .append(varNames.get(node))
                            .append(";\n");
                }
            }

            source.append("\n");
        }

        source.append("    @Override\n");
        source.append("    public ").append(notNull).append("BootstrapSummary summary() {\n");
        source.append("        return SUMMARY;\n");
        source.append("    }\n\n");
        source.append("    @Override\n");
        source.append("    public ").append(notNull).append("List<ModuleEntry> createPhase(")
                .append(notNull).append("InitPhase phase) {\n");
        source.append("        return switch (phase) {\n");
        for (Phase phase : Phase.values()) {
            source.append("            case ").append(phase.name()).append(" -> ").append(phase.factoryMethod).append("();\n");
        }

        source.append("        };\n");
        source.append("    }\n");

        for (Phase phase : Phase.values()) {
            List<BindingNode> phaseNodes = byPhase.get(phase);
            source.append("\n    private ").append(notNull).append("List<ModuleEntry> ")
                    .append(phase.factoryMethod).append("() {\n");
            if (phaseNodes.isEmpty()) {
                source.append("        return List.of();\n");
                source.append("    }\n");
                continue;
            }

            for (BindingNode node : phaseNodes) {
                if (node instanceof FieldBinding fieldBinding) {
                    // Read static final field in its declared phase to trigger <clinit> deterministically.
                    String ref = fieldBinding.ownerQualifiedName() + "." + fieldBinding.fieldName();
                    source.append("        if (")
                            .append(ref)
                            .append(" == null) throw new IllegalStateException(\"Binding ")
                            .append(AptUtils.escapeJava(fieldBinding.id()))
                            .append(" was null\");\n");
                    continue;
                }

                String varName = varNames.get(node);
                boolean isCrossPhase = crossPhaseProviders.contains(node);
                source.append("        ");
                if (isCrossPhase) {
                    source.append("this.").append(varName);
                } else {
                    source.append(AptUtils.renderType(node.providedType(), types)).append(" ").append(varName);
                }

                source.append(" = ");
                switch (node) {
                    case ClassBinding classBinding -> {
                        source.append("new ").append(classBinding.qualifiedSourceName()).append("(");
                        appendArguments(source, bindingsByNode.get(node), varNames, crossPhaseProviders);
                        source.append(");\n");
                    }
                    case StaticMethodBinding methodBinding -> {
                        source.append(methodBinding.ownerQualifiedName())
                                .append(".")
                                .append(methodBinding.methodName())
                                .append("(");
                        appendArguments(source, bindingsByNode.get(node), varNames, crossPhaseProviders);
                        source.append(");\n");
                    }
                    case InstanceMethodBinding methodBinding -> {
                        ClassBinding owner = classesByBinaryName.get(methodBinding.ownerBinaryName());
                        String ownerRef = referenceExpr(owner, varNames, crossPhaseProviders);
                        source.append(ownerRef)
                                .append(".")
                                .append(methodBinding.methodName())
                                .append("(");
                        appendArguments(source, bindingsByNode.get(node), varNames, crossPhaseProviders);
                        source.append(");\n");
                    }
                    case FieldBinding ignored -> throw new AssertionError("handled above");
                }
            }

            List<BindingNode> moduleEntries = phaseNodes.stream()
                    .filter(BindingNode::emitModuleEntry)
                    .toList();

            if (moduleEntries.isEmpty()) {
                source.append("\n        return List.of();\n");
            } else {
                source.append("\n        return List.of(\n");
                for (int index = 0; index < moduleEntries.size(); index++) {
                    BindingNode entry = moduleEntries.get(index);
                    String ref = referenceExpr(entry, varNames, crossPhaseProviders);
                    source.append("                new ModuleEntry(")
                            .append(ref)
                            .append(", ")
                            .append(entry.implementsOnModuleInit() ? ref : "null")
                            .append(", ")
                            .append(entry.hasEventBusSubscriptions())
                            .append(")")
                            .append(index + 1 < moduleEntries.size() ? "," : "")
                            .append("\n");
                }

                source.append("        );\n");
            }

            source.append("    }\n");
        }

        source.append("}\n");

        Element[] originating = sorted.stream().map(BindingNode::element).toArray(Element[]::new);
        try {
            JavaFileObject file = filer.createSourceFile(
                    BindingModel.BOOTSTRAP_PLAN_PACKAGE + "." + BindingModel.BOOTSTRAP_PLAN_NAME,
                    originating);
            try (Writer writer = file.openWriter()) {
                writer.write(source.toString());
            }
        } catch (IOException exception) {
            messager.printMessage(
                    Diagnostic.Kind.ERROR,
                    "Failed to write " + BindingModel.BOOTSTRAP_PLAN_NAME + ": " + exception.getMessage());
        }
    }

    void emitModuleGraphDot(MutableGraph<BindingNode> graph, List<BindingNode> sorted) {
        StringBuilder dot = new StringBuilder();
        dot.append("digraph BazaarUtilsModules {\n");
        dot.append("    rankdir=LR;\n");
        for (BindingNode node : sorted) {
            dot.append("    \"")
                    .append(AptUtils.escapeDotLabel(node.id()))
                    .append("\" [label=\"")
                    .append(AptUtils.escapeDotLabel(node.label()))
                    .append("\"];\n");
        }

        for (var edge : graph.edges()) {
            dot.append("    \"")
                    .append(AptUtils.escapeDotLabel(edge.nodeU().id()))
                    .append("\" -> \"")
                    .append(AptUtils.escapeDotLabel(edge.nodeV().id()))
                    .append("\";\n");
        }

        dot.append("}\n");

        Element[] originating = sorted.stream().map(BindingNode::element).toArray(Element[]::new);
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

    private void appendSummaryConstant(
            StringBuilder source,
            List<BindingNode> sorted,
            Map<Phase, List<BindingNode>> byPhase,
            Map<BindingNode, List<ParamBinding>> bindingsByNode
    ) {
        Map<String, Integer> stereotypeCounts = new TreeMap<>();
        for (BindingNode node : sorted) {
            if (node.stereotypeName() != null) {
                stereotypeCounts.merge(node.stereotypeName(), 1, Integer::sum);
            }
        }

        Map<String, Integer> listCountsByErasedFqcn = new LinkedHashMap<>();
        for (BindingNode consumer : sorted) {
            for (ParamBinding binding : bindingsByNode.get(consumer)) {
                if (binding instanceof ListBinding listBinding) {
                    String erasedFqcn = AptUtils.renderErasedType(listBinding.elementType(), types);
                    listCountsByErasedFqcn.merge(erasedFqcn, listBinding.providers().size(), Math::max);
                }
            }
        }

        List<Map.Entry<String, Integer>> sortedListCounts = listCountsByErasedFqcn.entrySet().stream()
                .sorted(Comparator
                        .comparing((Map.Entry<String, Integer> entry) -> simpleNameOf(entry.getKey()))
                        .thenComparing(Map.Entry::getKey))
                .toList();

        source.append("    private static final BootstrapSummary SUMMARY = new BootstrapSummary(\n");
        source.append("            ImmutableMap.<InitPhase, Integer>builder()\n");
        for (Phase phase : Phase.values()) {
            source.append("                    .put(InitPhase.").append(phase.name()).append(", ")
                    .append(byPhase.get(phase).size()).append(")\n");
        }

        source.append("                    .build(),\n");

        if (stereotypeCounts.isEmpty()) {
            source.append("            ImmutableMap.of(),\n");
        } else {
            source.append("            ImmutableMap.<String, Integer>builder()\n");
            for (var entry : stereotypeCounts.entrySet()) {
                source.append("                    .put(\"").append(AptUtils.escapeJava(entry.getKey())).append("\", ")
                        .append(entry.getValue()).append(")\n");
            }

            source.append("                    .build(),\n");
        }

        if (sortedListCounts.isEmpty()) {
            source.append("            ImmutableMap.of()\n");
        } else {
            source.append("            ImmutableMap.<Class<?>, Integer>builder()\n");
            for (var entry : sortedListCounts) {
                source.append("                    .put(").append(entry.getKey()).append(".class, ")
                        .append(entry.getValue()).append(")\n");
            }

            source.append("                    .build()\n");
        }

        source.append("    );\n");
    }

    private static String simpleNameOf(String qualifiedName) {
        int lastDot = qualifiedName.lastIndexOf('.');
        return lastDot >= 0 ? qualifiedName.substring(lastDot + 1) : qualifiedName;
    }

    private static void markCrossPhaseIfNeeded(
            BindingNode provider,
            BindingNode consumer,
            Set<BindingNode> crossPhaseProviders
    ) {
        if (provider instanceof FieldBinding) {
            return;
        }

        if (provider.phase().ordinal() < consumer.phase().ordinal()) {
            crossPhaseProviders.add(provider);
        }
    }

    private void appendArguments(
            StringBuilder source,
            List<ParamBinding> bindings,
            Map<BindingNode, String> varNames,
            Set<BindingNode> crossPhaseProviders
    ) {
        for (int index = 0; index < bindings.size(); index++) {
            if (index > 0) {
                source.append(", ");
            }

            ParamBinding binding = bindings.get(index);
            switch (binding) {
                case SingleBinding single -> source.append(referenceExpr(single.provider(), varNames, crossPhaseProviders));
                case ListBinding list -> {
                    if (list.providers().isEmpty()) {
                        source.append("List.of()");
                    } else {
                        source.append("List.<")
                                .append(AptUtils.renderType(list.elementType(), types))
                                .append(">of(");
                        for (int providerIndex = 0; providerIndex < list.providers().size(); providerIndex++) {
                            if (providerIndex > 0) {
                                source.append(", ");
                            }

                            source.append(referenceExpr(list.providers().get(providerIndex), varNames, crossPhaseProviders));
                        }

                        source.append(")");
                    }
                }
            }
        }
    }

    private static String referenceExpr(
            BindingNode node,
            Map<BindingNode, String> varNames,
            Set<BindingNode> crossPhaseProviders
    ) {
        String varName = varNames.get(node);

        return crossPhaseProviders.contains(node) ? "this." + varName : varName;
    }
}
