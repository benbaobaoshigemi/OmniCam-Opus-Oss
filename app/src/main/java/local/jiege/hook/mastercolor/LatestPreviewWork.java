package local.jiege.hook.mastercolor;

import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

/** Serial preview work with at most one queued value. Current work is never interrupted. */
final class LatestPreviewWork<T> {
    private final Executor executor;
    private final Consumer<T> process;
    private T pending;
    private boolean running;

    LatestPreviewWork(Executor executor, Consumer<T> process) {
        this.executor = executor;
        this.process = process;
    }

    void submit(T request) {
        synchronized (this) {
            pending = Objects.requireNonNull(request);
            if (running) return;
            running = true;
        }
        dispatch();
    }

    synchronized void clear() { pending = null; }
    synchronized boolean hasPending() { return pending != null; }

    private void dispatch() {
        try {
            executor.execute(this::drain);
        } catch (RuntimeException error) {
            synchronized (this) { running = false; }
            throw error;
        }
    }

    private void drain() {
        for (;;) {
            T next;
            synchronized (this) {
                next = pending;
                pending = null;
                if (next == null) {
                    running = false;
                    return;
                }
            }
            try {
                process.accept(next);
            } catch (RuntimeException | Error error) {
                boolean resume;
                synchronized (this) {
                    resume = pending != null;
                    if (!resume) running = false;
                }
                if (resume) dispatch();
                throw error;
            }
        }
    }
}
