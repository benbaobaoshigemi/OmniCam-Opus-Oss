package local.jiege.hook.gallery;

import java.lang.ref.WeakReference;
import java.util.WeakHashMap;

/** Owns the brief association of a recycled gallery group, one item and one module-owned tag. */
final class MediaTagBindings<G, V> {
    record Binding<V>(String item, WeakReference<V> widget) {}

    // A tag can reference its group. Both sides must be weak to allow a detached group to be collected.
    private final WeakHashMap<G, Binding<V>> bindings = new WeakHashMap<>();

    synchronized Binding<V> current(G group) { return bindings.get(group); }

    synchronized Binding<V> bind(G group, String item, V widget) {
        Binding<V> current = bindings.get(group);
        if (current != null && current.item.equals(item) && current.widget.get() == widget) return current;
        Binding<V> next = new Binding<>(item, new WeakReference<>(widget));
        bindings.put(group, next);
        return next;
    }

    synchronized boolean accepts(G group, Binding<V> candidate, V widget) {
        return bindings.get(group) == candidate && candidate.widget.get() == widget;
    }

    synchronized void remove(G group) { bindings.remove(group); }
}
