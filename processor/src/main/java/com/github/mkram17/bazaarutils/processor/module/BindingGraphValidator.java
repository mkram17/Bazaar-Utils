package com.github.mkram17.bazaarutils.processor.module;

import com.github.mkram17.bazaarutils.processor.common.AptUtils;
import com.github.mkram17.bazaarutils.processor.common.TarjanScc;
import com.github.mkram17.bazaarutils.processor.module.BindingModel.BindingNode;
import com.github.mkram17.bazaarutils.processor.module.BindingModel.ClassBinding;
import com.github.mkram17.bazaarutils.processor.module.BindingModel.ClassMapBinding;
import com.github.mkram17.bazaarutils.processor.module.BindingModel.EdgeKind;
import com.github.mkram17.bazaarutils.processor.module.BindingModel.ParamBinding;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableListMultimap;
import com.google.common.collect.Multimaps;
import com.google.common.graph.ElementOrder;
import com.google.common.graph.EndpointPair;
import com.google.common.graph.Graph;
import com.google.common.graph.GraphBuilder;
import com.google.common.graph.Graphs;
import com.google.common.graph.ImmutableGraph;
import com.google.common.graph.MutableGraph;
import com.google.common.graph.ValueGraph;
import org.jspecify.annotations.NullMarked;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.PriorityQueue;
import java.util.Set;
import javax.annotation.processing.Messager;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.util.Types;
import javax.tools.Diagnostic;

/** Guava {@link ValueGraph} validation (reifiability, unified Kahn/Tarjan SCC, phase monotonicity, warnings). */
@NullMarked
final class BindingGraphValidator {
    private static final Comparator<EndpointPair<BindingNode>> EDGE_ORDER = Comparator
            .<EndpointPair<BindingNode>, BindingNode>comparing(EndpointPair::target, BindingModel.BINDING_ORDER)
            .thenComparing(EndpointPair::source, BindingModel.BINDING_ORDER);

    private final Messager messager;

    BindingGraphValidator(Messager messager) {
        this.messager = messager;
    }

    boolean validateClassMapKeys(Map<BindingNode, List<ParamBinding>> bindingsByNode, Types types) {
        boolean violated = false;
        for (var entry : bindingsByNode.entrySet()) {
            BindingNode consumer = entry.getKey();
            for (ParamBinding binding : entry.getValue()) {
                if (!(binding instanceof ClassMapBinding(_, var providers))) {
                    continue;
                }

                for (BindingNode provider : providers) {
                    if (provider.providedType() instanceof DeclaredType declared
                            && !declared.getTypeArguments().isEmpty()) {
                        messager.printMessage(
                                Diagnostic.Kind.ERROR,
                                "ImmutableClassToInstanceMap binding on " + consumer.id()
                                        + " cannot use parameterized provider " + provider.id()
                                        + " (" + AptUtils.renderType(provider.providedType(), types)
                                        + "); keys must be non-generic reifiable types",
                                consumer.element());
                        violated = true;
                    }
                }

                ImmutableListMultimap<String, BindingNode> byKey = Multimaps.index(
                        providers,
                        provider -> AptUtils.renderErasedType(provider.providedType(), types));
                for (var keyEntry : byKey.asMap().entrySet()) {
                    if (keyEntry.getValue().size() <= 1) {
                        continue;
                    }

                    String ids = keyEntry.getValue().stream()
                            .map(BindingNode::id)
                            .sorted()
                            .reduce((first, second) -> first + ", " + second)
                            .orElse("");
                    messager.printMessage(
                            Diagnostic.Kind.ERROR,
                            "ImmutableClassToInstanceMap key collision for " + keyEntry.getKey()
                                    + " on " + consumer.id() + ": " + ids,
                            consumer.element());
                    violated = true;
                }
            }
        }

        return violated;
    }

    /**
     * Runs Kahn's topological sort once. If all nodes are ordered, returns the deterministic
     * topological list; otherwise prunes acyclic prefixes via {@link Graphs#inducedSubgraph},
     * runs Tarjan SCC on the cyclic core, and reports deterministic shortest dependency cycles.
     */
    Optional<ImmutableList<BindingNode>> sortOrReportCycles(ValueGraph<BindingNode, EdgeKind> graph) {
        Map<BindingNode, Integer> remainingInDegree = new HashMap<>(graph.nodes().size());
        PriorityQueue<BindingNode> ready = new PriorityQueue<>(BindingModel.BINDING_ORDER);

        for (BindingNode node : graph.nodes()) {
            int degree = graph.inDegree(node);
            remainingInDegree.put(node, degree);
            if (degree == 0) {
                ready.add(node);
            }
        }

        List<BindingNode> sorted = new ArrayList<>(graph.nodes().size());
        while (!ready.isEmpty()) {
            BindingNode current = ready.poll();
            sorted.add(current);
            for (BindingNode successor : graph.successors(current)) {
                int updated = remainingInDegree.merge(successor, -1, Integer::sum);
                if (updated == 0) {
                    ready.add(successor);
                }
            }
        }

        if (sorted.size() == graph.nodes().size()) {
            return Optional.of(ImmutableList.copyOf(sorted));
        }

        Set<BindingNode> remainingNodes = new LinkedHashSet<>(graph.nodes());
        sorted.forEach(remainingNodes::remove);
        MutableGraph<BindingNode> cyclicCore = Graphs.inducedSubgraph(graph.asGraph(), remainingNodes);
        reportCycles(cyclicCore);
        return Optional.empty();
    }

    boolean checkTransitivePhaseMonotonicity(ValueGraph<BindingNode, EdgeKind> graph) {
        boolean violated = false;
        for (EndpointPair<BindingNode> edge : graph.edges().stream().sorted(EDGE_ORDER).toList()) {
            BindingNode provider = edge.source();
            BindingNode consumer = edge.target();
            if (provider.phase().ordinal() > consumer.phase().ordinal()) {
                messager.printMessage(
                        Diagnostic.Kind.ERROR,
                        "Phase ordering violation: " + consumer.id()
                                + " (" + consumer.phase().name() + ") depends on "
                                + provider.id() + " (" + provider.phase().name() + ")",
                        consumer.element());
                violated = true;
            }
        }

        return violated;
    }

    void warnRedundantDependsOn(ValueGraph<BindingNode, EdgeKind> graph) {
        List<EndpointPair<BindingNode>> directRedundant = new ArrayList<>();
        List<EndpointPair<BindingNode>> explicitOnly = new ArrayList<>();

        for (EndpointPair<BindingNode> edge : graph.edges().stream().sorted(EDGE_ORDER).toList()) {
            EdgeKind kind = graph.edgeValueOrDefault(edge.source(), edge.target(), EdgeKind.INJECTION);
            if (kind == EdgeKind.INJECTION_AND_EXPLICIT) {
                directRedundant.add(edge);
            } else if (kind == EdgeKind.EXPLICIT_DEPENDS_ON) {
                explicitOnly.add(edge);
            }
        }

        for (EndpointPair<BindingNode> edge : directRedundant) {
            messager.printMessage(
                    Diagnostic.Kind.WARNING,
                    "Redundant dependsOn entry " + edge.source().id()
                            + " on " + edge.target().id()
                            + ": already directly ordered by constructor/parameter injection",
                    edge.target().element());
        }

        if (explicitOnly.isEmpty()) {
            return;
        }

        ImmutableGraph.Builder<BindingNode> builder = GraphBuilder.directed()
                .allowsSelfLoops(false)
                .nodeOrder(ElementOrder.sorted(BindingModel.BINDING_ORDER))
                .immutable();
        for (BindingNode node : graph.nodes()) {
            builder.addNode(node);
        }

        for (EndpointPair<BindingNode> edge : graph.edges()) {
            EdgeKind kind = graph.edgeValueOrDefault(edge.source(), edge.target(), EdgeKind.INJECTION);
            if (kind.structural) {
                builder.putEdge(edge.source(), edge.target());
            }
        }

        ImmutableGraph<BindingNode> structuralGraph = builder.build();
        Map<BindingNode, Set<BindingNode>> reachableCache = new HashMap<>();

        for (EndpointPair<BindingNode> edge : explicitOnly) {
            BindingNode target = edge.source();
            BindingNode consumer = edge.target();
            Set<BindingNode> reachable = reachableCache.computeIfAbsent(
                    target,
                    node -> Graphs.reachableNodes(structuralGraph, node));
            if (reachable.contains(consumer)) {
                messager.printMessage(
                        Diagnostic.Kind.WARNING,
                        "Redundant dependsOn entry " + target.id()
                                + " on " + consumer.id()
                                + ": already transitively ordered by constructor/parameter injection",
                        consumer.element());
            }
        }
    }

    void warnDeadBindings(ValueGraph<BindingNode, EdgeKind> graph) {
        for (BindingNode node : graph.nodes()) {
            if (!(node instanceof ClassBinding) && !node.emitModuleEntry() && graph.outDegree(node) == 0) {
                messager.printMessage(
                        Diagnostic.Kind.WARNING,
                        "Dead @BazaarUtilsBinding " + node.id()
                                + ": never injected and has no OnModuleInit or @Subscription hook",
                        node.element());
            }
        }
    }

    // ── Cycle Reporting ───────────────────────────────────────────────────────

    private void reportCycles(Graph<BindingNode> cyclicCore) {
        List<List<BindingNode>> sccs = TarjanScc.compute(cyclicCore, BindingModel.BINDING_ORDER).stream()
                .filter(component -> component.size() > 1)
                .toList();

        for (List<BindingNode> scc : sccs) {
            Set<BindingNode> sccSet = Set.copyOf(scc);
            // Traverse predecessors so reported cycle matches "consumer depends on provider" direction.
            List<BindingNode> cycle = findMinimalDependencyCycle(cyclicCore, scc.getFirst(), sccSet);
            String path = cycle.stream()
                    .map(BindingNode::id)
                    .reduce((first, second) -> first + " -> " + second)
                    .orElse("");
            messager.printMessage(
                    Diagnostic.Kind.ERROR,
                    "Circular @BazaarUtilsBinding dependency detected: " + path,
                    cycle.getFirst().element());
        }
    }

    private static List<BindingNode> findMinimalDependencyCycle(
            Graph<BindingNode> graph,
            BindingNode start,
            Set<BindingNode> sccSet
    ) {
        Deque<BindingNode> queue = new ArrayDeque<>();
        Map<BindingNode, BindingNode> parent = new HashMap<>();
        queue.add(start);
        parent.put(start, start);

        while (!queue.isEmpty()) {
            BindingNode current = queue.poll();
            List<BindingNode> orderedDeps = graph.predecessors(current).stream()
                    .sorted(BindingModel.BINDING_ORDER)
                    .toList();
            for (BindingNode dependency : orderedDeps) {
                if (!sccSet.contains(dependency)) {
                    continue;
                }

                if (dependency.equals(start)) {
                    List<BindingNode> cycle = new ArrayList<>();
                    cycle.add(start);
                    BindingNode cursor = current;
                    while (!cursor.equals(start)) {
                        cycle.add(cursor);
                        cursor = parent.get(cursor);
                    }

                    cycle.add(start);
                    return cycle.reversed();
                }

                if (!parent.containsKey(dependency)) {
                    parent.put(dependency, current);
                    queue.add(dependency);
                }
            }
        }

        return List.of(start, start);
    }
}
