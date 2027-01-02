package com.github.mkram17.bazaarutils.testsupport.data.bazaar.pipeline;

import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderResolutionAudit;
import com.github.mkram17.bazaarutils.features.debug.DebugDumps;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.InvocationInterceptor;
import org.junit.jupiter.api.extension.ReflectiveInvocationContext;

import java.lang.reflect.Method;
import java.util.List;
import java.util.function.LongSupplier;

/**
 * Scoped per-test isolation for {@link OrderResolutionAudit} backed by a real instance
 * bound through {@link OrderResolutionAudit#callWith(OrderResolutionAudit, ScopedValue.CallableOp)}.
 */
public final class OrderResolutionAuditFixture
        implements AutoCloseable, BeforeEachCallback, AfterEachCallback, InvocationInterceptor {
    private static final DebugDumps RESOLUTION_DUMPS = new DebugDumps(List.of(OrderResolutionAudit.DUMP));

    private final LongSupplier clock;

    private @Nullable OrderResolutionAudit current;

    public OrderResolutionAuditFixture(@NotNull LongSupplier clock) {
        this.clock = clock;
    }

    public static @NotNull OrderResolutionAuditFixture extension(@NotNull LongSupplier clock) {
        return new OrderResolutionAuditFixture(clock);
    }

    // ── Public API ────────────────────────────────────────────────────────

    public void start() {
        if (current == null) {
            current = new OrderResolutionAudit(OrderResolutionAudit.CAPACITY, clock);
        }
    }

    public @NotNull List<OrderResolutionAudit.Entry> entries() {
        return current != null ? current.recentEntries() : OrderResolutionAudit.recent();
    }

    public @NotNull String plainBody() {
        OrderResolutionAudit active = current;
        if (active == null) {
            return RESOLUTION_DUMPS.build(OrderResolutionAudit.DUMP).toPlainBody();
        }

        return OrderResolutionAudit.callWith(active, () -> RESOLUTION_DUMPS.build(OrderResolutionAudit.DUMP).toPlainBody());
    }

    public void clear() {
        if (current != null) {
            current.clear();
        }
    }

    @Override
    public void close() {
        clear();
        current = null;
    }

    @Override
    public void interceptBeforeEachMethod(
            Invocation<Void> invocation,
            ReflectiveInvocationContext<Method> invocationContext,
            ExtensionContext extensionContext
    ) throws Throwable {
        runScoped(invocation);
    }

    @Override
    public void interceptTestMethod(
            Invocation<Void> invocation,
            ReflectiveInvocationContext<Method> invocationContext,
            ExtensionContext extensionContext
    ) throws Throwable {
        runScoped(invocation);
    }

    @Override
    public void interceptTestTemplateMethod(
            Invocation<Void> invocation,
            ReflectiveInvocationContext<Method> invocationContext,
            ExtensionContext extensionContext
    ) throws Throwable {
        runScoped(invocation);
    }

    @Override
    public void interceptAfterEachMethod(
            Invocation<Void> invocation,
            ReflectiveInvocationContext<Method> invocationContext,
            ExtensionContext extensionContext
    ) throws Throwable {
        runScoped(invocation);
    }

    // ── JUnit Callbacks ───────────────────────────────────────────────────

    @Override
    public void beforeEach(ExtensionContext context) {
        current = new OrderResolutionAudit(OrderResolutionAudit.CAPACITY, clock);
    }

    @Override
    public void afterEach(ExtensionContext context) {
        if (current != null) {
            current.clear();
            current = null;
        }
    }

    // ── Internal Helpers ──────────────────────────────────────────────────

    private <T> T runScoped(Invocation<T> invocation) throws Throwable {
        OrderResolutionAudit active = current;
        if (active == null) {
            return invocation.proceed();
        }

        return OrderResolutionAudit.callWith(active, invocation::proceed);
    }
}
