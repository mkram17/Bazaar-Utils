package com.github.mkram17.bazaarutils.processor.module;

import com.github.mkram17.bazaarutils.processor.module.BindingModel.BindingNode;
import com.github.mkram17.bazaarutils.processor.module.BindingModel.BindingSpec;
import com.github.mkram17.bazaarutils.processor.module.BindingModel.ClassBinding;
import com.github.mkram17.bazaarutils.processor.module.BindingModel.ExplicitDependency;
import com.github.mkram17.bazaarutils.processor.module.BindingModel.FieldBinding;
import com.github.mkram17.bazaarutils.processor.module.BindingModel.InstanceMethodBinding;
import com.github.mkram17.bazaarutils.processor.module.BindingModel.ListBinding;
import com.github.mkram17.bazaarutils.processor.module.BindingModel.ParamBinding;
import com.github.mkram17.bazaarutils.processor.module.BindingModel.ResolvedBindingAnnotation;
import com.github.mkram17.bazaarutils.processor.module.BindingModel.SingleBinding;
import com.github.mkram17.bazaarutils.processor.module.BindingModel.StaticMethodBinding;
import com.google.common.graph.GraphBuilder;
import com.google.common.graph.Graphs;
import com.google.common.graph.MutableGraph;
import org.jspecify.annotations.NullMarked;

import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.Messager;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.annotation.processing.SupportedSourceVersion;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import javax.tools.Diagnostic;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Compile-time annotation processor for {@code @BazaarUtilsBinding} and any stereotype annotation
 * meta-annotated with it across classes, {@code public static final} fields, and factory methods.
 */
@NullMarked
@SupportedSourceVersion(SourceVersion.RELEASE_25)
public final class BazaarUtilsModuleProcessor extends AbstractProcessor {
    @SuppressWarnings("NotNullFieldNotInitialized")
    private Elements elements;
    @SuppressWarnings("NotNullFieldNotInitialized")
    private Types types;
    @SuppressWarnings("NotNullFieldNotInitialized")
    private Messager messager;
    @SuppressWarnings("NotNullFieldNotInitialized")
    private BindingExtractor extractor;
    @SuppressWarnings("NotNullFieldNotInitialized")
    private BindingGraphValidator validator;
    @SuppressWarnings("NotNullFieldNotInitialized")
    private BootstrapPlanEmitter emitter;
    private boolean bindingsEmitted;

    @Override
    public synchronized void init(ProcessingEnvironment processingEnv) {
        super.init(processingEnv);
        this.elements = processingEnv.getElementUtils();
        this.types = processingEnv.getTypeUtils();
        this.messager = processingEnv.getMessager();
        this.extractor = new BindingExtractor(this.elements, this.types, this.messager);
        this.validator = new BindingGraphValidator(this.messager);
        this.emitter = new BootstrapPlanEmitter(this.elements, this.types, processingEnv.getFiler(), this.messager);
    }

    @Override
    public Set<String> getSupportedAnnotationTypes() {
        return Set.of("*");
    }

    @Override
    public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {
        if (roundEnv.processingOver()) {
            return false;
        }

        Map<TypeElement, BindingSpec> discoveredBindingAnnotations = new LinkedHashMap<>();
        for (TypeElement annType : annotations) {
            if (annType.getQualifiedName().contentEquals(BindingModel.BINDING_ANNOTATION)) {
                discoveredBindingAnnotations.put(annType, BindingSpec.DEFAULTS);
            } else {
                BindingSpec metaSpec = extractor.resolveStereotypeSpec(annType, new HashSet<>(), 0);
                if (metaSpec != null) {
                    discoveredBindingAnnotations.put(annType, metaSpec);
                }
            }
        }

        if (discoveredBindingAnnotations.isEmpty()) {
            return false;
        }

        Set<Element> bindingTargets = new LinkedHashSet<>();
        for (TypeElement annType : discoveredBindingAnnotations.keySet()) {
            for (Element target : roundEnv.getElementsAnnotatedWith(annType)) {
                if (target.getKind() != ElementKind.ANNOTATION_TYPE) {
                    bindingTargets.add(target);
                }
            }
        }

        if (bindingTargets.isEmpty()) {
            return false;
        }

        if (bindingsEmitted) {
            messager.printMessage(
                    Diagnostic.Kind.ERROR,
                    "Additional @BazaarUtilsBinding targets appeared in a later annotation processing round "
                            + "after " + BindingModel.BOOTSTRAP_PLAN_NAME + " was already emitted");

            return false;
        }

        bindingsEmitted = true;
        processBindings(bindingTargets, discoveredBindingAnnotations);
        return false;
    }

    private void processBindings(
            Set<Element> bindingTargets,
            Map<TypeElement, BindingSpec> discoveredBindingAnnotations
    ) {
        Map<String, BindingNode> byId = new TreeMap<>();
        Map<String, ClassBinding> classesByBinaryName = new LinkedHashMap<>();
        boolean hasErrors = false;

        for (Element target : bindingTargets) {
            ResolvedBindingAnnotation resolved = extractor.resolveElementBinding(target, discoveredBindingAnnotations);
            if (resolved == null) {
                hasErrors = true;
                continue;
            }

            BindingNode node = extractor.extractNode(target, resolved);
            if (node == null) {
                hasErrors = true;
                continue;
            }

            byId.put(node.id(), node);
            if (node instanceof ClassBinding classBinding) {
                classesByBinaryName.put(classBinding.binaryName(), classBinding);
            }
        }

        if (hasErrors || byId.isEmpty()) {
            return;
        }

        List<BindingNode> allNodes = List.copyOf(byId.values());
        TypeMirror listErasure = types.erasure(elements.getTypeElement("java.util.List").asType());

        MutableGraph<BindingNode> fullGraph = GraphBuilder.directed().allowsSelfLoops(false).build();
        MutableGraph<BindingNode> ctorOnlyGraph = GraphBuilder.directed().allowsSelfLoops(false).build();
        for (BindingNode node : allNodes) {
            fullGraph.addNode(node);
            ctorOnlyGraph.addNode(node);
        }

        Map<BindingNode, List<ParamBinding>> bindingsByNode = new LinkedHashMap<>();
        List<ExplicitDependency> explicitDeps = new ArrayList<>();

        for (BindingNode consumer : allNodes) {
            List<? extends VariableElement> params = switch (consumer) {
                case ClassBinding classBinding -> classBinding.constructor().getParameters();
                case FieldBinding ignored -> List.of();
                case StaticMethodBinding methodBinding -> methodBinding.element().getParameters();
                case InstanceMethodBinding methodBinding -> {
                    ClassBinding owner = classesByBinaryName.get(methodBinding.ownerBinaryName());
                    if (owner == null) {
                        messager.printMessage(
                                Diagnostic.Kind.ERROR,
                                "Instance @BazaarUtilsBinding method " + methodBinding.methodName()
                                        + " requires its enclosing class to be a class binding",
                                methodBinding.element());
                        hasErrors = true;
                    } else {
                        fullGraph.putEdge(owner, methodBinding);
                        ctorOnlyGraph.putEdge(owner, methodBinding);
                    }

                    yield methodBinding.element().getParameters();
                }
            };

            List<ParamBinding> paramBindings = new ArrayList<>();
            for (VariableElement param : params) {
                ParamBinding binding = extractor.resolveParameter(consumer, param, allNodes, listErasure);
                if (binding == null) {
                    hasErrors = true;
                    continue;
                }

                paramBindings.add(binding);

                switch (binding) {
                    case SingleBinding single -> {
                        if (single.provider().equals(consumer)) {
                            messager.printMessage(
                                    Diagnostic.Kind.ERROR,
                                    "Binding " + consumer.id() + " cannot inject itself",
                                    param);
                            hasErrors = true;
                        } else {
                            fullGraph.putEdge(single.provider(), consumer);
                            ctorOnlyGraph.putEdge(single.provider(), consumer);
                        }
                    }
                    case ListBinding list -> {
                        for (BindingNode provider : list.providers()) {
                            fullGraph.putEdge(provider, consumer);
                            ctorOnlyGraph.putEdge(provider, consumer);
                        }
                    }
                }
            }

            bindingsByNode.put(consumer, paramBindings);

            for (String targetBinaryName : consumer.dependsOnBinaryNames()) {
                if (consumer instanceof ClassBinding classBinding && targetBinaryName.equals(classBinding.binaryName())) {
                    messager.printMessage(
                            Diagnostic.Kind.ERROR,
                            "Class binding " + classBinding.qualifiedSourceName() + " cannot list itself in dependsOn",
                            consumer.element());
                    hasErrors = true;
                    continue;
                }

                ClassBinding target = classesByBinaryName.get(targetBinaryName);
                if (target == null) {
                    messager.printMessage(
                            Diagnostic.Kind.ERROR,
                            "dependsOn target " + targetBinaryName + " on " + consumer.id()
                                    + " is not a class @BazaarUtilsBinding",
                            consumer.element());
                    hasErrors = true;
                    continue;
                }

                fullGraph.putEdge(target, consumer);
                explicitDeps.add(new ExplicitDependency(target, consumer));
            }
        }

        if (hasErrors) {
            return;
        }

        if (Graphs.hasCycle(fullGraph)) {
            validator.reportCycles(fullGraph);
            return;
        }

        if (validator.checkTransitivePhaseMonotonicity(fullGraph)) {
            return;
        }

        validator.warnRedundantDependsOn(ctorOnlyGraph, explicitDeps);

        List<BindingNode> sorted = validator.deterministicTopologicalSort(fullGraph);
        emitter.emitBootstrapPlan(sorted, bindingsByNode, classesByBinaryName);
        emitter.emitModuleGraphDot(fullGraph, sorted);
    }
}
