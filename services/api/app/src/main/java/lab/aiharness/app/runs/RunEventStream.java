package lab.aiharness.app.runs;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import lab.aiharness.app.runs.RunStore.RunEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * A run's events as Server-Sent Events, as they are saved: NestJS's {@code @Sse()} returning an
 * Observable. Each message's data is the whole event, as in {@code GET /runs/{id}/events}; its
 * {@code id} is the event's sequence number, so a client that reconnects with
 * {@code Last-Event-ID} gets exactly the events it missed, even from another instance after a
 * restart. The stream reads the {@code run_events} table (every 250 ms while the run is quiet),
 * not memory, so it sees what any worker in any process saved. It closes after the run's last
 * event.
 */
@Component
class RunEventStream {

    private static final Logger log = LoggerFactory.getLogger(RunEventStream.class);

    /** The events a run ends with: after one of these, nothing more comes. */
    static final Set<String> LAST_EVENTS = Set.of("run.finished", "run.cancelled", "run.failed");

    private static final Duration POLL = Duration.ofMillis(250);
    /** A comment line now and then, so proxies don't close a stream while the model thinks. */
    private static final Duration KEEP_ALIVE = Duration.ofSeconds(15);
    /** After this, the client reconnects (EventSource does it on its own) and carries on. */
    private static final Duration MAX_OPEN = Duration.ofHours(1);

    private final RunStore store;

    RunEventStream(RunStore store) {
        this.store = store;
    }

    /** Streams the run's events after {@code afterSeq} (0 for all of them). */
    SseEmitter open(UUID runId, int afterSeq) {
        SseEmitter emitter = new SseEmitter(MAX_OPEN.toMillis());
        AtomicBoolean closed = new AtomicBoolean();
        emitter.onCompletion(() -> closed.set(true));
        emitter.onTimeout(() -> closed.set(true));
        emitter.onError(e -> closed.set(true));
        Thread.ofVirtual().name("run-events-" + runId).start(() -> {
            try {
                send(runId, afterSeq, emitter, closed);
            } catch (IOException e) {
                closed.set(true); // the client went away
            } catch (InterruptedException e) {
                emitter.complete();
            } catch (RuntimeException e) {
                log.warn("Event stream of run {} failed", runId, e);
                emitter.completeWithError(e);
            }
        });
        return emitter;
    }

    private void send(UUID runId, int afterSeq, SseEmitter emitter, AtomicBoolean closed)
            throws IOException, InterruptedException {
        int last = afterSeq;
        long quietSince = System.nanoTime();
        while (!closed.get()) {
            List<RunEvent> events = store.eventsAfter(runId, last);
            for (RunEvent event : events) {
                emitter.send(SseEmitter.event()
                        .id(Integer.toString(event.seq()))
                        .name(event.type())
                        .data(RunEventView.of(event), MediaType.APPLICATION_JSON));
                last = event.seq();
                if (LAST_EVENTS.contains(event.type())) {
                    emitter.complete();
                    return;
                }
            }
            if (!events.isEmpty()) {
                quietSince = System.nanoTime();
                continue;
            }
            if (store.find(runId).map(run -> run.status().isFinal()).orElse(true)) {
                emitter.complete(); // finished, and every event sent: a safety net for old runs
                return;
            }
            if (System.nanoTime() - quietSince >= KEEP_ALIVE.toNanos()) {
                emitter.send(SseEmitter.event().comment("keep-alive"));
                quietSince = System.nanoTime();
            }
            Thread.sleep(POLL);
        }
    }
}
