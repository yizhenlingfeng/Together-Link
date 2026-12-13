package mchorse.bbs_together.network;

import mchorse.bbs_together.TogetherSettings;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/** A cancellable HTTP request to the CDN address shown in an asset review. */
final class CdnDownloader {
    private static final HttpClient HTTP = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(10))
        .followRedirects(HttpClient.Redirect.NEVER)
        .build();
    private static final long MAX_CDN_BYTES = 512L * 1024L * 1024L;

    private CdnDownloader() {}

    static Source configured() {
        if (TogetherSettings.cdnUrl == null || TogetherSettings.cdnToken == null) return null;
        String address = (String) TogetherSettings.cdnUrl.get();
        if (address == null || address.isBlank()) return null;
        try {
            URI base = URI.create(address.trim()).normalize();
            if (!("https".equalsIgnoreCase(base.getScheme()) || "http".equalsIgnoreCase(base.getScheme()))
                || base.getHost() == null || base.getRawUserInfo() != null
                || base.getRawQuery() != null || base.getRawFragment() != null) return null;
            String token = (String) TogetherSettings.cdnToken.get();
            return new Source(base, token == null ? "" : token.trim());
        }
        catch (IllegalArgumentException e) {
            return null;
        }
    }

    record Source(URI base, String token) {
        boolean serves(long bytes) {
            return bytes > 0L && bytes <= MAX_CDN_BYTES;
        }

        private URI fileUri(String path) {
            StringBuilder url = new StringBuilder(base.toASCIIString());
            for (String segment : path.split("/")) {
                if (url.charAt(url.length() - 1) != '/') url.append('/');
                url.append(URLEncoder.encode(segment, StandardCharsets.UTF_8).replace("+", "%20"));
            }
            return URI.create(url.toString());
        }
    }

    static final class Download implements AutoCloseable {
        private CompletableFuture<HttpResponse<InputStream>> pending;
        private InputStream body;
        private boolean closed;

        InputStream open(Source source, String path, long expectedSize, TogetherClientConsent.Session session,
                         BooleanSupplier allowed) throws Exception {
            HttpRequest.Builder builder = HttpRequest.newBuilder(source.fileUri(path))
                .timeout(Duration.ofSeconds(30)).header("Accept", "application/octet-stream").GET();
            if (!source.token.isEmpty()) builder.header("Authorization", "Bearer " + source.token);
            CompletableFuture<HttpResponse<InputStream>> request;
            synchronized (session) {
                synchronized (this) {
                    if (closed || !session.active() || !allowed.getAsBoolean()) throw new IOException("CDN approval expired");
                    request = HTTP.sendAsync(builder.build(), HttpResponse.BodyHandlers.ofInputStream());
                    pending = request;
                }
            }
            HttpResponse<InputStream> response = request.get(30, TimeUnit.SECONDS);
            synchronized (this) {
                if (closed || !allowed.getAsBoolean() || response.statusCode() != 200
                    || response.headers().firstValueAsLong("Content-Length").orElse(expectedSize) != expectedSize) {
                    response.body().close();
                    throw new IOException("CDN response does not match the approved asset");
                }
                body = response.body();
                return body;
            }
        }

        @Override
        public void close() {
            InputStream stream;
            CompletableFuture<HttpResponse<InputStream>> request;
            synchronized (this) {
                closed = true;
                stream = body;
                request = pending;
                body = null;
                pending = null;
            }
            if (request != null && !request.cancel(true) && stream == null
                && !request.isCompletedExceptionally()) {
                HttpResponse<InputStream> response = request.getNow(null);
                if (response != null) stream = response.body();
            }
            if (stream != null) {
                try { stream.close(); }
                catch (IOException ignored) {}
            }
        }
    }
}
