package com.github.mkram17.bazaarutils.utils.dev.dumps;

import org.jetbrains.annotations.NotNull;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Bounded in-memory store of captured error/debug dumps addressable via {@code /bu debug copy <id>}.
 */
public final class CapturedDumpStore {
    private static final int CAPACITY = 32;
    private static final AtomicInteger NEXT_ID = new AtomicInteger(0);

    private static final Map<String, String> DUMPS = new LinkedHashMap<>(CAPACITY + 1, 0.75f, false) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
            return size() > CAPACITY;
        }
    };

    private CapturedDumpStore() {}

    public static synchronized @NotNull String store(@NotNull String fencedMarkdown) {
        String id = Integer.toHexString(NEXT_ID.incrementAndGet());
        DUMPS.put(id, fencedMarkdown);
        return id;
    }

    public static synchronized @NotNull Optional<String> get(@NotNull String id) {
        return Optional.ofNullable(DUMPS.get(id));
    }
}