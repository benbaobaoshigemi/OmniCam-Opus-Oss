package local.jiege.hook.gallery;

public final class MediaTagBindingsOfflineTest {
    public static void main(String[] args) {
        MediaTagBindings<Object, Object> state = new MediaTagBindings<>();
        Object group = new Object(), separate = new Object(), tag = new Object(), secondTag = new Object();
        var previous = state.bind(group, "/local/item/image/11", tag);
        if (state.bind(group, "/local/item/image/11", tag) != previous) throw new AssertionError("same tag binding recreated");
        var current = state.bind(group, "/local/item/image/12", tag);
        if (state.accepts(group, previous, tag) || !state.accepts(group, current, tag)) throw new AssertionError("old photo callback accepted");
        var differentGroup = state.bind(separate, "/local/item/image/12", secondTag);
        if (state.accepts(group, differentGroup, secondTag)) throw new AssertionError("different view group accepted");
        state.remove(group);
        if (state.accepts(group, current, tag) || !state.accepts(separate, differentGroup, secondTag)) throw new AssertionError("group lifetime corrupted");
        System.out.println("MediaTagBindingsOfflineTest: replay, recycled group, independent groups and explicit detachment passed");
    }
}
