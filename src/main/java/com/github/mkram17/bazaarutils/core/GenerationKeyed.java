package com.github.mkram17.bazaarutils.core;

import org.jspecify.annotations.NullMarked;

import java.util.concurrent.atomic.AtomicReference;

/**
 * Contract for any state holder whose mutations advance a monotonic generation {@link Token}.
 * Implementors can back this with a plain {@code @Getter private GenerationKeyed.Token generation = Token.initial();}
 * field (single-threaded) or a thread-safe {@link Counter} via {@link #counter()}.
 */
@NullMarked
@FunctionalInterface
public interface GenerationKeyed {
    Token getGeneration();

    static Counter counter() {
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

        public static Token initial() {
            return new Token(0L);
        }

        public Token next() {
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

        public Token bump() {
            return current.updateAndGet(Token::next);
        }

        @Override
        public Token getGeneration() {
            return current.get();
        }
    }
}
