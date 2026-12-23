package local.jiege.hook.mastercolor;

/** Session, selection, and published preview payload are observed as one immutable view. */
final class PreviewSession<T> {
    record Stamp(long session, long selection) {}
    private record View<T>(boolean active, Stamp stamp, T value) {}
    private volatile View<T> view = new View<>(false, new Stamp(0, 0), null);

    boolean active() { return view.active; }

    long activeSession() {
        View<T> current = view;
        return current.active ? current.stamp.session : -1;
    }
    Stamp stamp() { return view.stamp; }
    T value() { return view.value; }

    boolean isSession(Stamp observed) {
        View<T> current = view;
        return observed != null && current.active && observed.session == current.stamp.session;
    }

    boolean accepts(Stamp observed) {
        View<T> current = view;
        return current.active && current.stamp.equals(observed);
    }

    synchronized boolean transition(boolean active) {
        View<T> current = view;
        if (current.active == active) return false;
        view = new View<>(active, new Stamp(current.stamp.session + 1, current.stamp.selection), null);
        return true;
    }

    synchronized void revise(boolean keepPublished) {
        View<T> current = view;
        view = new View<>(current.active, new Stamp(current.stamp.session, current.stamp.selection + 1),
                keepPublished ? current.value : null);
    }

    synchronized boolean publish(Stamp stamp, T value) {
        if (!accepts(stamp)) return false;
        view = new View<>(true, stamp, value);
        return true;
    }
}
