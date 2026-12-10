import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * Zero-dependency Java 21 live stream reader for Wikimedia EventStreams.
 *
 * Connects to the open public SSE feed https://stream.wikimedia.org/v2/stream/recentchange
 * and writes each event as a single JSONL line to stdout for FacetDash `flow` ingestion.
 *
 * Usage:
 *   java sources/StreamWikimedia.java
 *   java sources/StreamWikimedia.java --limit 500
 */
public class StreamWikimedia {
    private static final String STREAM_URL = "https://stream.wikimedia.org/v2/stream/recentchange";
    private static final String USER_AGENT = "FacetDash-LiveStream-Demo/0.1 (https://facetda.sh; open-source analytics demo)";

    public static void main(String[] args) throws Exception {
        long limit = 0L;
        for (int i = 0; i < args.length; i++) {
            if ("--limit".equals(args[i]) && i + 1 < args.length) {
                limit = Long.parseLong(args[++i]);
            }
        }

        PrintStream utf8Out = new PrintStream(System.out, true, StandardCharsets.UTF_8);

        HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(15))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

        long emitted = 0L;
        while (true) {
            HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(STREAM_URL))
                .header("User-Agent", USER_AGENT)
                .header("Accept", "text/event-stream")
                .GET()
                .build();

            try {
                HttpResponse<java.io.InputStream> resp = client.send(req, HttpResponse.BodyHandlers.ofInputStream());
                if (resp.statusCode() != 200) {
                    System.err.println("[StreamWikimedia] HTTP " + resp.statusCode() + " from Wikimedia EventStreams; retrying in 3s...");
                    Thread.sleep(3000);
                    continue;
                }

                try (BufferedReader reader = new BufferedReader(new InputStreamReader(resp.body(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (!line.startsWith("data: ")) continue;
                        String json = line.substring(6).trim();
                        if (!json.startsWith("{") || !json.endsWith("}")) continue;

                        utf8Out.println(json);
                        if (utf8Out.checkError()) return; // Downstream pipe closed cleanly

                        emitted++;
                        if (limit > 0 && emitted >= limit) return;
                    }
                }
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception ex) {
                System.err.println("[StreamWikimedia] Stream disconnected (" + ex.getMessage() + "); reconnecting in 3s...");
                try {
                    Thread.sleep(3000);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }
}
