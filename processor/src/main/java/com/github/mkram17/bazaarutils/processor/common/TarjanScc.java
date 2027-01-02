package com.github.mkram17.bazaarutils.processor.common;

import com.google.common.graph.Graph;
import org.jspecify.annotations.NullMarked;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Deterministic {@code O(V + E)} Tarjan Strongly Connected Components helper shared across
 * {@code :processor} graph validators and dependency analyzers.
 */
@NullMarked
public final class TarjanScc<N> {
    private final Graph<N> graph;
    private final Comparator<N> nodeOrder;
    private final Map<N, Integer> indexMap = new HashMap<>();
    private final Map<N, Integer> lowLinkMap = new HashMap<>();
    private final Deque<N> stack = new ArrayDeque<>();
    private final Set<N> onStack = new HashSet<>();
    private final List<List<N>> components = new ArrayList<>();
    private int nextIndex;

    private TarjanScc(Graph<N> graph, Comparator<N> nodeOrder) {
        this.graph = graph;
        this.nodeOrder = nodeOrder;
    }

    /**
     * Computes all strongly connected components of {@code graph}. Each SCC is sorted internally
     * by {@code nodeOrder}, and the returned list of SCCs is sorted canonically by each
     * component's smallest member under {@code nodeOrder}.
     */
    public static <N> List<List<N>> compute(Graph<N> graph, Comparator<N> nodeOrder) {
        return new TarjanScc<>(graph, nodeOrder).run();
    }

    /**
     * Maps every node in {@code graph} to its canonical integer SCC index in {@code O(V + E)}
     * time and {@code O(V)} space. Two nodes share an ID if and only if they belong to the same
     * strongly connected component.
     */
    public static <N> Map<N, Integer> componentIds(Graph<N> graph, Comparator<N> nodeOrder) {
        List<List<N>> sccs = compute(graph, nodeOrder);
        Map<N, Integer> ids = new LinkedHashMap<>(graph.nodes().size());
        for (int index = 0; index < sccs.size(); index++) {
            for (N node : sccs.get(index)) {
                ids.put(node, index);
            }
        }

        return ids;
    }

    private List<List<N>> run() {
        List<N> orderedNodes = graph.nodes().stream().sorted(nodeOrder).toList();
        for (N node : orderedNodes) {
            if (!indexMap.containsKey(node)) {
                strongConnect(node);
            }
        }

        components.sort(Comparator.comparing(List::getFirst, nodeOrder));
        return List.copyOf(components);
    }

    private void strongConnect(N node) {
        int currentIndex = nextIndex++;
        indexMap.put(node, currentIndex);
        lowLinkMap.put(node, currentIndex);
        stack.push(node);
        onStack.add(node);

        List<N> orderedSuccessors = graph.successors(node).stream().sorted(nodeOrder).toList();
        for (N neighbor : orderedSuccessors) {
            if (!indexMap.containsKey(neighbor)) {
                strongConnect(neighbor);
                lowLinkMap.put(node, Math.min(lowLinkMap.get(node), lowLinkMap.get(neighbor)));
            } else if (onStack.contains(neighbor)) {
                lowLinkMap.put(node, Math.min(lowLinkMap.get(node), indexMap.get(neighbor)));
            }
        }

        if (lowLinkMap.get(node).intValue() == indexMap.get(node).intValue()) {
            List<N> component = new ArrayList<>();
            N member;
            do {
                member = stack.pop();
                onStack.remove(member);
                component.add(member);
            } while (!member.equals(node));

            component.sort(nodeOrder);
            components.add(List.copyOf(component));
        }
    }
}
