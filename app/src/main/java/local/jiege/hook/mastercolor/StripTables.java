package local.jiege.hook.mastercolor;

import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicReferenceArray;
import local.jiege.catalog.MasterLookCatalog;
import local.jiege.hook.common.Log;

/** Bake the visible pages on one background worker. The GL thread only consumes completed tables. */
public final class StripTables {
    private static final ExecutorService worker = Executors.newSingleThreadExecutor(r -> new Thread(r, "MasterStrip"));
    private static volatile Object[] init, process;
    private static native float[] combine(String[] paths, int[] args, float[] levels, String[] options);
    static void init(Object[] args) { init = args.clone(); }

    public static void process(Object[] args) {
        Object[] copy = args.clone();
        for (int i = 0; i < copy.length; i++)
            if (copy[i] instanceof String[] s) copy[i] = s.clone();
        process = copy;
    }

    private final MasterLookCatalog pages;
    private final AtomicReferenceArray<float[]> tables;
    private final Object[] frames;
    private volatile boolean closed;
    private volatile int centre;
    private boolean baking;

    public StripTables(MasterLookCatalog pages) {
        this.pages = pages;
        tables = new AtomicReferenceArray<>(pages.getLabels().length);
        frames = new Object[tables.length()];
    }

    public void close() { closed = true; }
    public float[] get(int index) { return tables.get(index); }

    public synchronized void update(int page) {
        centre = page;
        if (baking || closed || init == null || process == null || MasterColor.stripFrame() == null) return;
        if (next(MasterColor.stripFrame()) < 0) return;
        baking = true;
        worker.execute(() -> {
            try {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
                Object frame = MasterColor.stripFrame();
                Object[] config = init, state = process;
                // A 64³ RGB table costs 3 MiB. Keep only the visible window when scrolling a long list.
                int middle = centre;
                for (int i = 0; i < frames.length; i++) {
                    if (Math.abs(i - middle) <= 4 || frames[i] == null) continue;
                    tables.set(i, null);
                    frames[i] = null;
                }
                int index;
                while (!closed && frame != null && (index = next(frame)) >= 0) {
                    String dir = MasterColor.stripTable(frame, pages.snapshot(index));
                    if (closed) break;
                    frames[index] = frame;
                    if (dir == null) {
                        Log.i("MasterStrip", "missing LMT for page " + index);
                        continue;
                    }
                    tables.set(index, build(dir, config, state));
                }
            } catch (Throwable error) {
                Log.e("MasterStrip", "bake", error);
            } finally {
                synchronized (this) { baking = false; }
            }
        });
    }

    private int next(Object frame) {
        int c = centre;
        for (int d = 0; d <= 4; d++) {
            int i = c - d;
            if (i >= 0 && i < frames.length && frames[i] != frame) return i;
            i = c + d;
            if (i >= 0 && i < frames.length && frames[i] != frame) return i;
        }
        return -1;
    }

    private static float[] build(String dir, Object[] config, Object[] state) {
        String[] paths = new String[config.length == 6 ? 4 : 3];
        paths[0] = dir;
        paths[1] = (String) config[1];
        paths[2] = (String) config[2];
        if (paths.length == 4) paths[3] = (String) config[5];
        int[] args = new int[7];
        args[0] = (Integer) config[3];
        if (config.length >= 5) {
            args[1] = (Integer) config[4];
            args[2] = 1;
        }
        float[] levels = new float[3];
        for (int i = 0; i < 4; i++) args[i+3] = (Integer) state[i];
        if (state.length >= 8) for (int i = 0; i < 3; i++) levels[i] = (Float) state[i+4];
        return combine(paths, args, levels, state.length > 7 && state[7] instanceof String[] s ? s : null);
    }
}
