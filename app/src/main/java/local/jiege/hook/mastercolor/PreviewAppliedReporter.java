package local.jiege.hook.mastercolor;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import local.jiege.hook.common.Log;

/** Diagnostic sink only: neither its timing counters nor file are inputs to preview routing. */
final class PreviewAppliedReporter {
    private final File root;
    private final ExecutorService writer = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "MasterColorApplied");
        thread.setDaemon(true);
        return thread;
    });
    private long changed, reloaded, reported, epoch;

    PreviewAppliedReporter(String root) { this.root = new File(root); }

    synchronized void reset() {
        changed = reloaded = reported = 0;
        ++epoch;
    }

    synchronized void selectionChanged(long now) { changed = now; }
    synchronized void reloaded(long now) { reloaded = now; }

    synchronized void uploaded(String dir, long now) {
        if (changed == 0 || reloaded < changed || now < reloaded || changed == reported) return;
        reported = changed;
        long afterChange = (now - changed) / 1000000;
        long afterReload = (now - reloaded) / 1000000;
        String table = dir == null ? "stock" : new File(dir).getName();
        Log.i("MasterColor", "preview applied " + afterChange + " ms after the setting changed (" + afterReload
                + " ms after the reload) " + table);
        long requestEpoch = epoch;
        writer.execute(() -> write(requestEpoch, afterChange, table));
    }

    private void write(long requestEpoch, long elapsed, String table) {
        try {
            File tmp = new File(root, "applied.tmp");
            synchronized (this) {
                if (requestEpoch != epoch) return;
            }
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write((System.currentTimeMillis() + " " + elapsed + " " + table + "\n")
                        .getBytes(StandardCharsets.US_ASCII));
            }
            synchronized (this) {
                if (requestEpoch == epoch && !tmp.renameTo(new File(root, "applied")))
                    Log.i("MasterColor", "preview applied: cannot publish diagnostic record");
            }
        } catch (Throwable error) {
            Log.e("MasterColor", "applied file", error);
        }
    }
}
