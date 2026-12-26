package com.github.mkram17.bazaarutils.utils.update.source;

import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsWorkerExecutor;
import com.github.mkram17.bazaarutils.utils.update.UpdateRelease;
import com.github.mkram17.bazaarutils.utils.update.VersionSupport;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Supplier;

/**
 * Shared HTTP transport for update checks and JAR downloads running on {@link BazaarUtilsWorkerExecutor#io()}.
 */
@BazaarUtilsModule
public final class UpdateHttpClient {
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration JSON_REQUEST_TIMEOUT = Duration.ofSeconds(15);
    private static final Duration DOWNLOAD_TIMEOUT = Duration.ofSeconds(60);
    private static final int COPY_BUFFER_SIZE = 8192;

    private final @NotNull Supplier<String> userAgentSupplier;
    private volatile @Nullable HttpClient client;

    public UpdateHttpClient() {
        this(() -> defaultUserAgent(VersionSupport.Installation.current().modVersion().getFriendlyString()));
    }

    UpdateHttpClient(@NotNull String userAgent) {
        this(() -> userAgent);
    }

    private UpdateHttpClient(@NotNull Supplier<String> userAgentSupplier) {
        this.userAgentSupplier = userAgentSupplier;
        this.client = null;
    }

    UpdateHttpClient(@NotNull HttpClient client, @NotNull String userAgent) {
        this.userAgentSupplier = () -> userAgent;
        this.client = client;
    }

    private @NotNull HttpClient client() {
        HttpClient current = client;
        if (current != null) {
            return current;
        }
        synchronized (this) {
            current = client;
            if (current == null) {
                current = HttpClient.newBuilder()
                        .executor(BazaarUtilsWorkerExecutor.io())
                        .followRedirects(HttpClient.Redirect.NORMAL)
                        .connectTimeout(CONNECT_TIMEOUT)
                        .build();
                client = current;
            }
            return current;
        }
    }

    public static @NotNull String defaultUserAgent(@NotNull String modVersion) {
        return "Bazaar-Utils/" + modVersion + " (https://github.com/mkram17/Bazaar-Utils)";
    }

    public @NotNull CompletableFuture<String> getJson(
            @NotNull URI uri,
            @NotNull Map<String, String> extraHeaders
    ) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri)
                .GET()
                .timeout(JSON_REQUEST_TIMEOUT)
                .header("User-Agent", userAgentSupplier.get());
        extraHeaders.forEach(builder::header);

        return client().sendAsync(builder.build(), HttpResponse.BodyHandlers.ofString())
                .thenApply(response -> {
                    int status = response.statusCode();
                    if (status < 200 || status >= 300) {
                        throw new CompletionException(httpFailure(uri, response));
                    }
                    return response.body();
                });
    }

    public @NotNull CompletableFuture<DownloadedFile> downloadToFile(
            @NotNull URI uri,
            @NotNull Path destination,
            @Nullable UpdateRelease.Algorithm digestAlgorithm
    ) {
        HttpRequest request = HttpRequest.newBuilder(uri)
                .GET()
                .timeout(DOWNLOAD_TIMEOUT)
                .header("User-Agent", userAgentSupplier.get())
                .build();

        return client().sendAsync(request, HttpResponse.BodyHandlers.ofInputStream())
                .thenApply(response -> {
                    int status = response.statusCode();
                    if (status < 200 || status >= 300) {
                        try (InputStream body = response.body()) {
                            // Drain/close response stream on non-2xx responses.
                        } catch (IOException ignored) {
                            // Best-effort close.
                        }
                        throw new CompletionException(httpFailure(uri, response));
                    }
                    try {
                        Path parent = destination.getParent();
                        if (parent != null) {
                            Files.createDirectories(parent);
                        }
                        return streamToDisk(response.body(), destination, digestAlgorithm);
                    } catch (IOException exception) {
                        try {
                            Files.deleteIfExists(destination);
                        } catch (IOException ignored) {
                            // Best-effort cleanup of partial download.
                        }
                        throw new CompletionException(exception);
                    }
                });
    }

    private static @NotNull DownloadedFile streamToDisk(
            @NotNull InputStream input,
            @NotNull Path destination,
            @Nullable UpdateRelease.Algorithm digestAlgorithm
    ) throws IOException {
        MessageDigest digest = digestAlgorithm != null ? createDigest(digestAlgorithm) : null;
        long totalBytes = 0L;

        try (InputStream source = digest != null ? new DigestInputStream(input, digest) : input;
             OutputStream out = Files.newOutputStream(destination)) {
            byte[] buffer = new byte[COPY_BUFFER_SIZE];
            int read;
            while ((read = source.read(buffer)) != -1) {
                out.write(buffer, 0, read);
                totalBytes += read;
            }
        }

        String digestHex = digest != null ? HexFormat.of().formatHex(digest.digest()) : null;
        return new DownloadedFile(destination, totalBytes, digestHex);
    }

    private static @NotNull MessageDigest createDigest(@NotNull UpdateRelease.Algorithm algorithm) {
        try {
            return MessageDigest.getInstance(algorithm.jcaName());
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("Missing digest algorithm: " + algorithm.jcaName(), exception);
        }
    }

    private static @NotNull IOException httpFailure(@NotNull URI uri, @NotNull HttpResponse<?> response) {
        int status = response.statusCode();
        if (status == 429 || (status == 403 && "0".equals(response.headers().firstValue("x-ratelimit-remaining").orElse("")))) {
            String reset = response.headers().firstValue("x-ratelimit-reset").orElse("unknown");
            return new IOException("HTTP " + status + " rate limit exceeded for " + uri + " (reset=" + reset + ")");
        }
        return new IOException("HTTP " + status + " fetching " + uri);
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    public record DownloadedFile(
            @NotNull Path path,
            long sizeBytes,
            @Nullable String digestHex
    ) {}
}
