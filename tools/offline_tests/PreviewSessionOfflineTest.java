package local.jiege.hook.mastercolor;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/** Deterministic interleaving checks: no timing, sleeping, Android host, or device. */
public final class PreviewSessionOfflineTest {
    private static void check(boolean good, String scenario) {
        if (!good) throw new AssertionError(scenario);
    }

    public static void main(String[] args) {
        PreviewSession<String> state = new PreviewSession<>();
        check(!state.accepts(state.stamp()), "inactive never accepts publication");
        check(state.transition(true), "enter master");
        PreviewSession.Stamp first = state.stamp();
        check(!state.transition(true), "second observer does not start another session");
        check(state.publish(first, "B+T"), "publish first table");
        state.revise(true);
        PreviewSession.Stamp second = state.stamp();
        check(state.isSession(first) && !state.accepts(first), "selection bump preserves session but rejects old work");
        check("B+T".equals(state.value()), "retain last good table while baking");
        check(!state.publish(first, "obsolete"), "old selection cannot replace good table");

        ArrayDeque<Runnable> executor = new ArrayDeque<>();
        List<String> processed = new ArrayList<>();
        LatestPreviewWork<String> work = new LatestPreviewWork<>(executor::add, processed::add);
        work.submit("A");
        work.submit("latest");
        check(executor.size() == 1 && work.hasPending(), "one scheduled pump");
        executor.remove().run();
        check(processed.equals(List.of("latest")), "pending requests are coalesced");
        work.submit("cancelled");
        work.clear();
        executor.remove().run();
        check(processed.equals(List.of("latest")), "queued preview can be cleared");

        // Work has been dequeued: leave cannot remove it from the queue, but must cancel publication.
        LatestPreviewWork<PreviewSession.Stamp> inFlight = new LatestPreviewWork<>(executor::add, stamp -> {
            check(state.accepts(stamp), "work started in present choice");
            check(state.transition(false), "leave while baking");
            check(state.value() == null, "exit clears table");
            check(!state.publish(stamp, "late"), "late work cannot restore cleared table");
            check(state.transition(true), "immediate re-enter starts a different session");
            check(!state.publish(stamp, "later"), "late work cannot affect new mode session");
        });
        inFlight.submit(second);
        executor.remove().run();
        check(state.publish(state.stamp(), "current"), "new session still publishes");
        state.revise(false);
        check(state.value() == null, "stock or metadata failure clears retained preview");
        System.out.println("PreviewSessionOfflineTest: all cases passed");
    }
}
