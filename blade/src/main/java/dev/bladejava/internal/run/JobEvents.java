package dev.bladejava.internal.run;

import dev.bladejava.internal.model.JsonCodec;
import dev.bladejava.internal.model.Logs;
import dev.bladejava.internal.model.Problems;

import dev.bladejava.internal.run.Journal.Entry;
import dev.bladejava.internal.run.Journal.Standing;
import dev.bladejava.internal.run.Journal.State;
import dev.bladejava.internal.run.Journal.Step;
import java.lang.System.Logger.Level;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Live pub/sub hub for Server-Sent Events on {@code GET /api/blade/jobs/{id}/events}.
 * Broadcasts {@code step}, {@code show}, {@code retry}, and {@code state} events for jobs running on this server,
 * and runs a single shared DB poller to fan out cross-server job updates without per-stream database polling.
 */
public final class JobEvents {
    private static final int QUEUE_LIMIT = 4096;
    private static final long POLL_INTERVAL_MS = 200L;
    private static final Event CLOSE_SIGNAL = new Event("", "", true);

    public record PollBatch(List<Entry> entries, Map<Long, List<Step>> steps) {}

    @FunctionalInterface
    public interface Poller {
        PollBatch poll(List<Long> jobIds) throws Exception;
    }

    private static final class PublishedState {
        final Map<Integer, String> steps = new ConcurrentHashMap<>();
        volatile String state;
    }

    public record Event(String type, String data, boolean terminal) {
        public String formatSse() {
            var out = new StringBuilder();
            out.append("event: ").append(type).append('\n');
            var normalized = data.replace("\r\n", "\n").replace('\r', '\n');
            int start = 0;
            while (true) {
                int nl = normalized.indexOf('\n', start);
                if (nl < 0) {
                    out.append("data: ").append(normalized, start, normalized.length()).append('\n');
                    break;
                }
                out.append("data: ").append(normalized, start, nl).append('\n');
                start = nl + 1;
            }
            out.append('\n');
            return out.toString();
        }
    }

    public final class Subscription implements AutoCloseable {
        private final long jobId;
        private final BlockingQueue<Event> queue = new LinkedBlockingQueue<>(QUEUE_LIMIT);

        private Subscription(long jobId) {
            this.jobId = jobId;
        }

        public void offer(Event event) {
            if (!queue.offer(event)) {
                // Drop oldest non-terminal show event if consumer falls far behind.
                queue.poll();
                queue.offer(event);
            }
        }

        public Event poll(long timeout, TimeUnit unit) throws InterruptedException {
            return queue.poll(timeout, unit);
        }

        public boolean isCloseSignal(Event event) {
            return event == CLOSE_SIGNAL;
        }

        @Override
        public void close() {
            subscribers.computeIfPresent(jobId, (_, set) -> {
                set.remove(this);
                if (set.isEmpty()) {
                    published.remove(jobId);
                    return null;
                }
                return set;
            });
        }
    }

    // Guarded by ConcurrentHashMap; published entries are pruned atomically when the last subscriber for a job leaves.
    private final Map<Long, Set<Subscription>> subscribers = new ConcurrentHashMap<>();
    private final Map<Long, PublishedState> published = new ConcurrentHashMap<>();
    private final Semaphore pollWake = new Semaphore(0);
    private final AtomicBoolean pollerStarted = new AtomicBoolean();
    private volatile Poller poller;
    private volatile boolean closed;

    public void setPoller(Poller poller) {
        this.poller = poller;
        if (!subscribers.isEmpty()) {
            ensurePoller();
            pollWake.release();
        }
    }

    public Subscription subscribe(long jobId) {
        var sub = new Subscription(jobId);
        if (closed) {
            sub.offer(CLOSE_SIGNAL);
            return sub;
        }
        boolean[] addedJob = {false};
        subscribers.compute(jobId, (_, existing) -> {
            if (existing == null) {
                addedJob[0] = true;
                var created = ConcurrentHashMap.<Subscription>newKeySet();
                created.add(sub);
                return created;
            }
            existing.add(sub);
            return existing;
        });
        if (closed) {
            sub.offer(CLOSE_SIGNAL);
        } else if (addedJob[0]) {
            ensurePoller();
            pollWake.release();
        }
        return sub;
    }

    private void ensurePoller() {
        if (poller != null && !closed && pollerStarted.compareAndSet(false, true)) {
            Thread.ofVirtual().name("blade-job-events").start(this::pollLoop);
        }
    }

    private void pollLoop() {
        while (!closed) {
            var watched = List.copyOf(subscribers.keySet());
            if (watched.isEmpty()) {
                try {
                    pollWake.acquire();
                    pollWake.drainPermits();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
                continue;
            }
            var currentPoller = poller;
            if (currentPoller != null) {
                try {
                    fanOut(currentPoller.poll(watched));
                } catch (Exception e) {
                    if (closed) return;
                    Logs.LOG.log(Level.DEBUG, "Shared job events poll failed", e);
                }
            }
            try {
                if (pollWake.tryAcquire(POLL_INTERVAL_MS, TimeUnit.MILLISECONDS)) {
                    pollWake.drainPermits();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private void fanOut(PollBatch batch) {
        for (var entry : batch.entries()) {
            long jobId = entry.id();
            var set = subscribers.get(jobId);
            if (set == null || set.isEmpty()) continue;
            var snap = published.computeIfAbsent(jobId, _ -> new PublishedState());
            for (var step : batch.steps().getOrDefault(jobId, List.of())) {
                var ev = stepEvent(step);
                var prev = snap.steps.put(step.position(), ev.data());
                if (!ev.data().equals(prev)) publish(jobId, ev);
            }
            var st = stateEvent(entry);
            if (!st.data().equals(snap.state)) {
                snap.state = st.data();
                publish(jobId, st);
            }
        }
    }

    public boolean isClosed() {
        return closed;
    }

    public void closeAll() {
        closed = true;
        pollWake.release();
        for (var set : subscribers.values()) {
            for (var sub : set) sub.offer(CLOSE_SIGNAL);
        }
        subscribers.clear();
        published.clear();
    }

    public void step(long jobId, Step step) {
        var ev = stepEvent(step);
        var set = subscribers.get(jobId);
        if (set == null || set.isEmpty()) return;
        published.computeIfAbsent(jobId, _ -> new PublishedState()).steps.put(step.position(), ev.data());
        for (var sub : set) sub.offer(ev);
    }

    public void show(long jobId, String text) {
        if (text == null || text.isEmpty()) return;
        publish(jobId, new Event("show", text, false));
    }

    public void retry(long jobId) {
        publish(jobId, new Event("retry", "{}", false));
    }

    public void state(long jobId, Standing standing) {
        publishState(jobId, stateEvent(standing));
    }

    public void state(long jobId, Entry entry) {
        publishState(jobId, stateEvent(entry));
    }

    private void publishState(long jobId, Event ev) {
        var set = subscribers.get(jobId);
        if (set == null || set.isEmpty()) return;
        published.computeIfAbsent(jobId, _ -> new PublishedState()).state = ev.data();
        for (var sub : set) sub.offer(ev);
    }

    private void publish(long jobId, Event event) {
        var set = subscribers.get(jobId);
        if (set == null || set.isEmpty()) return;
        for (var sub : set) sub.offer(event);
    }

    public static Event stepEvent(Step step) {
        var payload = JsonCodec.object(
                "index", step.position(),
                "kind", Jobs.lower(step.kind()),
                "name", step.name(),
                "state", Jobs.lower(step.state()),
                "attempt", step.tries() + 1);
        return new Event("step", JsonCodec.print(payload), false);
    }

    public static Event stateEvent(Entry entry) {
        var payload = new LinkedHashMap<String, Object>();
        payload.put("state", Jobs.lower(entry.state()));
        if (entry.state() == State.DONE) {
            entry.result().ifPresent(r -> payload.put("result", JsonCodec.parse(r)));
        } else if (entry.state() == State.FAILED) {
            entry.result().ifPresent(r -> payload.putAll(Problems.shown(r)));
        } else if (entry.state() == State.ASKING) {
            entry.reason().ifPresent(q -> payload.put("question", q));
        } else if (entry.state() == State.STUCK || entry.state() == State.UNSET) {
            entry.reason().ifPresent(err -> payload.put("error", err));
        }
        return new Event("state", JsonCodec.print(payload), entry.state().isOver());
    }

    public static Event stateEvent(Standing standing) {
        var payload = new LinkedHashMap<String, Object>();
        payload.put("state", Jobs.lower(standing.state()));
        if (standing.state() == State.DONE) {
            standing.result().ifPresent(r -> payload.put("result", JsonCodec.parse(r)));
        } else if (standing.state() == State.FAILED) {
            standing.result().ifPresent(r -> payload.putAll(Problems.shown(r)));
        } else if (standing.state() == State.ASKING) {
            standing.reason().ifPresent(q -> payload.put("question", q));
        } else if (standing.state() == State.STUCK || standing.state() == State.UNSET) {
            standing.reason().ifPresent(err -> payload.put("error", err));
        }
        return new Event("state", JsonCodec.print(payload), standing.state().isOver());
    }
}
