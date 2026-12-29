package dev.zombieworld.audit;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

final class AuditDelivery {
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(
            1, 1, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(64),
            job -> new Thread(job, "Zombie World audit delivery"));
    private final AtomicInteger dropped = new AtomicInteger();
    private volatile AuditDestination destination;
    private volatile String lastResult = "no deliveries yet";
    private HttpClient client;

    AuditDelivery(AuditDestination destination) {
        this.destination = destination;
    }

    void configure(AuditDestination next) {
        destination = next;
        worker.getQueue().clear();
        lastResult = "no deliveries yet";
        dropped.set(0);
    }

    boolean publish(String message) {
        AuditDestination target = destination;
        if (target == null) {
            return false;
        }
        String stamped = "[Zombie World / " + Instant.now() + "] " + message;
        try {
            worker.execute(() -> {
                if (destination == target) {
                    String result = send(target, stamped);
                    if (destination == target) {
                        lastResult = result;
                    }
                }
            });
            return true;
        } catch (RejectedExecutionException full) {
            dropped.incrementAndGet();
            return false;
        }
    }

    String status() {
        AuditDestination target = destination;
        if (target == null) {
            return "Audit delivery is unconfigured.";
        }
        return target.platform() + " configured. Last delivery: " + lastResult
                + ". Queued: " + worker.getQueue().size() + ". Dropped: " + dropped.get() + ".";
    }

    void stop() {
        // Keep the shutdown notification behind at most one in-flight request.
        worker.getQueue().clear();
        publish("Dedicated server stopping.");
        worker.shutdown();
    }

    private String send(AuditDestination target, String message) {
        try {
            if (client == null) {
                client = HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(3))
                        .followRedirects(HttpClient.Redirect.NEVER)
                        .build();
            }
            var request = HttpRequest.newBuilder(target.uri())
                    .timeout(Duration.ofSeconds(5))
                    .header("Content-Type", "application/json; charset=UTF-8")
                    .POST(HttpRequest.BodyPublishers.ofString(target.payload(message)))
                    .build();
            var response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (var body = response.body()) {
                int code = response.statusCode();
                return code >= 200 && code < 300 ? "delivered (HTTP " + code + ")" : "failed (HTTP " + code + ")";
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return "interrupted";
        } catch (IOException | RuntimeException failed) {
            // Request URLs and exception messages may contain credentials.
            return "transport error";
        }
    }
}
