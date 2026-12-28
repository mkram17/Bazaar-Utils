package com.github.mkram17.bazaarutils.utils;

import org.jetbrains.annotations.NotNull;

import java.util.concurrent.atomic.AtomicReference;

/**
 * Contract for any state holder whose mutations advance a monotonic generation {@link Token}.
 * Implementors can back this with a plain {@code @Getter private GenerationKeyed.Token generation = Token.initial();}
 * field (single-threaded) or a thread-safe {@link Counter} via {@link #counter()}.
 */
@FunctionalInterface
public interface GenerationKeyed {
    @NotNull Token getGeneration();

    static @NotNull Counter counter() {
        return new Counter();
    }

    /**
     * Immutable, identity-compared generation marker carrying a monotonic sequence number
     * for diagnostics. Distinct {@link #initial()} instances are never equal across sources.
     */
    final class Token {
        private final long id;

        private Token(long id) {
            this.id = id;
        }

        public static @NotNull Token initial() {
            return new Token(0L);
        }

        public @NotNull Token next() {
            return new Token(id + 1L);
        }

        public long id() {
            return id;
        }

        @Override
        public String toString() {
            return "Generation#" + id;
        }
    }

    final class Counter implements GenerationKeyed {
        private final AtomicReference<Token> current = new AtomicReference<>(Token.initial());

        public @NotNull Token bump() {
            return current.updateAndGet(Token::next);
        }

        @Override
        public @NotNull Token getGeneration() {
            return current.get();
        }
    }
}
