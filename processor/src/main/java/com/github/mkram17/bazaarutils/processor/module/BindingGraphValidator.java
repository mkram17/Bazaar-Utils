package com.github.mkram17.bazaarutils.processor.module;

import com.github.mkram17.bazaarutils.processor.module.BindingModel.BindingNode;
import com.github.mkram17.bazaarutils.processor.module.BindingModel.ExplicitDependency;
import com.google.common.graph.EndpointPair;
import com.google.common.graph.Graphs;
import com.google.common.graph.MutableGraph;
import org.jspecify.annotations.NullMarked;

import javax.annotation.processing.Messager;
import javax.tools.Diagnostic;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/** Guava DAG validation (Tarjan SCC cycles, transitive phase monotonicity, redundant edges) and Kahn sort. */
@NullMarked
final class BindingGraphValidator {
    private final Messager messager;

    BindingGraphValidator(Messager messager) {
        this.messager = messager;
    }

    void reportCycles(MutableGraph<BindingNode> graph) {
        List<List<BindingNode>> sccs = tarjanStronglyConnectedComponents(graph);
        for (List<BindingNode> scc : sccs) {
            if (scc.size() <= 1) {
                continue;
            }

            Set<BindingNode> sccSet = new HashSet<>(scc);

            // Traverse predecessors so reported cycle matches "consumer depends on provider" direction.
            List<BindingNode> cycle = findMinimalDependencyCycle(graph, scc.getFirst(), sccSet);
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

    boolean checkTransitivePhaseMonotonicity(MutableGraph<BindingNode> fullGraph) {
        boolean violated = false;
        Comparator<EndpointPair<BindingNode>> edgeOrder = Comparator
                .<EndpointPair<BindingNode>, BindingNode>comparing(EndpointPair::target, BindingModel.BINDING_ORDER)
                .thenComparing(EndpointPair::source, BindingModel.BINDING_ORDER);

        for (EndpointPair<BindingNode> edge : fullGraph.edges().stream().sorted(edgeOrder).toList()) {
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

    void warnRedundantDependsOn(
            MutableGraph<BindingNode> ctorOnlyGraph,
            List<ExplicitDependency> explicitDeps
    ) {
        if (explicitDeps.isEmpty()) {
            return;
        }

        Map<BindingNode, Set<BindingNode>> reachableCache = new HashMap<>();
        for (ExplicitDependency dep : explicitDeps) {
            Set<BindingNode> reachable = reachableCache.computeIfAbsent(
                    dep.target(),
                    target -> Graphs.reachableNodes(ctorOnlyGraph, target));
            if (reachable.contains(dep.consumer())) {
                messager.printMessage(
                        Diagnostic.Kind.WARNING,
                        "Redundant dependsOn entry " + dep.target().id()
                                + " on " + dep.consumer().id()
                                + ": already transitively ordered by constructor/parameter injection",
                        dep.consumer().element());
            }
        }
    }

    List<BindingNode> deterministicTopologicalSort(MutableGraph<BindingNode> graph) {
        Map<BindingNode, Integer> remainingInDegree = new HashMap<>();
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

        if (sorted.size() != graph.nodes().size()) {
            throw new IllegalStateException(
                    "Topological sort produced " + sorted.size() + " of " + graph.nodes().size() + " nodes");
        }

        return sorted;
    }

    private List<List<BindingNode>> tarjanStronglyConnectedComponents(MutableGraph<BindingNode> graph) {
        Map<BindingNode, Integer> indexMap = new HashMap<>();
        Map<BindingNode, Integer> lowLinkMap = new HashMap<>();
        Deque<BindingNode> stack = new ArrayDeque<>();
        Set<BindingNode> onStack = new HashSet<>();
        List<List<BindingNode>> components = new ArrayList<>();
        int[] nextIndex = {0};

        List<BindingNode> orderedNodes = graph.nodes().stream().sorted(BindingModel.BINDING_ORDER).toList();
        for (BindingNode node : orderedNodes) {
            if (!indexMap.containsKey(node)) {
                tarjanStrongConnect(node, graph, indexMap, lowLinkMap, stack, onStack, components, nextIndex);
            }
        }

        return components;
    }

    private void tarjanStrongConnect(
            BindingNode node,
            MutableGraph<BindingNode> graph,
            Map<BindingNode, Integer> indexMap,
            Map<BindingNode, Integer> lowLinkMap,
            Deque<BindingNode> stack,
            Set<BindingNode> onStack,
            List<List<BindingNode>> components,
            int[] nextIndex
    ) {
        int currentIndex = nextIndex[0]++;
        indexMap.put(node, currentIndex);
        lowLinkMap.put(node, currentIndex);
        stack.push(node);
        onStack.add(node);

        for (BindingNode neighbor : graph.successors(node).stream().sorted(BindingModel.BINDING_ORDER).toList()) {
            if (!indexMap.containsKey(neighbor)) {
                tarjanStrongConnect(neighbor, graph, indexMap, lowLinkMap, stack, onStack, components, nextIndex);
                lowLinkMap.put(node, Math.min(lowLinkMap.get(node), lowLinkMap.get(neighbor)));
            } else if (onStack.contains(neighbor)) {
                lowLinkMap.put(node, Math.min(lowLinkMap.get(node), indexMap.get(neighbor)));
            }
        }

        if (lowLinkMap.get(node).intValue() == indexMap.get(node).intValue()) {
            List<BindingNode> component = new ArrayList<>();
            BindingNode member;
            do {
                member = stack.pop();
                onStack.remove(member);
                component.add(member);
            } while (!member.equals(node));
            component.sort(BindingModel.BINDING_ORDER);
            components.add(component);
        }
    }

    private List<BindingNode> findMinimalDependencyCycle(
            MutableGraph<BindingNode> graph,
            BindingNode start,
            Set<BindingNode> sccSet
    ) {
        Deque<List<BindingNode>> queue = new ArrayDeque<>();
        Set<BindingNode> visited = new HashSet<>();
        queue.add(List.of(start));
        visited.add(start);

        while (!queue.isEmpty()) {
            List<BindingNode> path = queue.poll();
            BindingNode last = path.getLast();
            for (BindingNode dependency : graph.predecessors(last).stream().sorted(BindingModel.BINDING_ORDER).toList()) {
                if (!sccSet.contains(dependency)) {
                    continue;
                }

                if (dependency.equals(start)) {
                    List<BindingNode> cycle = new ArrayList<>(path);
                    cycle.add(start);

                    return cycle;
                }

                if (visited.add(dependency)) {
                    List<BindingNode> nextPath = new ArrayList<>(path);
                    nextPath.add(dependency);
                    queue.add(nextPath);
                }
            }
        }

        return List.of(start, start);
    }
}
