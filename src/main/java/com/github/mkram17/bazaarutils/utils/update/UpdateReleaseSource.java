package com.github.mkram17.bazaarutils.utils.update;

import com.github.mkram17.bazaarutils.core.module.BazaarUtilsBinding;
import net.fabricmc.loader.api.SemanticVersion;
import org.jetbrains.annotations.NotNull;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Contract for a pluggable release metadata provider queried by {@link UpdateManager}.
 */
public interface UpdateReleaseSource {
    @NotNull UpdateRelease.SourceId id();

    @NotNull CompletableFuture<List<UpdateRelease>> fetchReleases(@NotNull SemanticVersion minecraftVersion);

    // ── Nested Types ──────────────────────────────────────────────────────

    /** Registers an {@link UpdateReleaseSource} implementation ordered by priority (lower runs first). */
    @BazaarUtilsBinding(contract = UpdateReleaseSource.class)
    @Retention(RetentionPolicy.CLASS)
    @Target(ElementType.TYPE)
    @interface UpdateSource {
        int priority() default 0;
    }
}
