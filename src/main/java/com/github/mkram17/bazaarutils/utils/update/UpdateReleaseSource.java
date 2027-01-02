package com.github.mkram17.bazaarutils.utils.update;

import com.github.mkram17.bazaarutils.core.module.BazaarUtilsBinding;

import net.fabricmc.loader.api.SemanticVersion;
import org.jspecify.annotations.NullMarked;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Contract for a pluggable release metadata provider queried by {@link UpdateManager}.
 */
@NullMarked
public interface UpdateReleaseSource {
    UpdateRelease.SourceId id();

    CompletableFuture<List<UpdateRelease>> fetchReleases(SemanticVersion minecraftVersion);

    // ── Nested Types ──────────────────────────────────────────────────────

    /** Registers an {@link UpdateReleaseSource} implementation ordered by priority (lower runs first). */
    @BazaarUtilsBinding(contract = UpdateReleaseSource.class)
    @Target(ElementType.TYPE)
    @Retention(RetentionPolicy.CLASS)
    @interface UpdateSource {
        int priority() default 0;
    }
}
