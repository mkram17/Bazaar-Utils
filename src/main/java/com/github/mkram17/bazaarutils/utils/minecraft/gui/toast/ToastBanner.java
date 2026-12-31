package com.github.mkram17.bazaarutils.utils.minecraft.gui.toast;

import com.github.mkram17.bazaarutils.utils.minecraft.item.ItemRef;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.toasts.Toast;
import net.minecraft.client.gui.components.toasts.ToastManager;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.List;
import java.util.Objects;

/**
 * Native Minecraft 26.2 {@link Toast} banner driven by a {@link ToastHolder}.
 *
 * <p>Standard single-line and two-line (title + 1 body line) banners stay strictly within
 * {@link #SLOT_HEIGHT} ({@code 32px}) so {@link #occcupiedSlotCount()} is {@code 1} and
 * stacked toasts pack flush with zero extra vertical gap.
 *
 * <p>The deduplication {@linkplain #getToken() token} and vertical slot budget are fixed at
 * construction to match {@link ToastManager}'s slot allocation; subsequent
 * {@link #apply(ToastHolder, boolean)} calls update content in place within that slot ceiling.
 */
public final class ToastBanner implements Toast {
    private static final int ICON_GAP = 6;
    private static final int PADDING_X = 8;
    private static final int PADDING_Y = 6;
    private static final int LINE_STEP = 11;
    private static final float BADGE_SCALE = 0.6f;
    private static final int BADGE_X = 3;
    private static final int BADGE_Y = 3;
    private static final int INITIAL_MAX_BODY_LINES = 2;
    private static final @NotNull String ELLIPSIS = "...";

    private static final int PROGRESS_BAR_INSET_X = 3;
    private static final int PROGRESS_BAR_OFFSET_BOTTOM = 4;
    private static final int PROGRESS_BAR_HEIGHT = 1;
    private static final int PROGRESS_BAR_CLEARANCE = 2;
    private static final int CONTENT_BOTTOM_PADDING = Math.max(PADDING_Y, PROGRESS_BAR_OFFSET_BOTTOM + PROGRESS_BAR_CLEARANCE);
    private static final int PROGRESS_TRACK_COLOR = 0x66000000;
    private static final double PROGRESS_SMOOTHING_TAU_MS = 100.0;

    private enum LifecycleState { ACTIVE, CLOSING, FINISHED }

    private final @NotNull Object token;
    private final int maxSlots;
    private final @NotNull ProgressSmoother progressSmoother = new ProgressSmoother();

    private @NotNull ToastHolder holder;
    private @NotNull BannerGeometry geometry;
    private @NotNull CachedTitle cachedTitle = CachedTitle.EMPTY;
    private @NotNull CachedBody cachedBody = CachedBody.EMPTY;
    private @NotNull CachedIcon cachedIcon = CachedIcon.EMPTY;
    private @NotNull CachedIcon cachedBadge = CachedIcon.EMPTY;

    private long lastChangedAt;
    private long lastElapsedMs;
    private double lastDisplayTimeMultiplier = 1.0;
    private double effectiveDurationMs;
    private boolean timerInitialized;
    private boolean resetTimer;
    private volatile @NotNull LifecycleState state = LifecycleState.ACTIVE;


    public ToastBanner(@NotNull ToastHolder initialHolder) {
        this(initialHolder, currentFont());
    }

    ToastBanner(@NotNull ToastHolder initialHolder, @Nullable Font font) {
        this.holder = initialHolder;
        this.token = initialHolder.getToken().orElse(NO_TOKEN);
        this.effectiveDurationMs = safeDurationMs(initialHolder, 1.0);

        MeasuredLayout measured = measureLayout(initialHolder, font, 0L, INITIAL_MAX_BODY_LINES, Integer.MAX_VALUE);
        commitMeasuredLayout(measured);
        this.maxSlots = Mth.positiveCeilDiv(this.geometry.height(), SLOT_HEIGHT);
    }

    /** Returns the currently displayed {@link ToastHolder}. */
    public @NotNull ToastHolder holder() {
        return holder;
    }

    /** Returns whether vanilla {@link ToastManager} should play slide-in/out sounds for this banner. */
    public boolean playVanillaSound() {
        return holder.playVanillaSound();
    }

    /** Returns {@code true} while this banner is active and has not been dismissed, expired, or evicted. */
    public boolean isActive() {
        return state == LifecycleState.ACTIVE;
    }


    /**
     * Replaces the active toast content in place, bounded by the initial slot ceiling.
     *
     * @return {@code true} if applied, or {@code false} if this banner is no longer active
     */
    public boolean apply(@NotNull ToastHolder updatedHolder, boolean shouldResetTimer) {
        if (state != LifecycleState.ACTIVE) {
            return false;
        }

        long layoutElapsed = shouldResetTimer ? 0L : this.lastElapsedMs;
        double nextDurationMs = safeDurationMs(updatedHolder, lastDisplayTimeMultiplier);
        MeasuredLayout measured = measureWithinSlots(updatedHolder, currentFont(), layoutElapsed);

        this.holder = updatedHolder;
        this.effectiveDurationMs = nextDurationMs;
        commitMeasuredLayout(measured);

        if (shouldResetTimer) {
            this.resetTimer = true;
            this.lastElapsedMs = 0L;
            this.progressSmoother.reset(null);
        } else {
            this.progressSmoother.syncType(updatedHolder.getProgress());
        }
        return true;
    }

    /** Marks this banner to hide on the next {@link #update(ToastManager, long)} tick. */
    public void dismiss() {
        if (state == LifecycleState.ACTIVE) {
            state = LifecycleState.CLOSING;
        }
    }

    @Override
    public void onFinishedRendering() {
        this.state = LifecycleState.FINISHED;
    }

    @Override
    public @NotNull Object getToken() {
        return token;
    }

    @Override
    public int width() {
        return geometry.width();
    }

    @Override
    public int height() {
        return geometry.height();
    }

    // Mojang's vanilla Toast#occcupiedSlotCount() is spelled with three 'c's.
    // Returning maxSlots keeps ToastManager's slot reservation in sync across in-place updates.
    @Override
    public int occcupiedSlotCount() {
        return maxSlots;
    }

    // Aligns multi-line toasts to vanilla's 32px slot grid even when height() is not a multiple of SLOT_HEIGHT.
    @Override
    public float yPos(int firstSlotIndex) {
        return firstSlotIndex * (float) SLOT_HEIGHT;
    }

    @Override
    public @NotNull Visibility getWantedVisibility() {
        return state == LifecycleState.ACTIVE ? Visibility.SHOW : Visibility.HIDE;
    }

    @Override
    public void update(@NotNull ToastManager manager, long fullyVisibleForMs) {
        if (state != LifecycleState.ACTIVE) {
            return;
        }

        long visibleMs = Math.max(0L, fullyVisibleForMs);
        if (!timerInitialized || resetTimer) {
            lastChangedAt = visibleMs;
            resetTimer = false;
            timerInitialized = true;
        }

        long elapsed = Math.max(0L, visibleMs - lastChangedAt);
        this.lastElapsedMs = elapsed;
        double multiplier = manager.getNotificationDisplayTimeMultiplier();
        this.lastDisplayTimeMultiplier = (Double.isFinite(multiplier) && multiplier >= 0.0) ? multiplier : 1.0;
        this.effectiveDurationMs = safeDurationMs(holder, this.lastDisplayTimeMultiplier);

        if (elapsed >= effectiveDurationMs) {
            this.state = LifecycleState.CLOSING;
            return;
        }
        this.progressSmoother.update(holder.getProgress(), elapsed, effectiveDurationMs);
    }

    @Override
    public void extractRenderState(@NotNull GuiGraphicsExtractor graphics, @NotNull Font font, long fullyVisibleForMs) {
        if (!geometry.measured()) {
            commitMeasuredLayout(measureWithinSlots(holder, font, lastElapsedMs));
        }

        ToastTheme theme = holder.getTheme();
        ToastIcon icon = holder.getIcon();
        ToastIcon badge = holder.getBadgeIcon();
        ToastProgress progress = holder.getProgress();

        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, theme.backgroundSprite(), 0, 0, geometry.width(), geometry.height());
        renderIcon(graphics, icon, badge, progress);
        renderText(graphics, font, theme);
        renderProgressBar(graphics, progress);
    }

    private void renderIcon(
            @NotNull GuiGraphicsExtractor graphics,
            @NotNull ToastIcon icon,
            @NotNull ToastIcon badge,
            @NotNull ToastProgress progress
    ) {
        if (badge.isPresent()) {
            graphics.pose().pushMatrix();
            graphics.pose().scale(BADGE_SCALE, BADGE_SCALE);
            this.cachedBadge = renderIconSlot(graphics, badge, BADGE_X, BADGE_Y, this.cachedBadge);
            graphics.pose().popMatrix();
        }
        if (!icon.isPresent()) {
            return;
        }
        int height = geometry.height();
        int usableHeight = progress.isVisible() && icon.height() > height - PROGRESS_BAR_OFFSET_BOTTOM * 2
                ? (height - PROGRESS_BAR_OFFSET_BOTTOM)
                : height;
        int iconY = Math.max(0, (usableHeight - icon.height()) / 2);
        this.cachedIcon = renderIconSlot(graphics, icon, PADDING_X, iconY, this.cachedIcon);
    }

    private @NotNull CachedIcon renderIconSlot(
            @NotNull GuiGraphicsExtractor graphics,
            @NotNull ToastIcon icon,
            int x,
            int y,
            @NotNull CachedIcon cached
    ) {
        if (icon instanceof ToastIcon.Item(ItemRef ref)) {
            CachedIcon resolved = cached.resolve(ref);
            if (!resolved.stack().isEmpty()) {
                graphics.fakeItem(resolved.stack(), x, y);
            }
            return resolved;
        }
        icon.render(graphics, x, y, lastElapsedMs);
        return cached;
    }

    private void renderText(@NotNull GuiGraphicsExtractor graphics, @NotNull Font font, @NotNull ToastTheme theme) {
        int textLeft = geometry.textLeft();
        int maxTextWidth = geometry.availableTextWidth();
        int maxBodyLines = maxBodyLinesForHeight(geometry.height(), font.lineHeight);

        Component titleSource = holder.getTitle(lastElapsedMs);
        Component bodySource = holder.getBody(lastElapsedMs).orElse(null);

        this.cachedTitle = this.cachedTitle.resolve(font, titleSource, maxTextWidth);
        this.cachedBody = this.cachedBody.resolve(font, bodySource, maxTextWidth, maxBodyLines);

        if (cachedBody.lines().isEmpty()) {
            int titleY = (geometry.height() - font.lineHeight) / 2;
            graphics.text(font, cachedTitle.formatted(), textLeft, titleY, theme.titleColor(), false);
            return;
        }

        graphics.text(font, cachedTitle.formatted(), textLeft, PADDING_Y, theme.titleColor(), false);
        int lineY = PADDING_Y + LINE_STEP;
        for (FormattedCharSequence line : cachedBody.lines()) {
            graphics.text(font, line, textLeft, lineY, theme.bodyColor(), false);
            lineY += LINE_STEP;
        }
    }

    private void renderProgressBar(@NotNull GuiGraphicsExtractor graphics, @NotNull ToastProgress progress) {
        if (!progress.isVisible()) {
            return;
        }
        int barLeft = PROGRESS_BAR_INSET_X;
        int barRight = geometry.width() - PROGRESS_BAR_INSET_X;
        int barWidth = barRight - barLeft;
        if (barWidth <= 0) {
            return;
        }

        float fraction = progressSmoother.currentFraction(progress, lastElapsedMs, effectiveDurationMs);
        int barTop = geometry.height() - PROGRESS_BAR_OFFSET_BOTTOM;
        int barBottom = barTop + PROGRESS_BAR_HEIGHT;
        graphics.fill(barLeft, barTop, barRight, barBottom, PROGRESS_TRACK_COLOR);

        int fillWidth = Math.round(barWidth * fraction);
        if (fillWidth > 0) {
            graphics.fill(barLeft, barTop, barLeft + fillWidth, barBottom, progress.barColor());
        }
    }

    private @NotNull MeasuredLayout measureWithinSlots(@NotNull ToastHolder target, @Nullable Font font, long elapsedMs) {
        int maxHeight = maxSlots * SLOT_HEIGHT;
        int maxBodyLines = font != null ? maxBodyLinesForHeight(maxHeight, font.lineHeight) : INITIAL_MAX_BODY_LINES;
        return measureLayout(target, font, elapsedMs, maxBodyLines, maxHeight);
    }

    private void commitMeasuredLayout(@NotNull MeasuredLayout measured) {
        this.geometry = measured.geometry();
        this.cachedTitle = measured.title();
        this.cachedBody = measured.body();
    }

    private static @NotNull MeasuredLayout measureLayout(
            @NotNull ToastHolder target,
            @Nullable Font font,
            long elapsedMs,
            int maxBodyLines,
            int maxHeight
    ) {
        ToastTheme theme = target.getTheme();
        ToastIcon icon = target.getIcon();
        ToastIcon badge = target.getBadgeIcon();
        int textLeft = contentLeft(icon, badge);

        if (font == null) {
            BannerGeometry unmeasured = new BannerGeometry(textLeft, theme.minWidth(), SLOT_HEIGHT, false);
            return new MeasuredLayout(unmeasured, CachedTitle.EMPTY, CachedBody.EMPTY);
        }

        Component sourceTitle = target.getTitle(elapsedMs);
        Component sourceBody = target.getBody(elapsedMs).orElse(null);

        int maxTextWidth = availableTextWidth(theme.maxWidth(), textLeft);
        FormattedCharSequence title = truncateLine(font, sourceTitle, maxTextWidth);
        List<FormattedCharSequence> bodyLines = wrapBodyLines(font, sourceBody, maxTextWidth, maxBodyLines);

        int widestLine = font.width(title);
        for (FormattedCharSequence line : bodyLines) {
            widestLine = Math.max(widestLine, font.width(line));
        }

        int width = Math.clamp(textLeft + widestLine + PADDING_X, theme.minWidth(), theme.maxWidth());
        int iconMinHeight = icon.isPresent() ? (icon.height() + PADDING_Y + CONTENT_BOTTOM_PADDING) : SLOT_HEIGHT;
        int textHeight = bodyLines.size() <= 1
                ? SLOT_HEIGHT
                : PADDING_Y + bodyLines.size() * LINE_STEP + font.lineHeight + CONTENT_BOTTOM_PADDING;
        int height = Math.clamp(Math.max(iconMinHeight, textHeight), SLOT_HEIGHT, maxHeight);

        BannerGeometry measuredGeometry = new BannerGeometry(textLeft, width, height, true);
        int finalTextWidth = measuredGeometry.availableTextWidth();
        int finalMaxBodyLines = maxBodyLinesForHeight(height, font.lineHeight);
        return new MeasuredLayout(
                measuredGeometry,
                new CachedTitle(sourceTitle, finalTextWidth, title),
                new CachedBody(sourceBody, finalTextWidth, finalMaxBodyLines, bodyLines)
        );
    }

    private static @Nullable Font currentFont() {
        Minecraft client = Minecraft.getInstance();
        return client != null ? client.font : null;
    }

    private static int contentLeft(@NotNull ToastIcon icon, @NotNull ToastIcon badge) {
        if (icon.isPresent()) {
            return PADDING_X + icon.width() + ICON_GAP;
        }
        if (badge.isPresent()) {
            return Math.round((BADGE_X + badge.width()) * BADGE_SCALE) + ICON_GAP;
        }
        return PADDING_X;
    }

    private static int availableTextWidth(int boxWidth, int textLeft) {
        return Math.max(1, boxWidth - textLeft - PADDING_X);
    }

    private static int maxBodyLinesForHeight(int availableHeight, int lineHeight) {
        int usable = availableHeight - PADDING_Y - CONTENT_BOTTOM_PADDING - lineHeight;
        return Math.max(0, usable / LINE_STEP);
    }

    private static @NotNull FormattedCharSequence truncateLine(@NotNull Font font, @NotNull Component text, int maxWidth) {
        if (text.getString().indexOf('\n') < 0 && font.width(text) <= maxWidth) {
            return text.getVisualOrderText();
        }
        int ellipsisWidth = font.width(ELLIPSIS);
        if (maxWidth <= ellipsisWidth) {
            return Language.getInstance().getVisualOrder(font.substrByWidth(text, maxWidth));
        }
        FormattedText head = font.substrByWidth(text, maxWidth - ellipsisWidth);
        return Language.getInstance().getVisualOrder(FormattedText.composite(head, FormattedText.of(ELLIPSIS)));
    }

    private static @NotNull List<FormattedCharSequence> wrapBodyLines(
            @NotNull Font font,
            @Nullable Component body,
            int maxWidth,
            int maxLines
    ) {
        if (maxLines <= 0 || body == null || body.getString().isEmpty()) {
            return List.of();
        }
        List<FormattedCharSequence> split = font.split(body, maxWidth);
        return split.size() > maxLines ? List.copyOf(split.subList(0, maxLines)) : List.copyOf(split);
    }

    private static double safeDurationMs(@NotNull ToastHolder target, double multiplier) {
        Duration duration = target.getDuration();
        if (duration.isNegative() || duration.isZero()) {
            return 0.0;
        }
        double safeMultiplier = (Double.isFinite(multiplier) && multiplier >= 0.0) ? multiplier : 1.0;
        if (safeMultiplier == 0.0) {
            return 0.0;
        }
        try {
            return duration.toMillis() * safeMultiplier;
        } catch (ArithmeticException overflow) {
            return Double.POSITIVE_INFINITY;
        }
    }

    private record BannerGeometry(int textLeft, int width, int height, boolean measured) {
        int availableTextWidth() {
            return ToastBanner.availableTextWidth(width, textLeft);
        }
    }

    private record CachedTitle(@Nullable Component source, int maxWidth, @NotNull FormattedCharSequence formatted) {
        static final @NotNull CachedTitle EMPTY = new CachedTitle(null, -1, FormattedCharSequence.EMPTY);

        @NotNull CachedTitle resolve(@NotNull Font font, @NotNull Component nextSource, int nextMaxWidth) {
            if (nextSource.equals(source) && nextMaxWidth == maxWidth) {
                return this;
            }
            return new CachedTitle(nextSource, nextMaxWidth, truncateLine(font, nextSource, nextMaxWidth));
        }
    }

    private record CachedBody(
            @Nullable Component source,
            int maxWidth,
            int maxLines,
            @NotNull List<FormattedCharSequence> lines
    ) {
        static final @NotNull CachedBody EMPTY = new CachedBody(null, -1, -1, List.of());

        private CachedBody {
            lines = List.copyOf(lines);
        }

        @NotNull CachedBody resolve(@NotNull Font font, @Nullable Component nextSource, int nextMaxWidth, int nextMaxLines) {
            if (Objects.equals(nextSource, source) && nextMaxWidth == maxWidth && nextMaxLines == maxLines) {
                return this;
            }
            return new CachedBody(nextSource, nextMaxWidth, nextMaxLines, wrapBodyLines(font, nextSource, nextMaxWidth, nextMaxLines));
        }
    }

    private record CachedIcon(@Nullable ItemStackTemplate template, @NotNull ItemStack stack) {
        static final @NotNull CachedIcon EMPTY = new CachedIcon(null, ItemStack.EMPTY);

        @NotNull CachedIcon resolve(@NotNull ItemRef ref) {
            ItemStackTemplate nextTemplate = ref.resolveTemplate().orElse(null);
            if (nextTemplate == null) {
                return EMPTY;
            }
            if (nextTemplate == template) {
                return this;
            }
            return new CachedIcon(nextTemplate, nextTemplate.create());
        }
    }

    private record MeasuredLayout(
            @NotNull BannerGeometry geometry,
            @NotNull CachedTitle title,
            @NotNull CachedBody body
    ) {}

    private static final class ProgressSmoother {
        private float value = Float.NaN;
        private long lastSampleMs = -1L;
        private @Nullable Class<? extends ToastProgress> lastType;

        void reset(@Nullable Class<? extends ToastProgress> nextType) {
            this.value = Float.NaN;
            this.lastSampleMs = -1L;
            this.lastType = nextType;
        }

        void syncType(@NotNull ToastProgress progress) {
            Class<? extends ToastProgress> nextType = progress.isVisible() ? progress.getClass() : null;
            if (nextType != lastType) {
                reset(nextType);
            }
        }

        void update(@NotNull ToastProgress progress, long elapsedMs, double durationMs) {
            switch (progress) {
                case ToastProgress.None ignored -> reset(null);
                case ToastProgress.Countdown countdown -> {
                    if (lastType != ToastProgress.Countdown.class) {
                        reset(ToastProgress.Countdown.class);
                    }
                    value = sampleClamped(countdown, elapsedMs, durationMs);
                    lastSampleMs = Util.getMillis();
                }
                case ToastProgress.Determinate _, ToastProgress.Live _ -> {
                    syncType(progress);
                    long nowMs = Util.getMillis();
                    float target = sampleClamped(progress, elapsedMs, durationMs);
                    if (Float.isNaN(value) || lastSampleMs < 0L) {
                        value = target;
                    } else {
                        long deltaMs = Math.max(0L, nowMs - lastSampleMs);
                        float alpha = 1.0f - (float) Math.exp(-deltaMs / PROGRESS_SMOOTHING_TAU_MS);
                        value = Mth.clampedLerp(alpha, value, target);
                    }
                    lastSampleMs = nowMs;
                }
            }
        }

        float currentFraction(@NotNull ToastProgress progress, long elapsedMs, double durationMs) {
            float fraction = Float.isNaN(value) ? sampleClamped(progress, elapsedMs, durationMs) : value;
            return Float.isFinite(fraction) ? Math.clamp(fraction, 0.0f, 1.0f) : 0.0f;
        }

        private static float sampleClamped(@NotNull ToastProgress progress, long elapsedMs, double durationMs) {
            float raw = progress.sample(elapsedMs, durationMs);
            return Float.isFinite(raw) ? Math.clamp(raw, 0.0f, 1.0f) : 0.0f;
        }
    }
}
