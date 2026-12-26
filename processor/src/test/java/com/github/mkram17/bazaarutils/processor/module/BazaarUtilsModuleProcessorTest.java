package com.github.mkram17.bazaarutils.processor.module;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.JavaFileObjects;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;
import javax.tools.JavaFileObject;
import javax.tools.StandardLocation;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BazaarUtilsModuleProcessorTest {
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
        String plan = compilation
                .generatedSourceFile("com.github.mkram17.bazaarutils.core.module.generated.BazaarUtilsBootstrapPlan")
                .orElseThrow()
                .getCharContent(false)
                .toString();

        assertTrue(plan.contains("public final class BazaarUtilsBootstrapPlan implements ModuleBootstrapPlan"));
        assertTrue(plan.contains("private test.LeafA module0;"));
        assertTrue(!plan.contains("private test.SamePhaseHelper"));
        assertTrue(plan.contains("createPreInit()"));
        assertTrue(plan.contains("createMain()"));
        assertTrue(plan.contains("createLateInit()"));
        assertTrue(plan.contains("new ModuleEntry(this.module0, this.module0, true)"));
        assertTrue(plan.contains("new ModuleEntry(module1, null, false)"));
        assertTrue(plan.contains("new ModuleEntry(module2, null, false)"));
        assertTrue(plan.contains("List.<test.Hook>of(this.module0)"));

        String dot = compilation
                .generatedFile(StandardLocation.CLASS_OUTPUT, "META-INF/bazaarutils/module-graph.dot")
                .orElseThrow()
                .getCharContent(false)
                .toString();
        assertTrue(dot.contains("\"test.LeafA\" -> \"test.Consumer\""));
        assertTrue(dot.contains("label=\"LeafA\\n(PRE_INIT)\""));
        assertTrue(!dot.contains("\\\\n"));
    }

    @Test
    void reportsCyclesWithTarjanScc() {
        Compilation compilation = compile(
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
                        """)
        );

        assertThat(compilation).failed();
        assertThat(compilation).hadErrorContaining("Circular @BazaarUtilsBinding dependency detected: test.Alpha -> test.Beta -> test.Gamma -> test.Alpha");
    }

    @Test
    void reportsTransitivePhaseViolation() {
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
                        "test.PreMod",
                        """
                        package test;
                        import com.github.mkram17.bazaarutils.core.module.*;
                        @BazaarUtilsModule(phase = InitPhase.PRE_INIT)
                        public final class PreMod { public PreMod(LateMod late) {} }
                        """)
        );

        assertThat(compilation).failed();
        assertThat(compilation).hadErrorContaining("Phase ordering violation");
    }

    @Test
    void warnsOnRedundantDependsOn() {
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
                        @BazaarUtilsModule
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
        assertThat(compilation).hadWarningContaining("Redundant dependsOn entry test.First on test.Last");
    }

    @Test
    void rejectsStaticSubscriptionMethod() {
        Compilation compilation = compile(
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
                        """)
        );

        assertThat(compilation).failed();
        assertThat(compilation).hadErrorContaining("cannot be static");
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
        String plan = compilation
                .generatedSourceFile("com.github.mkram17.bazaarutils.core.module.generated.BazaarUtilsBootstrapPlan")
                .orElseThrow()
                .getCharContent(false)
                .toString();

        assertTrue(plan.contains("new test.OnClientJoin.Dispatcher(List.<test.OnClientJoin>of(this.module0))"));
        assertTrue(plan.contains("new ModuleEntry(module1, module1, false)"));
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
        String plan = compilation
                .generatedSourceFile("com.github.mkram17.bazaarutils.core.module.generated.BazaarUtilsBootstrapPlan")
                .orElseThrow()
                .getCharContent(false)
                .toString();

        assertTrue(plan.contains("test.AbstractBase.BASE_TOOL"));
        assertTrue(plan.contains("test.PlainHolder.HOLDER_TOOL"));
        assertTrue(plan.contains("new test.ToolRegistry(List.<test.Tool>of(test.AbstractBase.BASE_TOOL, test.PlainHolder.HOLDER_TOOL))"));
        assertTrue(!plan.contains("private test.Tool"));
        assertTrue(!plan.contains("new ModuleEntry(test.AbstractBase.BASE_TOOL"));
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
                            public static Dump create(Dep dep) { return new Dump() {}; }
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
        String plan = compilation
                .generatedSourceFile("com.github.mkram17.bazaarutils.core.module.generated.BazaarUtilsBootstrapPlan")
                .orElseThrow()
                .getCharContent(false)
                .toString();

        assertTrue(plan.contains("test.StaticFactory.create(this.module0)"));
        assertTrue(plan.contains("module1.instanceDump()"));
        assertTrue(plan.contains("List.<test.Dump>of(this.binding0, this.binding1)"));
    }

    @Test
    void rejectsContractViolationOnStereotypeField() {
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
                        """)
        );

        assertThat(compilation).failed();
        assertThat(compilation).hadErrorContaining("does not satisfy contract test.Tool");
    }

    @Test
    void rejectsDuplicateBindingAnnotationsOnSameElement() {
        Compilation compilation = compile(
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
                        """)
        );

        assertThat(compilation).failed();
        assertThat(compilation).hadErrorContaining("Multiple conflicting @BazaarUtilsBinding annotations");
    }

    @Test
    void detectsCycleInvolvingFactoryMethodBinding() {
        Compilation compilation = compile(
                JavaFileObjects.forSourceString(
                        "test.Product",
                        "package test; public interface Product {}"),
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
                        """)
        );

        assertThat(compilation).failed();
        assertThat(compilation).hadErrorContaining("Circular @BazaarUtilsBinding dependency detected");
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
        String plan = compilation
                .generatedSourceFile("com.github.mkram17.bazaarutils.core.module.generated.BazaarUtilsBootstrapPlan")
                .orElseThrow()
                .getCharContent(false)
                .toString();

        assertTrue(plan.contains("new test.BoxConsumer(test.Boxes.STRING_BOX, List.<test.Box<java.lang.String>>of(test.Boxes.STRING_BOX))"));
        assertTrue(!plan.contains("private test.Box"));
        assertTrue(plan.contains(".put(InitPhase.PRE_INIT, 2)"));
        assertTrue(plan.contains(".put(InitPhase.MAIN, 1)"));
        assertTrue(plan.contains(".put(test.Box.class, 1)"));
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
        String plan = compilation
                .generatedSourceFile("com.github.mkram17.bazaarutils.core.module.generated.BazaarUtilsBootstrapPlan")
                .orElseThrow()
                .getCharContent(false)
                .toString();

        assertTrue(plan.contains(".put(\"MyTag\", 2)"));
        assertTrue(plan.contains(".put(java.lang.Runnable.class, 2)"));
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
        String plan = compilation
                .generatedSourceFile("com.github.mkram17.bazaarutils.core.module.generated.BazaarUtilsBootstrapPlan")
                .orElseThrow()
                .getCharContent(false)
                .toString();

        assertTrue(plan.contains("List.<test.Box<?>>of(test.Boxes.INT_BOX, test.Boxes.STRING_BOX)"));
        assertTrue(plan.contains(".put(test.Box.class, 2)"));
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
        String plan = compilation
                .generatedSourceFile("com.github.mkram17.bazaarutils.core.module.generated.BazaarUtilsBootstrapPlan")
                .orElseThrow()
                .getCharContent(false)
                .toString();

        assertTrue(plan.contains("new test.SelfListItem(List.<test.Item>of(module0, module1))"));
        int highIdx = plan.indexOf("new test.HighItem()");
        int lowIdx = plan.indexOf("new test.LowItem()");
        assertTrue(highIdx > 0 && lowIdx > highIdx);
    }

    @Test
    void rejectsInvalidConstructorCountsNonPublicModulesAndMissingDependencies() {
        assertThat(compile(JavaFileObjects.forSourceString(
                "test.NoPublicCtor",
                """
                package test;
                import com.github.mkram17.bazaarutils.core.module.*;
                @BazaarUtilsModule
                public final class NoPublicCtor {
                    private NoPublicCtor() {}
                }
                """)))
                .hadErrorContaining("must declare exactly one public constructor (found 0)");

        assertThat(compile(JavaFileObjects.forSourceString(
                "test.TwoPublicCtors",
                """
                package test;
                import com.github.mkram17.bazaarutils.core.module.*;
                @BazaarUtilsModule
                public final class TwoPublicCtors {
                    public TwoPublicCtors() {}
                    public TwoPublicCtors(String ignored) {}
                }
                """)))
                .hadErrorContaining("must declare exactly one public constructor (found 2)");

        assertThat(compile(JavaFileObjects.forSourceString(
                "test.PackagePrivateMod",
                """
                package test;
                import com.github.mkram17.bazaarutils.core.module.*;
                @BazaarUtilsModule
                final class PackagePrivateMod {
                    public PackagePrivateMod() {}
                }
                """)))
                .hadErrorContaining("must be public");

        assertThat(compile(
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
                        """)))
                .hadErrorContaining("No @BazaarUtilsBinding matches parameter 'missing'");
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private static List<JavaFileObject> coreStubs() {
        return List.of(
                JavaFileObjects.forSourceString(
                        "com.github.mkram17.bazaarutils.core.module.InitPhase",
                        """
                        package com.github.mkram17.bazaarutils.core.module;
                        public enum InitPhase { PRE_INIT, MAIN, LATE_INIT }
                        """),
                JavaFileObjects.forSourceString(
                        "com.github.mkram17.bazaarutils.core.module.BazaarUtilsBinding",
                        """
                        package com.github.mkram17.bazaarutils.core.module;
                        import java.lang.annotation.*;
                        @Retention(RetentionPolicy.CLASS)
                        @Target({ElementType.TYPE, ElementType.FIELD, ElementType.METHOD, ElementType.ANNOTATION_TYPE})
                        public @interface BazaarUtilsBinding {
                            InitPhase phase() default InitPhase.MAIN;
                            Class<?>[] dependsOn() default {};
                            int priority() default 0;
                            Class<?> contract() default Object.class;
                        }
                        """),
                JavaFileObjects.forSourceString(
                        "com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule",
                        """
                        package com.github.mkram17.bazaarutils.core.module;
                        import java.lang.annotation.*;
                        @BazaarUtilsBinding
                        @Retention(RetentionPolicy.CLASS)
                        @Target(ElementType.TYPE)
                        public @interface BazaarUtilsModule {
                            InitPhase phase() default InitPhase.MAIN;
                            Class<?>[] dependsOn() default {};
                            int priority() default 0;
                        }
                        """),
                JavaFileObjects.forSourceString(
                        "com.github.mkram17.bazaarutils.core.lifecycle.OnModuleInit",
                        """
                        package com.github.mkram17.bazaarutils.core.lifecycle;
                        public interface OnModuleInit { void onModuleInit(); }
                        """),
                JavaFileObjects.forSourceString(
                        "com.github.mkram17.bazaarutils.core.module.BootstrapSummary",
                        """
                        package com.github.mkram17.bazaarutils.core.module;
                        import com.google.common.collect.ImmutableMap;
                        public record BootstrapSummary(
                                ImmutableMap<InitPhase, Integer> bindingsByPhase,
                                ImmutableMap<String, Integer> stereotypeCounts,
                                ImmutableMap<Class<?>, Integer> injectedListCounts
                        ) {
                            public static final BootstrapSummary EMPTY =
                                    new BootstrapSummary(ImmutableMap.of(), ImmutableMap.of(), ImmutableMap.of());
                        }
                        """),
                JavaFileObjects.forSourceString(
                        "com.github.mkram17.bazaarutils.core.module.ModuleBootstrapPlan",
                        """
                        package com.github.mkram17.bazaarutils.core.module;
                        import java.util.List;
                        public interface ModuleBootstrapPlan {
                            List<ModuleEntry> createPhase(InitPhase phase);
                            default BootstrapSummary summary() { return BootstrapSummary.EMPTY; }
                        }
                        """),
                JavaFileObjects.forSourceString(
                        "com.github.mkram17.bazaarutils.core.module.ModuleEntry",
                        """
                        package com.github.mkram17.bazaarutils.core.module;
                        import com.github.mkram17.bazaarutils.core.lifecycle.OnModuleInit;
                        public record ModuleEntry(Object instance, OnModuleInit initHook, boolean hasEventBusSubscriptions) {}
                        """),
                JavaFileObjects.forSourceString(
                        "tech.thatgravyboat.skyblockapi.api.events.base.Subscription",
                        """
                        package tech.thatgravyboat.skyblockapi.api.events.base;
                        import java.lang.annotation.*;
                        @Retention(RetentionPolicy.RUNTIME)
                        @Target(ElementType.METHOD)
                        public @interface Subscription {
                            boolean inherited() default false;
                        }
                        """)
        );
    }

    private static Compilation compile(JavaFileObject... extra) {
        var sources = new java.util.ArrayList<>(coreStubs());
        sources.addAll(List.of(extra));
        return javac()
                .withProcessors(new BazaarUtilsModuleProcessor())
                .compile(sources);
    }
}
