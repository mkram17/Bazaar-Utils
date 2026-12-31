package com.github.mkram17.bazaarutils.features.debug;

import com.github.mkram17.bazaarutils.core.Describable;
import com.github.mkram17.bazaarutils.core.Priority;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerLoadedEvent;
import com.github.mkram17.bazaarutils.events.minecraft.ScreenChangeEvent;
import com.github.mkram17.bazaarutils.utils.BoundedHistory;
import com.github.mkram17.bazaarutils.utils.TimeUtil;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.debug.DebugDocument.ActionLink;
import com.github.mkram17.bazaarutils.utils.debug.DebugDump;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpEntry;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpTopic;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenType;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerManager;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.sign.SignManager;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.ChestMenu;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;

/**
 * Bounded audit trail for recent screen transitions.
 * Observes {@link ScreenChangeEvent.Pre} and {@link ContainerLoadedEvent} after {@link ScreenManager}.
 */
@BazaarUtilsModule
public final class ScreenHistoryAudit {
    private static final int CAPACITY = 64;
    private static final @NotNull BoundedHistory.Keyed<String, ScreenSummary> RECENT_HISTORY =
            BoundedHistory.keyed(CAPACITY, ScreenSummary::id);

    private static volatile @Nullable ScreenSummary lastClosedSummary = null;

    // ── Lifecycle ─────────────────────────────────────────────────────────────

    @Subscription(priority = Priority.LOW)
    private void onScreenChange(@NotNull ScreenChangeEvent.Pre event) {
        Screen next = event.getNewScreen();
        Screen prev = event.getOldScreen();

        if (next == null) {
            if (prev == null) return;

            String prevId = ScreenContext.idOf(prev);
            RECENT_HISTORY.find(prevId)
                    .ifPresent(summary -> lastClosedSummary = summary);
            return;
        }

        String nextId = ScreenContext.idOf(next);
        boolean alreadyRecorded = RECENT_HISTORY.latest()
                .map(summary -> summary.id().equals(nextId))
                .orElse(false);
        if (alreadyRecorded) return;

        ScreenType type = ScreenManager.getInstance().find(next)
                .flatMap(ScreenContext::type)
                .orElse(null);

        RECENT_HISTORY.record(new ScreenSummary(
                nextId,
                type,
                extractTitle(next),
                System.currentTimeMillis()
        ));
    }

    @Subscription(priority = Priority.LOW)
    private void onContainerLoaded(@NotNull ContainerLoadedEvent event) {
        AbstractContainerScreen<ChestMenu> screen = event.getScreen();
        ScreenType resolved = ScreenManager.getInstance().find(screen)
                .flatMap(ScreenContext::type)
                .orElse(null);

        String screenId = ScreenContext.idOf(screen);
        String title = Util.stripFormatCodes(event.getTitle());

        boolean updated = RECENT_HISTORY.update(
                screenId,
                summary -> summary.withLoaded(resolved, title)
        );
        if (!updated) {
            RECENT_HISTORY.record(new ScreenSummary(
                    screenId,
                    resolved,
                    title,
                    System.currentTimeMillis()
            ));
        }
    }

    // ── Debug ─────────────────────────────────────────────────────────────────

    public static final @NotNull DebugDumpTopic TOPIC =
            DebugDumpTopic.of("screen/history", "Screen: History");

    @DebugDump
    public static final DebugDumpEntry DUMP = DebugDumpEntry.live(TOPIC, (dump, context) -> {
        long nowMs = System.currentTimeMillis();
        ScreenManager manager = ScreenManager.getInstance();
        var activeContext = manager.current();
        boolean hasMatchedActive = activeContext.flatMap(ScreenContext::type).isPresent();

        if (hasMatchedActive || manager.isExpectingServerFollowUp()) {
            String activeField = "%s | Expecting Follow-Up: %s".formatted(
                    activeContext.map(screenCtx -> "%s (%s)".formatted(
                            screenCtx.type().map(ScreenType::name).orElse("unmatched"),
                            screenCtx.id())).orElse("none"),
                    manager.isExpectingServerFollowUp());
            dump.field("Active", activeField);
        }

        String breadcrumb = manager.getBreadcrumb();
        if (!breadcrumb.isBlank()) {
            dump.field("Breadcrumb", breadcrumb);
        }

        ScreenSummary lastClosed = lastClosedSummary;
        String containerText = ContainerManager.getTitle()
                .map(title -> "\"%s\" (%d container, %d player)".formatted(
                        title,
                        ContainerManager.getContainerSlots().size(),
                        ContainerManager.getPlayerSlots().size()))
                .orElse("none");

        if (lastClosed != null) {
            dump.field("Last Closed", lastClosed, " (" + TimeUtil.formatAge(nowMs, lastClosed.openedAtMs()) + ")");
        } else {
            dump.field("Last Closed", "none");
        }
        dump.field("Last Container Cache", containerText)
                .field("Pending Sign", SignManager.pendingLayout()
                        .map(layout -> layout.getScreen().name())
                        .orElse("none"))
                .list("History (newest -> oldest)", RECENT_HISTORY.snapshot(), (list, summary) -> {
                    ActionLink inspect = context.inspectCommand(summary.id())
                            .map(command -> ActionLink.runCommand("[inspect]", command, "Click to run " + command))
                            .orElse(null);
                    list.item(summary, " (" + TimeUtil.formatAge(nowMs, summary.openedAtMs()) + ")", inspect);
                });
    });

    // ── Internal Helpers ──────────────────────────────────────────────────────

    private static @NotNull String extractTitle(@NotNull Screen screen) {
        Component title = screen.getTitle();
        return title != null ? Util.stripFormatCodes(title.getString()).trim() : "";
    }

    // ── Nested Types ──────────────────────────────────────────────────────────

    public record ScreenSummary(
            @NotNull String id,
            @Nullable ScreenType type,
            @NotNull String title,
            long openedAtMs
    ) implements Describable {
        public @NotNull ScreenSummary withLoaded(@Nullable ScreenType resolvedType, @NotNull String loadedTitle) {
            return new ScreenSummary(id, resolvedType, loadedTitle, openedAtMs);
        }

        @Override
        public @NotNull String describe() {
            String typeName = type != null ? type.name() : "???";
            return "[%s] %s \"%s\"".formatted(id, typeName, title);
        }
    }
}
