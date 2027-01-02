package com.github.mkram17.bazaarutils.processor.module;

import com.github.mkram17.bazaarutils.processor.ProcessorTestStubs;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.JavaFileObjects;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import javax.tools.JavaFileObject;
import javax.tools.StandardLocation;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("unit")
@DisplayName("BazaarUtilsModuleProcessor")
class BazaarUtilsModuleProcessorTest {
    private static final String PLAN_FQCN =
            "com.github.mkram17.bazaarutils.core.module.generated.BazaarUtilsBootstrapPlan";

    @Nested
    @DisplayName("Bootstrap plan generation & DI wiring")
    class BootstrapPlanGeneration {
        @Test
        void wiresSingleAndGenericListDependenciesAndDetectsInheritedSubscriptions() throws IOException {
            Compilation compilation = compile(
                    JavaFileObjects.forSourceString(
                            "test.Hook",
                            "package test; public interface Hook {}"),
                    JavaFileObjects.forSourceString(
                            "test.BaseListener",
                            """
                            package test;
                            import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
                            public abstract class BaseListener {
                                @Subscription(inherited = true)
                                public void onEvent() {}
                            }
                            """),
                    JavaFileObjects.forSourceString(
                            "test.LeafA",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.core.lifecycle.OnModuleInit;
                            import com.github.mkram17.bazaarutils.core.module.*;
                            @BazaarUtilsModule(phase = InitPhase.PRE_INIT)
                            public final class LeafA extends BaseListener implements Hook, OnModuleInit {
                                public LeafA() {}
                                @Override public void onModuleInit() {}
                            }
                            """),
                    JavaFileObjects.forSourceString(
                            "test.SamePhaseHelper",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.core.module.*;
                            @BazaarUtilsModule(phase = InitPhase.MAIN)
                            public final class SamePhaseHelper {
                                public SamePhaseHelper() {}
                            }
                            """),
                    JavaFileObjects.forSourceString(
                            "test.Consumer",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.core.module.*;
                            import java.util.List;
                            @BazaarUtilsModule(phase = InitPhase.MAIN)
                            public final class Consumer {
                                public Consumer(LeafA leaf, SamePhaseHelper helper, List<Hook> hooks, List<? extends Hook> wildHooks) {}
                            }
                            """)
            );

            assertThat(compilation).succeeded();
            String plan = ProcessorTestStubs.generatedSource(compilation, PLAN_FQCN);

            assertTrue(plan.contains("public final class BazaarUtilsBootstrapPlan implements ModuleBootstrapPlan"));
            assertTrue(plan.contains("import test.Consumer;"));
            assertTrue(plan.contains("import test.Hook;"));
            assertTrue(plan.contains("import test.LeafA;"));
            assertTrue(plan.contains("import test.SamePhaseHelper;"));
            assertTrue(plan.contains("public ImmutableList<ModuleEntry> createPhase(InitPhase phase)"));
            // Cross-phase PRE_INIT module is stored in an instance field; same-phase helper stays final local.
            assertTrue(plan.contains("private LeafA leafA;"));
            assertFalse(plan.contains("private SamePhaseHelper "));
            assertTrue(plan.contains("final SamePhaseHelper samePhaseHelper = new SamePhaseHelper();"));
            assertTrue(plan.contains("createPreInit()"));
            assertTrue(plan.contains("createMain()"));
            assertTrue(plan.contains("createLateInit()"));
            assertTrue(plan.contains("new LeafA()"));
            assertTrue(plan.contains("new Consumer(this.leafA, samePhaseHelper, List.<Hook>of(this.leafA), List.<Hook>of(this.leafA))"));
            // LeafA inherits @Subscription -> hasEventBusSubscriptions=true; others have false.
            assertTrue(plan.contains(", true)"));
            assertTrue(plan.contains(", null, false)"));
            // JSpecify is absent from default processor testRuntimeClasspath.
            assertFalse(plan.contains("@NullMarked"));
            assertFalse(plan.contains("@Nullable"));

            String dot = generatedDot(compilation);
            assertTrue(dot.contains("subgraph cluster_PRE_INIT {"));
            assertTrue(dot.contains("subgraph cluster_MAIN {"));
            assertFalse(dot.contains("subgraph cluster_LATE_INIT {"));
            assertTrue(dot.contains("\"test.LeafA\" -> \"test.Consumer\" [style=solid];"));
            assertTrue(dot.contains("label=\"LeafA\\n(PRE_INIT)\""));
            assertFalse(dot.contains("\\\\n"));
        }

        @Test
        void supportsJavaRecordModuleBindings() throws IOException {
            Compilation compilation = compile(
                    JavaFileObjects.forSourceString(
                            "test.Dep",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.core.module.*;
                            @BazaarUtilsModule(phase = InitPhase.PRE_INIT)
                            public final class Dep { public Dep() {} }
                            """),
                    JavaFileObjects.forSourceString(
                            "test.RecordMod",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.core.lifecycle.OnModuleInit;
                            import com.github.mkram17.bazaarutils.core.module.*;
                            @BazaarUtilsModule(phase = InitPhase.MAIN)
                            public record RecordMod(Dep dep) implements OnModuleInit {
                                @Override public void onModuleInit() {}
                            }
                            """)
            );

            assertThat(compilation).succeeded();
            String plan = ProcessorTestStubs.generatedSource(compilation, PLAN_FQCN);
            assertTrue(plan.contains("private Dep dep;"));
            assertTrue(plan.contains("final RecordMod recordMod = new RecordMod(this.dep);"));
            assertTrue(plan.contains("new ModuleEntry(recordMod, recordMod, false)"));
        }

        @Test
        void supportsModuleDispatcherNestedInsidePublicInterface() throws IOException {
            Compilation compilation = compile(
                    JavaFileObjects.forSourceString(
                            "test.OnClientJoin",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.core.lifecycle.OnModuleInit;
                            import com.github.mkram17.bazaarutils.core.module.*;
                            import java.util.List;
                            @FunctionalInterface
                            public interface OnClientJoin {
                                void onJoin();

                                @BazaarUtilsModule(phase = InitPhase.LATE_INIT)
                                final class Dispatcher implements OnModuleInit {
                                    public Dispatcher(List<OnClientJoin> hooks) {}
                                    @Override public void onModuleInit() {}
                                }
                            }
                            """),
                    JavaFileObjects.forSourceString(
                            "test.JoinListener",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.core.module.*;
                            @BazaarUtilsModule(phase = InitPhase.MAIN)
                            public final class JoinListener implements OnClientJoin {
                                public JoinListener() {}
                                @Override public void onJoin() {}
                            }
                            """)
            );

            assertThat(compilation).succeeded();
            String plan = ProcessorTestStubs.generatedSource(compilation, PLAN_FQCN);

            assertTrue(plan.contains("import test.OnClientJoin;"));
            assertFalse(plan.contains("import test.OnClientJoin.Dispatcher;"));
            assertTrue(plan.contains("new JoinListener()"));
            assertTrue(plan.contains("final OnClientJoin.Dispatcher onClientJoinDispatcher = new OnClientJoin.Dispatcher(List.<OnClientJoin>of(this.joinListener));"));
        }

        @Test
        void supportsNestedStereotypeBindingTargetingNestedChildContract() throws IOException {
            Compilation compilation = compile(
                    JavaFileObjects.forSourceString(
                            "test.Parent",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.core.module.*;
                            import java.lang.annotation.Retention;
                            import java.lang.annotation.RetentionPolicy;
                            import java.util.List;
                            @BazaarUtilsModule(phase = InitPhase.MAIN)
                            public final class Parent {
                                private final List<Child> children;
                                public Parent(List<Child> children) { this.children = children; }
                                public List<Child> children() { return children; }

                                public interface Child {}

                                @BazaarUtilsBinding(contract = Child.class)
                                @Retention(RetentionPolicy.SOURCE)
                                public @interface Subcommand {}
                            }
                            """),
                    JavaFileObjects.forSourceString(
                            "test.LeafCmd",
                            """
                            package test;
                            @Parent.Subcommand
                            public final class LeafCmd implements Parent.Child {
                                public LeafCmd() {}
                            }
                            """)
            );

            assertThat(compilation).succeeded();
            String plan = ProcessorTestStubs.generatedSource(compilation, PLAN_FQCN);
            assertTrue(plan.contains("new LeafCmd()"), () -> plan);
            assertTrue(plan.contains("new Parent(List.<Parent.Child>of(leafCmd))"), () -> plan);
        }

        @Test
        void bindsStereotypeFieldsFromAbstractAndNonModuleClassesIntoPreInitRegistry() throws IOException {
            Compilation compilation = compile(
                    JavaFileObjects.forSourceString(
                            "test.Tool",
                            "package test; public interface Tool {}"),
                    JavaFileObjects.forSourceString(
                            "test.CustomTool",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.core.module.*;
                            import java.lang.annotation.*;
                            @BazaarUtilsBinding(phase = InitPhase.PRE_INIT, contract = Tool.class)
                            @Retention(RetentionPolicy.CLASS)
                            @Target({ElementType.FIELD, ElementType.METHOD})
                            public @interface CustomTool {}
                            """),
                    JavaFileObjects.forSourceString(
                            "test.AbstractBase",
                            """
                            package test;
                            public abstract class AbstractBase {
                                @CustomTool
                                public static final Tool BASE_TOOL = new Tool() {};
                            }
                            """),
                    JavaFileObjects.forSourceString(
                            "test.PlainHolder",
                            """
                            package test;
                            public final class PlainHolder {
                                @CustomTool
                                public static final Tool HOLDER_TOOL = new Tool() {};
                            }
                            """),
                    JavaFileObjects.forSourceString(
                            "test.ToolRegistry",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.core.module.*;
                            import java.util.List;
                            @BazaarUtilsModule(phase = InitPhase.PRE_INIT, priority = 10)
                            public final class ToolRegistry {
                                public ToolRegistry(List<Tool> tools) {}
                            }
                            """)
            );

            assertThat(compilation).succeeded();
            String plan = ProcessorTestStubs.generatedSource(compilation, PLAN_FQCN);

            assertTrue(plan.contains("import java.util.Objects;"));
            assertTrue(plan.contains("Objects.requireNonNull(AbstractBase.BASE_TOOL, \"Binding test.AbstractBase#BASE_TOOL was null\");"));
            assertTrue(plan.contains("Objects.requireNonNull(PlainHolder.HOLDER_TOOL, \"Binding test.PlainHolder#HOLDER_TOOL was null\");"));
            assertTrue(plan.contains("new ToolRegistry(List.<Tool>of(AbstractBase.BASE_TOOL, PlainHolder.HOLDER_TOOL))"));
            assertFalse(plan.contains("private Tool "));
            assertFalse(plan.contains("new ModuleEntry(AbstractBase.BASE_TOOL"));
        }

        @Test
        void bindsStaticAndInstanceFactoryMethodsWithParameterDi() throws IOException {
            Compilation compilation = compile(
                    JavaFileObjects.forSourceString(
                            "test.Dump",
                            "package test; public interface Dump {}"),
                    JavaFileObjects.forSourceString(
                            "test.CustomDump",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.core.module.*;
                            import java.lang.annotation.*;
                            @BazaarUtilsBinding(phase = InitPhase.MAIN, contract = Dump.class)
                            @Retention(RetentionPolicy.CLASS)
                            @Target({ElementType.TYPE, ElementType.FIELD, ElementType.METHOD})
                            public @interface CustomDump {}
                            """),
                    JavaFileObjects.forSourceString(
                            "test.Dep",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.core.module.*;
                            @BazaarUtilsModule(phase = InitPhase.PRE_INIT)
                            public final class Dep { public Dep() {} }
                            """),
                    JavaFileObjects.forSourceString(
                            "test.StaticFactory",
                            """
                            package test;
                            public final class StaticFactory {
                                @CustomDump
                                public static Dump createWidget(Dep dep) { return new Dump() {}; }
                            }
                            """),
                    JavaFileObjects.forSourceString(
                            "test.StatefulMod",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.core.module.*;
                            @BazaarUtilsModule(phase = InitPhase.MAIN)
                            public final class StatefulMod {
                                public StatefulMod() {}
                                @CustomDump
                                public Dump instanceDump() { return new Dump() {}; }
                            }
                            """),
                    JavaFileObjects.forSourceString(
                            "test.DumpRegistry",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.core.module.*;
                            import java.util.List;
                            @BazaarUtilsModule(phase = InitPhase.LATE_INIT)
                            public final class DumpRegistry {
                                public DumpRegistry(List<Dump> dumps) {}
                            }
                            """)
            );

            assertThat(compilation).succeeded();
            String plan = ProcessorTestStubs.generatedSource(compilation, PLAN_FQCN);

            // createWidget strips "create" prefix -> widget.
            assertTrue(plan.contains("this.widget = StaticFactory.createWidget(this.dep);"));
            assertTrue(plan.contains("this.instanceDump = statefulMod.instanceDump();"));
            assertTrue(plan.contains("new DumpRegistry(List.<Dump>of(this.instanceDump, this.widget))"));

            String dot = generatedDot(compilation);
            assertTrue(dot.contains("\"test.StatefulMod\" -> \"test.StatefulMod#instanceDump()\" [style=dashed];"));
        }

        @Test
        void preservesGenericTypeArgumentsInListAndSingleBindings() throws IOException {
            Compilation compilation = compile(
                    JavaFileObjects.forSourceString(
                            "test.Box",
                            "package test; public record Box<T>(T value) {}"),
                    JavaFileObjects.forSourceString(
                            "test.Boxes",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.core.module.*;
                            public final class Boxes {
                                @BazaarUtilsBinding(phase = InitPhase.PRE_INIT)
                                public static final Box<String> STRING_BOX = new Box<>("a");
                                @BazaarUtilsBinding(phase = InitPhase.PRE_INIT)
                                public static final Box<Integer> INT_BOX = new Box<>(1);
                            }
                            """),
                    JavaFileObjects.forSourceString(
                            "test.BoxConsumer",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.core.module.*;
                            import java.util.List;
                            @BazaarUtilsModule(phase = InitPhase.MAIN)
                            public final class BoxConsumer {
                                public BoxConsumer(Box<String> stringBox, List<Box<String>> stringBoxes) {}
                            }
                            """)
            );

            assertThat(compilation).succeeded();
            // INT_BOX is intentionally uninjected, so dead-binding detection warns on it.
            assertThat(compilation).hadWarningContaining("Dead @BazaarUtilsBinding test.Boxes#INT_BOX");
            String plan = ProcessorTestStubs.generatedSource(compilation, PLAN_FQCN);

            assertTrue(plan.contains("new BoxConsumer(Boxes.STRING_BOX, List.<Box<String>>of(Boxes.STRING_BOX))"));
            assertFalse(plan.contains("private Box "));
            assertTrue(plan.contains(".put(InitPhase.PRE_INIT, 2)"));
            assertTrue(plan.contains(".put(InitPhase.MAIN, 1)"));
            assertTrue(plan.contains(".put(Box.class, 1)"));
        }

        @Test
        void emitsCustomStereotypeCountsInBootstrapSummary() throws IOException {
            Compilation compilation = compile(
                    JavaFileObjects.forSourceString(
                            "test.MyTag",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.core.module.*;
                            import java.lang.annotation.*;
                            @BazaarUtilsBinding(contract = Runnable.class)
                            @Retention(RetentionPolicy.CLASS)
                            @Target({ElementType.TYPE, ElementType.FIELD})
                            public @interface MyTag {}
                            """),
                    JavaFileObjects.forSourceString(
                            "test.Items",
                            """
                            package test;
                            public final class Items {
                                @MyTag
                                public static final Runnable FIRST = () -> {};
                                @MyTag
                                public static final Runnable SECOND = () -> {};
                            }
                            """),
                    JavaFileObjects.forSourceString(
                            "test.ConsumerA",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.core.module.*;
                            import java.util.List;
                            @BazaarUtilsModule
                            public final class ConsumerA {
                                public ConsumerA(List<Runnable> runnables) {}
                            }
                            """),
                    JavaFileObjects.forSourceString(
                            "test.ConsumerB",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.core.module.*;
                            import java.util.List;
                            @BazaarUtilsModule
                            public final class ConsumerB {
                                public ConsumerB(List<Runnable> runnables) {}
                            }
                            """)
            );

            assertThat(compilation).succeeded();
            String plan = ProcessorTestStubs.generatedSource(compilation, PLAN_FQCN);

            assertTrue(plan.contains(".put(\"MyTag\", 2)"));
            assertTrue(plan.contains(".put(Runnable.class, 2)"));
            assertTrue(plan.contains(".put(InitPhase.MAIN, 4)"));
        }

        @Test
        void matchesWildcardGenericListBindingsAcrossTypeArguments() throws IOException {
            Compilation compilation = compile(
                    JavaFileObjects.forSourceString(
                            "test.Box",
                            "package test; public record Box<T>(T value) {}"),
                    JavaFileObjects.forSourceString(
                            "test.Boxes",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.core.module.*;
                            public final class Boxes {
                                @BazaarUtilsBinding(phase = InitPhase.PRE_INIT)
                                public static final Box<String> STRING_BOX = new Box<>("a");
                                @BazaarUtilsBinding(phase = InitPhase.PRE_INIT)
                                public static final Box<Integer> INT_BOX = new Box<>(1);
                            }
                            """),
                    JavaFileObjects.forSourceString(
                            "test.WildcardConsumer",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.core.module.*;
                            import java.util.List;
                            @BazaarUtilsModule(phase = InitPhase.MAIN)
                            public final class WildcardConsumer {
                                public WildcardConsumer(List<Box<?>> boxes) {}
                            }
                            """)
            );

            assertThat(compilation).succeeded();
            String plan = ProcessorTestStubs.generatedSource(compilation, PLAN_FQCN);

            assertTrue(plan.contains("List.<Box<?>>of(Boxes.INT_BOX, Boxes.STRING_BOX)"));
            assertTrue(plan.contains(".put(Box.class, 2)"));
        }

        @Test
        void excludesConsumerFromOwnInjectedListAndOrdersByPriority() throws IOException {
            Compilation compilation = compile(
                    JavaFileObjects.forSourceString(
                            "test.Item",
                            "package test; public interface Item {}"),
                    JavaFileObjects.forSourceString(
                            "test.LowItem",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.core.module.*;
                            @BazaarUtilsModule(priority = 10)
                            public final class LowItem implements Item { public LowItem() {} }
                            """),
                    JavaFileObjects.forSourceString(
                            "test.HighItem",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.core.module.*;
                            @BazaarUtilsModule(priority = -10)
                            public final class HighItem implements Item { public HighItem() {} }
                            """),
                    JavaFileObjects.forSourceString(
                            "test.SelfListItem",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.core.module.*;
                            import java.util.List;
                            @BazaarUtilsModule(priority = 0)
                            public final class SelfListItem implements Item {
                                public SelfListItem(List<Item> items) {}
                            }
                            """)
            );

            assertThat(compilation).succeeded();
            String plan = ProcessorTestStubs.generatedSource(compilation, PLAN_FQCN);

            assertTrue(plan.contains("new SelfListItem(List.<Item>of(highItem, lowItem))"));
            int highIdx = plan.indexOf("final HighItem highItem = new HighItem();");
            int lowIdx = plan.indexOf("final LowItem lowItem = new LowItem();");
            assertTrue(highIdx > 0 && lowIdx > highIdx);
            assertTrue(plan.contains(".put(Item.class, 2)"));
        }
    }

    @Nested
    @DisplayName("Typed collection, class-map & optional injection")
    class ContainerInjection {
        @Test
        void emitsEmptyImmutableContainersWhenNoProvidersExist() throws IOException {
            Compilation compilation = compile(
                    JavaFileObjects.forSourceString(
                            "test.EmptySvc",
                            "package test; public interface EmptySvc {}"),
                    JavaFileObjects.forSourceString(
                            "test.EmptyConsumer",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.core.module.*;
                            import com.google.common.collect.ImmutableClassToInstanceMap;
                            import com.google.common.collect.ImmutableList;
                            import com.google.common.collect.ImmutableSet;
                            import java.util.List;
                            import java.util.Optional;
                            import java.util.Set;
                            @BazaarUtilsModule
                            public final class EmptyConsumer {
                                public EmptyConsumer(
                                        ImmutableList<EmptySvc> il,
                                        ImmutableSet<EmptySvc> is,
                                        List<EmptySvc> jl,
                                        Set<EmptySvc> js,
                                        ImmutableClassToInstanceMap<EmptySvc> cm,
                                        Optional<EmptySvc> opt
                                ) {}
                            }
                            """)
            );

            assertThat(compilation).succeeded();
            String plan = ProcessorTestStubs.generatedSource(compilation, PLAN_FQCN);
            assertTrue(plan.contains("new EmptyConsumer(ImmutableList.of(), ImmutableSet.of(), List.of(), Set.of(), ImmutableClassToInstanceMap.of(), Optional.empty())"));
            assertTrue(plan.contains(".put(EmptySvc.class, 0)"));
            assertTrue(plan.contains("import test.EmptySvc;"));
        }

        @Test
        void emitsAllCollectionKindsIncludingWildcardsAndOverflowBuilders() throws IOException {
            List<JavaFileObject> sources = new ArrayList<>();
            sources.add(JavaFileObjects.forSourceString("test.Elem", "package test; public interface Elem {}"));
            for (int i = 1; i <= 13; i++) {
                String name = String.format("Elem%02d", i);
                sources.add(JavaFileObjects.forSourceString(
                        "test." + name,
                        """
                        package test;
                        import com.github.mkram17.bazaarutils.core.module.*;
                        @BazaarUtilsModule(priority = %d)
                        public final class %s implements Elem { public %s() {} }
                        """.formatted(i, name, name)));
            }

            sources.add(JavaFileObjects.forSourceString(
                    "test.OverflowConsumer",
                    """
                    package test;
                    import com.github.mkram17.bazaarutils.core.module.*;
                    import com.google.common.collect.ImmutableList;
                    import com.google.common.collect.ImmutableSet;
                    import java.util.List;
                    import java.util.Set;
                    @BazaarUtilsModule
                    public final class OverflowConsumer {
                        public OverflowConsumer(
                                ImmutableList<Elem> il,
                                ImmutableList<? extends Elem> ilWild,
                                ImmutableSet<Elem> is,
                                List<Elem> jl,
                                Set<Elem> js
                        ) {}
                    }
                    """));

            Compilation compilation = compile(sources.toArray(JavaFileObject[]::new));
            assertThat(compilation).succeeded();
            String plan = ProcessorTestStubs.generatedSource(compilation, PLAN_FQCN);

            // 13 elements > 12 max fixed arity for ImmutableList -> builderWithExpectedSize(13).
            assertTrue(plan.contains("ImmutableList.<Elem>builderWithExpectedSize(13)"));
            // 13 elements > 6 max fixed arity for ImmutableSet -> builderWithExpectedSize(13).
            assertTrue(plan.contains("ImmutableSet.<Elem>builderWithExpectedSize(13)"));
            // JDK List/Set fall back to varargs of(...).
            assertTrue(plan.contains("List.<Elem>of("));
            assertTrue(plan.contains("Set.<Elem>of("));
            // 14 module entries in MAIN > 12 -> ImmutableList.<ModuleEntry>builderWithExpectedSize(14).
            assertTrue(plan.contains("ImmutableList.<ModuleEntry>builderWithExpectedSize(14)"));
            assertTrue(plan.contains(".put(Elem.class, 13)"));
        }

        @Test
        void emitsImmutableSetBuilderAtSevenElementsAndOfAtSixElements() throws IOException {
            List<JavaFileObject> sixSources = new ArrayList<>();
            sixSources.add(JavaFileObjects.forSourceString("test.Tag", "package test; public interface Tag {}"));
            for (int i = 1; i <= 6; i++) {
                String name = "Tag" + i;
                sixSources.add(JavaFileObjects.forSourceString(
                        "test." + name,
                        """
                        package test;
                        import com.github.mkram17.bazaarutils.core.module.*;
                        @BazaarUtilsModule(priority = %d)
                        public final class %s implements Tag { public %s() {} }
                        """.formatted(i, name, name)));
            }

            sixSources.add(JavaFileObjects.forSourceString(
                    "test.TagConsumer",
                    """
                    package test;
                    import com.github.mkram17.bazaarutils.core.module.*;
                    import com.google.common.collect.ImmutableSet;
                    @BazaarUtilsModule
                    public final class TagConsumer {
                        public TagConsumer(ImmutableSet<Tag> tags) {}
                    }
                    """));

            Compilation sixCompilation = compile(sixSources.toArray(JavaFileObject[]::new));
            assertThat(sixCompilation).succeeded();
            String sixPlan = ProcessorTestStubs.generatedSource(sixCompilation, PLAN_FQCN);
            assertTrue(sixPlan.contains("ImmutableSet.<Tag>of("));
            assertFalse(sixPlan.contains("ImmutableSet.<Tag>builderWithExpectedSize"));

            sixSources.add(JavaFileObjects.forSourceString(
                    "test.Tag7",
                    """
                    package test;
                    import com.github.mkram17.bazaarutils.core.module.*;
                    @BazaarUtilsModule(priority = 7)
                    public final class Tag7 implements Tag { public Tag7() {} }
                    """));
            Compilation sevenCompilation = compile(sixSources.toArray(JavaFileObject[]::new));
            assertThat(sevenCompilation).succeeded();
            String sevenPlan = ProcessorTestStubs.generatedSource(sevenCompilation, PLAN_FQCN);
            assertTrue(sevenPlan.contains("ImmutableSet.<Tag>builderWithExpectedSize(7)"));
        }

        @Test
        void emitsClassToInstanceMapForOneAndMultipleProviders() throws IOException {
            JavaFileObject base = JavaFileObjects.forSourceString("test.Codec", "package test; public interface Codec {}");
            JavaFileObject implA = JavaFileObjects.forSourceString(
                    "test.JsonCodec",
                    """
                    package test;
                    import com.github.mkram17.bazaarutils.core.module.*;
                    @BazaarUtilsModule(phase = InitPhase.PRE_INIT)
                    public final class JsonCodec implements Codec { public JsonCodec() {} }
                    """);
            JavaFileObject singleConsumer = JavaFileObjects.forSourceString(
                    "test.SingleMapConsumer",
                    """
                    package test;
                    import com.github.mkram17.bazaarutils.core.module.*;
                    import com.google.common.collect.ImmutableClassToInstanceMap;
                    @BazaarUtilsModule
                    public final class SingleMapConsumer {
                        public SingleMapConsumer(ImmutableClassToInstanceMap<Codec> codecs) {}
                    }
                    """);

            Compilation single = compile(base, implA, singleConsumer);
            assertThat(single).succeeded();
            String singlePlan = ProcessorTestStubs.generatedSource(single, PLAN_FQCN);
            assertTrue(singlePlan.contains("ImmutableClassToInstanceMap.of(JsonCodec.class, this.jsonCodec)"));
            assertTrue(singlePlan.contains(".put(Codec.class, 1)"));

            JavaFileObject implB = JavaFileObjects.forSourceString(
                    "test.BinaryCodec",
                    """
                    package test;
                    import com.github.mkram17.bazaarutils.core.module.*;
                    @BazaarUtilsModule(phase = InitPhase.PRE_INIT)
                    public final class BinaryCodec implements Codec { public BinaryCodec() {} }
                    """);
            Compilation multi = compile(base, implA, implB, singleConsumer);
            assertThat(multi).succeeded();
            String multiPlan = ProcessorTestStubs.generatedSource(multi, PLAN_FQCN);
            assertTrue(multiPlan.contains("ImmutableClassToInstanceMap.<Codec>builder().put(BinaryCodec.class, this.binaryCodec).put(JsonCodec.class, this.jsonCodec).build()"));
            assertTrue(multiPlan.contains(".put(Codec.class, 2)"));
        }

        @Test
        void emitsOptionalForPresentCrossPhaseSubtypeAndExcludesFromCollectionCounts() throws IOException {
            Compilation compilation = compile(
                    JavaFileObjects.forSourceString("test.Metrics", "package test; public interface Metrics {}"),
                    JavaFileObjects.forSourceString("test.Absent", "package test; public interface Absent {}"),
                    JavaFileObjects.forSourceString(
                            "test.DefaultMetrics",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.core.module.*;
                            @BazaarUtilsModule(phase = InitPhase.PRE_INIT)
                            public final class DefaultMetrics implements Metrics { public DefaultMetrics() {} }
                            """),
                    JavaFileObjects.forSourceString(
                            "test.MetricsConsumer",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.core.module.*;
                            import java.util.Optional;
                            @BazaarUtilsModule(phase = InitPhase.MAIN)
                            public final class MetricsConsumer {
                                public MetricsConsumer(Optional<Metrics> metrics, Optional<Absent> absent) {}
                            }
                            """)
            );

            assertThat(compilation).succeeded();
            String plan = ProcessorTestStubs.generatedSource(compilation, PLAN_FQCN);
            assertTrue(plan.contains("private DefaultMetrics defaultMetrics;"));
            assertTrue(plan.contains("new MetricsConsumer(Optional.of(this.defaultMetrics), Optional.empty())"));
            assertFalse(plan.contains("Metrics.class"));
            assertFalse(plan.contains("Absent.class"));
        }

        @ParameterizedTest(name = "{0}")
        @MethodSource("invalidContainerCases")
        void rejectsInvalidContainerDeclarations(ErrorCase errorCase) {
            Compilation compilation = compile(errorCase.sources());
            assertThat(compilation).failed();
            assertThat(compilation).hadErrorContaining(errorCase.expectedError());
        }

        static Stream<ErrorCase> invalidContainerCases() {
            return Stream.of(
                    new ErrorCase(
                            "raw ImmutableList",
                            "Raw ImmutableList parameter is not allowed",
                            JavaFileObjects.forSourceString(
                                    "test.Bad",
                                    """
                                    package test;
                                    import com.github.mkram17.bazaarutils.core.module.*;
                                    import com.google.common.collect.ImmutableList;
                                    @BazaarUtilsModule
                                    public final class Bad { public Bad(ImmutableList raw) {} }
                                    """)),
                    new ErrorCase(
                            "contravariant wildcard ImmutableSet",
                            "Contravariant wildcard ImmutableSet<? super ...> is not supported",
                            JavaFileObjects.forSourceString(
                                    "test.Bad",
                                    """
                                    package test;
                                    import com.github.mkram17.bazaarutils.core.module.*;
                                    import com.google.common.collect.ImmutableSet;
                                    @BazaarUtilsModule
                                    public final class Bad { public Bad(ImmutableSet<? super String> bad) {} }
                                    """)),
                    new ErrorCase(
                            "raw ImmutableClassToInstanceMap",
                            "Raw ImmutableClassToInstanceMap parameter is not allowed",
                            JavaFileObjects.forSourceString(
                                    "test.Bad",
                                    """
                                    package test;
                                    import com.github.mkram17.bazaarutils.core.module.*;
                                    import com.google.common.collect.ImmutableClassToInstanceMap;
                                    @BazaarUtilsModule
                                    public final class Bad { public Bad(ImmutableClassToInstanceMap raw) {} }
                                    """)),
                    new ErrorCase(
                            "wildcard ImmutableClassToInstanceMap",
                            "Wildcard ImmutableClassToInstanceMap parameter is not supported",
                            JavaFileObjects.forSourceString(
                                    "test.Bad",
                                    """
                                    package test;
                                    import com.github.mkram17.bazaarutils.core.module.*;
                                    import com.google.common.collect.ImmutableClassToInstanceMap;
                                    @BazaarUtilsModule
                                    public final class Bad { public Bad(ImmutableClassToInstanceMap<? extends Object> bad) {} }
                                    """)),
                    new ErrorCase(
                            "ImmutableClassToInstanceMap key collision",
                            "ImmutableClassToInstanceMap key collision for test.Impl",
                            JavaFileObjects.forSourceString("test.Base", "package test; public interface Base {}"),
                            JavaFileObjects.forSourceString("test.Impl", "package test; public final class Impl implements Base {}"),
                            JavaFileObjects.forSourceString(
                                    "test.Providers",
                                    """
                                    package test;
                                    import com.github.mkram17.bazaarutils.core.module.*;
                                    public final class Providers {
                                        @BazaarUtilsBinding public static final Impl FIRST = new Impl();
                                        @BazaarUtilsBinding public static final Impl SECOND = new Impl();
                                    }
                                    """),
                            JavaFileObjects.forSourceString(
                                    "test.Consumer",
                                    """
                                    package test;
                                    import com.github.mkram17.bazaarutils.core.module.*;
                                    import com.google.common.collect.ImmutableClassToInstanceMap;
                                    @BazaarUtilsModule
                                    public final class Consumer { public Consumer(ImmutableClassToInstanceMap<Base> map) {} }
                                    """)),
                    new ErrorCase(
                            "parameterized provider for ImmutableClassToInstanceMap",
                            "cannot use parameterized provider",
                            JavaFileObjects.forSourceString("test.Box", "package test; public record Box<T>(T value) {}"),
                            JavaFileObjects.forSourceString(
                                    "test.Boxes",
                                    """
                                    package test;
                                    import com.github.mkram17.bazaarutils.core.module.*;
                                    public final class Boxes {
                                        @BazaarUtilsBinding public static final Box<String> STR = new Box<>("a");
                                    }
                                    """),
                            JavaFileObjects.forSourceString(
                                    "test.Consumer",
                                    """
                                    package test;
                                    import com.github.mkram17.bazaarutils.core.module.*;
                                    import com.google.common.collect.ImmutableClassToInstanceMap;
                                    @BazaarUtilsModule
                                    public final class Consumer { public Consumer(ImmutableClassToInstanceMap<Box<?>> map) {} }
                                    """)),
                    new ErrorCase(
                            "raw Optional",
                            "Raw Optional parameter is not allowed",
                            JavaFileObjects.forSourceString(
                                    "test.Bad",
                                    """
                                    package test;
                                    import com.github.mkram17.bazaarutils.core.module.*;
                                    import java.util.Optional;
                                    @BazaarUtilsModule
                                    public final class Bad { public Bad(Optional raw) {} }
                                    """)),
                    new ErrorCase(
                            "wildcard Optional",
                            "Wildcard Optional parameter is not supported",
                            JavaFileObjects.forSourceString(
                                    "test.Bad",
                                    """
                                    package test;
                                    import com.github.mkram17.bazaarutils.core.module.*;
                                    import java.util.Optional;
                                    @BazaarUtilsModule
                                    public final class Bad { public Bad(Optional<? extends Object> bad) {} }
                                    """)),
                    new ErrorCase(
                            "ambiguous Optional binding",
                            "Ambiguous @BazaarUtilsBinding dependency for Optional parameter",
                            JavaFileObjects.forSourceString("test.Svc", "package test; public interface Svc {}"),
                            JavaFileObjects.forSourceString(
                                    "test.SvcA",
                                    """
                                    package test;
                                    import com.github.mkram17.bazaarutils.core.module.*;
                                    @BazaarUtilsModule public final class SvcA implements Svc { public SvcA() {} }
                                    """),
                            JavaFileObjects.forSourceString(
                                    "test.SvcB",
                                    """
                                    package test;
                                    import com.github.mkram17.bazaarutils.core.module.*;
                                    @BazaarUtilsModule public final class SvcB implements Svc { public SvcB() {} }
                                    """),
                            JavaFileObjects.forSourceString(
                                    "test.Consumer",
                                    """
                                    package test;
                                    import com.github.mkram17.bazaarutils.core.module.*;
                                    import java.util.Optional;
                                    @BazaarUtilsModule public final class Consumer { public Consumer(Optional<Svc> svc) {} }
                                    """))
            );
        }
    }

    @Nested
    @DisplayName("JavaImportScope & JSpecify nullability gating")
    class ImportsAndNullability {
        @Test
        void disambiguatesNestedAndTopLevelCollisionsAndNestedOwners() throws IOException {
            Compilation compilation = compile(
                    JavaFileObjects.forSourceString(
                            "alpha.Outer",
                            """
                            package alpha;
                            import com.github.mkram17.bazaarutils.core.module.*;
                            public final class Outer {
                                public static final class Child { public static final String TOKEN = "a"; }
                                @BazaarUtilsModule(phase = InitPhase.PRE_INIT)
                                public static final class Leaf { public Leaf() {} }
                            }
                            """),
                    JavaFileObjects.forSourceString(
                            "beta.Outer",
                            """
                            package beta;
                            import com.github.mkram17.bazaarutils.core.module.*;
                            public final class Outer {
                                @BazaarUtilsModule(phase = InitPhase.PRE_INIT)
                                public static final class Leaf { public Leaf() {} }
                            }
                            """),
                    JavaFileObjects.forSourceString(
                            "alpha.Holders",
                            """
                            package alpha;
                            import com.github.mkram17.bazaarutils.core.module.*;
                            public final class Holders {
                                public static final class Inner {
                                    @BazaarUtilsBinding(phase = InitPhase.PRE_INIT)
                                    public static final String VALUE = "ok";
                                }
                            }
                            """),
                    JavaFileObjects.forSourceString(
                            "alpha.Consumer",
                            """
                            package alpha;
                            import com.github.mkram17.bazaarutils.core.module.*;
                            @BazaarUtilsModule(phase = InitPhase.MAIN)
                            public final class Consumer {
                                public Consumer(Outer.Leaf a, beta.Outer.Leaf b, String value) {}
                            }
                            """)
            );

            assertThat(compilation).succeeded();
            String plan = ProcessorTestStubs.generatedSource(compilation, PLAN_FQCN);
            // alpha.Outer and beta.Outer collide on simple name "Outer" -> neither imported.
            assertFalse(plan.contains("import alpha.Outer;"));
            assertFalse(plan.contains("import beta.Outer;"));
            assertTrue(plan.contains("private alpha.Outer.Leaf outerLeaf;"));
            assertTrue(plan.contains("private beta.Outer.Leaf outerLeaf2;"));
            // Nested field owner alpha.Holders.Inner renders as Holders.Inner.VALUE.
            assertTrue(plan.contains("import alpha.Holders;"));
            assertTrue(plan.contains("Objects.requireNonNull(Holders.Inner.VALUE,"));
        }

        @Test
        void gatesNullMarkedAndNullableIndependentlyWithTypeUsePlacement() throws IOException {
            JavaFileObject nullMarkedStub = JavaFileObjects.forSourceString(
                    "org.jspecify.annotations.NullMarked",
                    """
                    package org.jspecify.annotations;
                    import java.lang.annotation.*;
                    @Target({ElementType.TYPE, ElementType.PACKAGE})
                    @Retention(RetentionPolicy.CLASS)
                    public @interface NullMarked {}
                    """);
            JavaFileObject nullableStub = JavaFileObjects.forSourceString(
                    "org.jspecify.annotations.Nullable",
                    """
                    package org.jspecify.annotations;
                    import java.lang.annotation.*;
                    @Target(ElementType.TYPE_USE)
                    @Retention(RetentionPolicy.CLASS)
                    public @interface Nullable {}
                    """);
            JavaFileObject alphaOuter = JavaFileObjects.forSourceString(
                    "alpha.Outer",
                    """
                    package alpha;
                    import com.github.mkram17.bazaarutils.core.module.*;
                    public final class Outer {
                        @BazaarUtilsModule(phase = InitPhase.PRE_INIT)
                        public static final class Inner { public Inner() {} }
                    }
                    """);
            JavaFileObject betaDup = JavaFileObjects.forSourceString(
                    "beta.Dup",
                    """
                    package beta;
                    import com.github.mkram17.bazaarutils.core.module.*;
                    @BazaarUtilsModule(phase = InitPhase.PRE_INIT)
                    public final class Dup { public Dup() {} }
                    """);
            JavaFileObject gammaDup = JavaFileObjects.forSourceString(
                    "gamma.Dup",
                    """
                    package gamma;
                    import com.github.mkram17.bazaarutils.core.module.*;
                    @BazaarUtilsModule(phase = InitPhase.PRE_INIT)
                    public final class Dup { public Dup() {} }
                    """);
            JavaFileObject consumer = JavaFileObjects.forSourceString(
                    "alpha.Consumer",
                    """
                    package alpha;
                    import com.github.mkram17.bazaarutils.core.module.*;
                    @BazaarUtilsModule(phase = InitPhase.MAIN)
                    public final class Consumer {
                        public Consumer(Outer.Inner inner, beta.Dup dup1, gamma.Dup dup2) {}
                    }
                    """);

            // @NullMarked only (no @Nullable on classpath).
            Compilation nullMarkedOnly = compile(nullMarkedStub, alphaOuter, betaDup, gammaDup, consumer);
            assertThat(nullMarkedOnly).succeeded();
            String nmPlan = ProcessorTestStubs.generatedSource(nullMarkedOnly, PLAN_FQCN);
            assertTrue(nmPlan.contains("@NullMarked"));
            assertFalse(nmPlan.contains("@Nullable"));

            // Both @NullMarked and @Nullable: valid TYPE_USE placement on nested & colliding FQCN types.
            Compilation both = compile(nullMarkedStub, nullableStub, alphaOuter, betaDup, gammaDup, consumer);
            assertThat(both).succeeded();
            String bothPlan = ProcessorTestStubs.generatedSource(both, PLAN_FQCN);
            assertTrue(bothPlan.contains("@NullMarked"));
            assertTrue(bothPlan.contains("import org.jspecify.annotations.Nullable;"));
            assertTrue(bothPlan.contains("private Outer.@Nullable Inner outerInner;"));
            assertTrue(bothPlan.contains("private beta.@Nullable Dup dup;"));
            assertTrue(bothPlan.contains("private gamma.@Nullable Dup dup2;"));

            // No cross-phase fields -> @Nullable must NOT be imported.
            Compilation noCrossPhase = compile(
                    nullMarkedStub,
                    nullableStub,
                    JavaFileObjects.forSourceString(
                            "test.Solo",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.core.module.*;
                            @BazaarUtilsModule public final class Solo { public Solo() {} }
                            """));
            assertThat(noCrossPhase).succeeded();
            String soloPlan = ProcessorTestStubs.generatedSource(noCrossPhase, PLAN_FQCN);
            assertTrue(soloPlan.contains("@NullMarked"));
            assertFalse(soloPlan.contains("import org.jspecify.annotations.Nullable;"));
        }
    }

    @Nested
    @DisplayName("Validation, cycles, phase ordering & warnings")
    class ValidationAndDiagnostics {
        @ParameterizedTest(name = "{0}")
        @MethodSource("errorCases")
        void rejectsInvalidModuleDeclarations(ErrorCase errorCase) {
            Compilation compilation = compile(errorCase.sources());
            assertThat(compilation).failed();
            assertThat(compilation).hadErrorContaining(errorCase.expectedError());
        }

        static Stream<ErrorCase> errorCases() {
            return Stream.of(
                    new ErrorCase(
                            "3-node cycle via Tarjan SCC",
                            "Circular @BazaarUtilsBinding dependency detected: test.Alpha -> test.Beta -> test.Gamma -> test.Alpha",
                            JavaFileObjects.forSourceString(
                                    "test.Alpha",
                                    """
                                    package test;
                                    import com.github.mkram17.bazaarutils.core.module.*;
                                    @BazaarUtilsModule
                                    public final class Alpha { public Alpha(Beta beta) {} }
                                    """),
                            JavaFileObjects.forSourceString(
                                    "test.Beta",
                                    """
                                    package test;
                                    import com.github.mkram17.bazaarutils.core.module.*;
                                    @BazaarUtilsModule
                                    public final class Beta { public Beta(Gamma gamma) {} }
                                    """),
                            JavaFileObjects.forSourceString(
                                    "test.Gamma",
                                    """
                                    package test;
                                    import com.github.mkram17.bazaarutils.core.module.*;
                                    @BazaarUtilsModule
                                    public final class Gamma { public Gamma(Alpha alpha) {} }
                                    """)),
                    new ErrorCase(
                            "cycle involving factory method binding",
                            "Circular @BazaarUtilsBinding dependency detected",
                            JavaFileObjects.forSourceString("test.Product", "package test; public interface Product {}"),
                            JavaFileObjects.forSourceString(
                                    "test.Consumer",
                                    """
                                    package test;
                                    import com.github.mkram17.bazaarutils.core.module.*;
                                    @BazaarUtilsModule
                                    public final class Consumer {
                                        public Consumer(Product product) {}
                                    }
                                    """),
                            JavaFileObjects.forSourceString(
                                    "test.Factory",
                                    """
                                    package test;
                                    import com.github.mkram17.bazaarutils.core.module.*;
                                    public final class Factory {
                                        @BazaarUtilsBinding
                                        public static Product make(Consumer consumer) { return new Product() {}; }
                                    }
                                    """)),
                    new ErrorCase(
                            "direct phase ordering violation",
                            "Phase ordering violation",
                            JavaFileObjects.forSourceString(
                                    "test.LateMod",
                                    """
                                    package test;
                                    import com.github.mkram17.bazaarutils.core.module.*;
                                    @BazaarUtilsModule(phase = InitPhase.LATE_INIT)
                                    public final class LateMod { public LateMod() {} }
                                    """),
                            JavaFileObjects.forSourceString(
                                    "test.PreMod",
                                    """
                                    package test;
                                    import com.github.mkram17.bazaarutils.core.module.*;
                                    @BazaarUtilsModule(phase = InitPhase.PRE_INIT)
                                    public final class PreMod { public PreMod(LateMod late) {} }
                                    """)),
                    new ErrorCase(
                            "static @Subscription method",
                            "cannot be static",
                            JavaFileObjects.forSourceString(
                                    "test.BadListener",
                                    """
                                    package test;
                                    import com.github.mkram17.bazaarutils.core.module.*;
                                    import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
                                    @BazaarUtilsModule
                                    public final class BadListener {
                                        public BadListener() {}
                                        @Subscription
                                        public static void onStaticEvent() {}
                                    }
                                    """)),
                    new ErrorCase(
                            "contract violation on stereotype field",
                            "does not satisfy contract test.Tool",
                            JavaFileObjects.forSourceString("test.Tool", "package test; public interface Tool {}"),
                            JavaFileObjects.forSourceString(
                                    "test.CustomTool",
                                    """
                                    package test;
                                    import com.github.mkram17.bazaarutils.core.module.*;
                                    import java.lang.annotation.*;
                                    @BazaarUtilsBinding(phase = InitPhase.PRE_INIT, contract = Tool.class)
                                    @Retention(RetentionPolicy.CLASS)
                                    @Target(ElementType.FIELD)
                                    public @interface CustomTool {}
                                    """),
                            JavaFileObjects.forSourceString(
                                    "test.BadHolder",
                                    """
                                    package test;
                                    public final class BadHolder {
                                        @CustomTool
                                        public static final String NOT_A_TOOL = "oops";
                                    }
                                    """)),
                    new ErrorCase(
                            "duplicate binding annotations on same element",
                            "Multiple conflicting @BazaarUtilsBinding annotations",
                            JavaFileObjects.forSourceString(
                                    "test.CustomMod",
                                    """
                                    package test;
                                    import com.github.mkram17.bazaarutils.core.module.*;
                                    import java.lang.annotation.*;
                                    @BazaarUtilsBinding
                                    @Retention(RetentionPolicy.CLASS)
                                    @Target(ElementType.TYPE)
                                    public @interface CustomMod {}
                                    """),
                            JavaFileObjects.forSourceString(
                                    "test.Duplicate",
                                    """
                                    package test;
                                    import com.github.mkram17.bazaarutils.core.module.*;
                                    @BazaarUtilsModule
                                    @CustomMod
                                    public final class Duplicate { public Duplicate() {} }
                                    """)),
                    new ErrorCase(
                            "zero public constructors",
                            "must declare exactly one public constructor (found 0)",
                            JavaFileObjects.forSourceString(
                                    "test.NoPublicCtor",
                                    """
                                    package test;
                                    import com.github.mkram17.bazaarutils.core.module.*;
                                    @BazaarUtilsModule
                                    public final class NoPublicCtor {
                                        private NoPublicCtor() {}
                                    }
                                    """)),
                    new ErrorCase(
                            "two public constructors",
                            "must declare exactly one public constructor (found 2)",
                            JavaFileObjects.forSourceString(
                                    "test.TwoPublicCtors",
                                    """
                                    package test;
                                    import com.github.mkram17.bazaarutils.core.module.*;
                                    @BazaarUtilsModule
                                    public final class TwoPublicCtors {
                                        public TwoPublicCtors() {}
                                        public TwoPublicCtors(String ignored) {}
                                    }
                                    """)),
                    new ErrorCase(
                            "package-private module class",
                            "must be public",
                            JavaFileObjects.forSourceString(
                                    "test.PackagePrivateMod",
                                    """
                                    package test;
                                    import com.github.mkram17.bazaarutils.core.module.*;
                                    @BazaarUtilsModule
                                    final class PackagePrivateMod {
                                        public PackagePrivateMod() {}
                                    }
                                    """)),
                    new ErrorCase(
                            "missing dependency binding",
                            "No @BazaarUtilsBinding matches parameter 'missing'",
                            JavaFileObjects.forSourceString("test.UnboundDep", "package test; public final class UnboundDep {}"),
                            JavaFileObjects.forSourceString(
                                    "test.MissingDepMod",
                                    """
                                    package test;
                                    import com.github.mkram17.bazaarutils.core.module.*;
                                    @BazaarUtilsModule
                                    public final class MissingDepMod {
                                        public MissingDepMod(UnboundDep missing) {}
                                    }
                                    """))
            );
        }

        @Test
        void reportsDisjointCyclesDeterministicallyInBindingOrder() {
            Compilation compilation = compile(
                    JavaFileObjects.forSourceString(
                            "test.X1",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.core.module.*;
                            @BazaarUtilsModule public final class X1 { public X1(X2 x2) {} }
                            """),
                    JavaFileObjects.forSourceString(
                            "test.X2",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.core.module.*;
                            @BazaarUtilsModule public final class X2 { public X2(X1 x1) {} }
                            """),
                    JavaFileObjects.forSourceString(
                            "test.A1",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.core.module.*;
                            @BazaarUtilsModule public final class A1 { public A1(A2 a2) {} }
                            """),
                    JavaFileObjects.forSourceString(
                            "test.A2",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.core.module.*;
                            @BazaarUtilsModule public final class A2 { public A2(A1 a1) {} }
                            """)
            );

            assertThat(compilation).failed();
            List<String> cycleMessages = compilation.errors().stream()
                    .map(diag -> diag.getMessage(null))
                    .filter(msg -> msg.startsWith("Circular @BazaarUtilsBinding dependency detected:"))
                    .toList();
            assertEquals(List.of(
                    "Circular @BazaarUtilsBinding dependency detected: test.A1 -> test.A2 -> test.A1",
                    "Circular @BazaarUtilsBinding dependency detected: test.X1 -> test.X2 -> test.X1"
            ), cycleMessages);
        }

        @Test
        void reportsMultiHopPhaseViolationCleanly() {
            Compilation compilation = compile(
                    JavaFileObjects.forSourceString(
                            "test.LateMod",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.core.module.*;
                            @BazaarUtilsModule(phase = InitPhase.LATE_INIT)
                            public final class LateMod { public LateMod() {} }
                            """),
                    JavaFileObjects.forSourceString(
                            "test.MainMod",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.core.module.*;
                            @BazaarUtilsModule(phase = InitPhase.MAIN)
                            public final class MainMod { public MainMod(LateMod late) {} }
                            """),
                    JavaFileObjects.forSourceString(
                            "test.PreMod",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.core.module.*;
                            @BazaarUtilsModule(phase = InitPhase.PRE_INIT)
                            public final class PreMod { public PreMod(MainMod main) {} }
                            """)
            );

            assertThat(compilation).failed();
            assertThat(compilation).hadErrorContaining("Phase ordering violation: test.PreMod (PRE_INIT) depends on test.MainMod (MAIN)");
            assertThat(compilation).hadErrorContaining("Phase ordering violation: test.MainMod (MAIN) depends on test.LateMod (LATE_INIT)");
        }

        @Test
        void warnsOnDirectAndTransitiveRedundantDependsOnAndStylesDotEdges() throws IOException {
            Compilation compilation = compile(
                    JavaFileObjects.forSourceString(
                            "test.First",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.core.module.*;
                            @BazaarUtilsModule
                            public final class First { public First() {} }
                            """),
                    JavaFileObjects.forSourceString(
                            "test.Middle",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.core.module.*;
                            @BazaarUtilsModule(dependsOn = { First.class })
                            public final class Middle { public Middle(First first) {} }
                            """),
                    JavaFileObjects.forSourceString(
                            "test.Last",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.core.module.*;
                            @BazaarUtilsModule(dependsOn = { First.class })
                            public final class Last { public Last(Middle middle) {} }
                            """)
            );

            assertThat(compilation).succeeded();
            assertThat(compilation).hadWarningContaining("Redundant dependsOn entry test.First on test.Middle: already directly ordered");
            assertThat(compilation).hadWarningContaining("Redundant dependsOn entry test.First on test.Last: already transitively ordered");

            String dot = generatedDot(compilation);
            assertTrue(dot.contains("\"test.First\" -> \"test.Middle\" [style=bold];"));
            assertTrue(dot.contains("\"test.First\" -> \"test.Last\" [style=dotted];"));
            assertTrue(dot.contains("\"test.Middle\" -> \"test.Last\" [style=solid];"));
        }

        @Test
        void warnsOnlyOnDeadNonEntryFieldAndMethodBindings() {
            Compilation compilation = compile(
                    JavaFileObjects.forSourceString(
                            "test.Holder",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.core.lifecycle.OnModuleInit;
                            import com.github.mkram17.bazaarutils.core.module.*;
                            public final class Holder {
                                @BazaarUtilsBinding
                                public static final String DEAD_FIELD = "x";

                                @BazaarUtilsBinding
                                public static Integer deadStatic() { return 1; }

                                @BazaarUtilsBinding
                                public static final OnModuleInit LIVE_HOOK = () -> {};
                            }
                            """),
                    JavaFileObjects.forSourceString(
                            "test.Owner",
                            """
                            package test;
                            import com.github.mkram17.bazaarutils.core.module.*;
                            @BazaarUtilsModule
                            public final class Owner {
                                public Owner() {}

                                @BazaarUtilsBinding
                                public Long deadInstance() { return 2L; }
                            }
                            """)
            );

            assertThat(compilation).succeeded();
            List<String> warnings = compilation.warnings().stream()
                    .map(diag -> diag.getMessage(null))
                    .toList();
            assertTrue(warnings.stream().anyMatch(msg -> msg.contains("Dead @BazaarUtilsBinding test.Holder#DEAD_FIELD")));
            assertTrue(warnings.stream().anyMatch(msg -> msg.contains("Dead @BazaarUtilsBinding test.Holder#deadStatic()")));
            assertTrue(warnings.stream().anyMatch(msg -> msg.contains("Dead @BazaarUtilsBinding test.Owner#deadInstance()")));
            assertFalse(warnings.stream().anyMatch(msg -> msg.contains("LIVE_HOOK")));
            assertFalse(warnings.stream().anyMatch(msg -> msg.contains("test.Owner:")));
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private static Compilation compile(JavaFileObject... extra) {
        return ProcessorTestStubs.compileWith(
                new BazaarUtilsModuleProcessor(),
                ProcessorTestStubs.moduleStubs(),
                extra);
    }

    private static String generatedDot(Compilation compilation) throws IOException {
        return compilation
                .generatedFile(StandardLocation.CLASS_OUTPUT, "META-INF/bazaarutils/module-graph.dot")
                .orElseThrow()
                .getCharContent(false)
                .toString();
    }

    record ErrorCase(String name, String expectedError, JavaFileObject... sources) {
        @Override
        public String toString() {
            return name;
        }
    }
}
