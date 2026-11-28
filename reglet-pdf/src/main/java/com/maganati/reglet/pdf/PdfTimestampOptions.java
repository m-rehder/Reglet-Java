package com.maganati.reglet.pdf;

import com.maganati.reglet.DocumentValidationException;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.function.UnaryOperator;

/**
 * A time-stamp authority for a PAdES baseline B-T signature (OF-E03): the writer asks it for a timestamp token over the
 * signature value and embeds the token as an unsigned attribute.
 */
public final class PdfTimestampOptions implements Cloneable {
    private UnaryOperator<byte[]> responder;
    private String url;
    private String policy;

    /** Creates options without a responder or URL. */
    public PdfTimestampOptions() {}

    /** The transport: receives the DER of a {@code TimeStampReq} (RFC 3161) and returns the DER of the {@code TimeStampResp}. */
    public UnaryOperator<byte[]> responder() {
        return responder;
    }

    /** Returns a copy with {@link #responder()} set. */
    public PdfTimestampOptions withResponder(UnaryOperator<byte[]> value) {
        PdfTimestampOptions copy = copy();
        copy.responder = value;
        return copy;
    }

    /** The URL of a TSA (RFC 3161 over HTTP); ignored when {@link #responder()} is set. */
    public String url() {
        return url;
    }

    /** Returns a copy with {@link #url()} set. */
    public PdfTimestampOptions withUrl(String value) {
        PdfTimestampOptions copy = copy();
        copy.url = value;
        return copy;
    }

    /** The policy the TSA should apply (RFC 3161 {@code reqPolicy}); null leaves the choice to the authority. */
    public String policy() {
        return policy;
    }

    /** Returns a copy with {@link #policy()} set. */
    public PdfTimestampOptions withPolicy(String value) {
        PdfTimestampOptions copy = copy();
        copy.policy = value;
        return copy;
    }

    /** Whether a timestamp is configured (a responder or a URL). */
    boolean isConfigured() {
        return responder != null || (url != null && !url.isEmpty());
    }

    /** Sends the request to the configured TSA and returns the response. */
    byte[] request(byte[] request) {
        if (responder != null) {
            byte[] response = responder.apply(request);
            if (response == null) {
                throw new DocumentValidationException("The time-stamp responder returned nothing.");
            }
            return response;
        }
        if (url == null || url.isEmpty()) {
            throw new IllegalStateException("The timestamp has neither a responder nor a URL.");
        }
        // RFC 3161 over HTTP: POST with content type application/timestamp-query.
        try {
            HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(30)).build();
            HttpRequest post = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30)).header("Content-Type", "application/timestamp-query")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(request)).build();
            HttpResponse<byte[]> response = client.send(post, HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() < 200 || response.statusCode() > 299) {
                throw new IOException("Response status code does not indicate success: " + response.statusCode() + ".");
            }
            return response.body();
        } catch (IOException | IllegalArgumentException exception) {
            throw new DocumentValidationException("The time-stamp authority at '" + url + "' did not answer: " + exception.getMessage(), exception);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new DocumentValidationException("The time-stamp authority at '" + url + "' did not answer: interrupted", exception);
        }
    }

    private PdfTimestampOptions copy() {
        try {
            return (PdfTimestampOptions) clone();
        } catch (CloneNotSupportedException exception) {
            throw new AssertionError(exception);
        }
    }
}
