package local.jiege.hook.mastercolor;

/**
 * A three-sample median rejects isolated firmware zone changes. Smooth within
 * the observed range, dropping old light once all three samples have moved on.
 */
final class LeicaAwbSmoother {
    static final int TAU_MS = 80;
    static final int SAMPLE_MAX_AGE_MS = 2000;

    private final int[] xs = new int[3], ys = new int[3];
    private int count;
    private double x, y;
    private long lastMs;

    void reset() {
        count = 0;
    }

    /** One solution at time nowMs; returns the smoothed point. */
    int[] add(int rawX, int rawY, long nowMs) {
        // After a frozen preview, two old votes must not outvote the first new frame.
        if (nowMs - lastMs > SAMPLE_MAX_AGE_MS) reset();
        xs[count % 3] = rawX;
        ys[count % 3] = rawY;
        final int n = Math.min(++count, 3);
        final double weight = 1.0 - Math.exp(-(double) (nowMs - lastMs) / TAU_MS);
        x = smooth(xs, n, x, weight);
        y = smooth(ys, n, y, weight);
        lastMs = nowMs;
        return new int[] {(int) Math.round(x), (int) Math.round(y)};
    }

    private static double smooth(int[] v, int n, double previous, double weight) {
        if (n == 1) return v[0];
        int lo = Math.min(v[0], v[1]), hi = Math.max(v[0], v[1]);
        if (n == 2) return previous + weight * (0.5 * (lo + hi) - previous);
        int median = Math.max(lo, Math.min(hi, v[2]));
        double filtered = previous + weight * (median - previous);
        return Math.max(Math.min(lo, v[2]), Math.min(Math.max(hi, v[2]), filtered));
    }
}
