package com.github.mkram17.bazaarutils.features.dev;

import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerLoadedEvent;
import com.github.mkram17.bazaarutils.events.minecraft.ScreenChangeEvent;
import com.github.mkram17.bazaarutils.generated.BazaarUtilsDebugDumps;
import com.github.mkram17.bazaarutils.utils.BoundedHistory;
import com.github.mkram17.bazaarutils.utils.Describable;
import com.github.mkram17.bazaarutils.utils.Priority;
import com.github.mkram17.bazaarutils.utils.TimeUtil;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.annotations.modules.DebugDump;
import com.github.mkram17.bazaarutils.utils.annotations.modules.Module;
import com.github.mkram17.bazaarutils.utils.dev.dumps.DebugDumpBuilder;
import com.github.mkram17.bazaarutils.utils.dev.dumps.DebugDumpProvider;
import com.github.mkram17.bazaarutils.utils.dev.dumps.ScreenSnapshotProvider;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenType;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerManager;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.sign.SignManager;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.world.inventory.ChestMenu;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;

import java.util.List;

/**
 * Bounded audit trail and {@code screen:history} debug dump for recent screen transitions.
 * Observes {@link ScreenChangeEvent.Pre} and {@link ContainerLoadedEvent} after {@link ScreenManager}.
 */
@Module
public final class ScreenHistoryAudit extends BUListener {
    private static final int CAPACITY = 64;
    private static final BoundedHistory<ScreenSummary> RECENT_HISTORY = new BoundedHistory<>(CAPACITY);
    private static volatile @Nullable ScreenSummary lastClosedSummary = null;

    public record ScreenSummary(
            @NotNull String id,
            @Nullable ScreenType type,
            @NotNull String title,
            long openedAtMs
    ) implements Describable {
        public @NotNull ScreenSummary withLoaded(@Nullable ScreenType resolvedType, @NotNull String loadedTitle) {
            return new ScreenSummary(id, resolvedType, loadedTitle, openedAtMs);
        }

        public @NotNull String describeWithAge(long nowMs) {
            return "%s (%s)".formatted(describe(), TimeUtil.formatAge(nowMs, openedAtMs));
        }

        @Override
        public @NotNull String describe() {
            String typeName = type != null ? type.name() : "???";
            return "[%s] %s \"%s\"".formatted(id, typeName, title);
        }
    }

    @DebugDump
    public static final DebugDumpProvider DEBUG_DUMP = DebugDumpProvider.ofGroupDefault(
            "screen:history",
            40,
            ScreenHistoryAudit::buildDebugDump
    );

    @Subscription(priority = Priority.LOW)
    private void onScreenChange(ScreenChangeEvent.Pre event) {
        Screen next = event.getNewScreen();
        Screen prev = event.getOldScreen();

        if (next == null) {
            if (prev == null) return;

            String prevId = ScreenManager.screenId(prev);
            RECENT_HISTORY.findFirst(summary -> summary.id().equals(prevId))
                    .ifPresent(summary -> lastClosedSummary = summary);
            return;
        }

        String nextId = ScreenManager.screenId(next);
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
    private void onContainerLoaded(ContainerLoadedEvent event) {
        AbstractContainerScreen<ChestMenu> screen = event.getScreen();
        ScreenType resolved = ScreenManager.getInstance().find(screen)
                .flatMap(ScreenContext::type)
                .orElse(null);

        String screenId = ScreenManager.screenId(screen);
        String title = Util.stripFormatCodes(event.getTitle());

        boolean updated = RECENT_HISTORY.updateFirst(
                summary -> summary.id().equals(screenId),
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

    public static @NotNull DebugDumpBuilder.RootDump buildDebugDump() {
        long nowMs = System.currentTimeMillis();
        ScreenManager manager = ScreenManager.getInstance();
        var activeContext = manager.current();
        boolean hasMatchedActive = activeContext.flatMap(ScreenContext::type).isPresent();
        String breadcrumb = manager.getBreadcrumb();

        ScreenSummary lastClosed = lastClosedSummary;
        String lastClosedText = lastClosed != null ? lastClosed.describeWithAge(nowMs) : "none";

        String containerText = ContainerManager.getTitle()
                .map(title -> "\"%s\" (%d container, %d player)".formatted(
                        title,
                        ContainerManager.getContainerSlots().size(),
                        ContainerManager.getPlayerSlots().size()))
                .orElse("none");

        List<ScreenSummary> history = RECENT_HISTORY.snapshot();

        var root = DebugDumpBuilder.root("Bazaar Utils - Screen: History");
        if (hasMatchedActive || manager.isExpectingServerFollowUp()) {
            String active = activeContext
                    .map(context -> "%s (%s)".formatted(
                            context.type().map(ScreenType::name).orElse("unmatched"),
                            ScreenManager.screenId(context.screen())))
                    .orElse("none");
            root.field("Active", "%s | Expecting Follow-Up: %s".formatted(active, manager.isExpectingServerFollowUp()));
        }
        if (!breadcrumb.isBlank()) {
            root.field("Breadcrumb", breadcrumb);
        }
        root.field("Last Closed", lastClosedText)
                .field("Last Container Cache", containerText)
                .field("Sign Queue", SignManager.pendingCount() + " pending")
                .list("History (newest -> oldest)", list -> {
                    if (history.isEmpty()) {
                        list.item("none");
                        return;
                    }
                    for (ScreenSummary summary : history) {
                        String rowText = summary.describeWithAge(nowMs);
                        String command = findInspectCommand(summary.id());
                        if (command != null) {
                            Component line = Component.literal(rowText)
                                    .withStyle(DebugDumpBuilder.colorStyle(DebugDumpBuilder.LAVENDER))
                                    .append(Component.literal(" [inspect]")
                                            .withStyle(DebugDumpBuilder.colorStyle(DebugDumpBuilder.BLUE).withUnderlined(true)))
                                    .withStyle(style -> style
                                            .withClickEvent(new ClickEvent.RunCommand(command))
                                            .withHoverEvent(new HoverEvent.ShowText(
                                                    Component.literal("Click to run " + command)
                                                            .withStyle(DebugDumpBuilder.colorStyle(DebugDumpBuilder.SUBTEXT0)))));
                            list.literal(line, rowText);
                        } else {
                            list.item((Describable) () -> rowText);
                        }
                    }
                });
        return root;
    }

    private static @Nullable String findInspectCommand(@NotNull String screenId) {
        for (Object collected : BazaarUtilsDebugDumps.collected) {
            if (collected instanceof ScreenSnapshotProvider provider) {
                String command = provider.inspectCommand(screenId);
                if (command != null) return command;
            }
        }
        return null;
    }

    private static String extractTitle(Screen screen) {
        Component title = screen.getTitle();
        return title != null ? Util.stripFormatCodes(title.getString()).trim() : "";
    }
}