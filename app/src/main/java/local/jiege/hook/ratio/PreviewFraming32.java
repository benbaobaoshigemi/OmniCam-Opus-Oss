package local.jiege.hook.ratio;

/** Geometry shared by the 3:2 preview transport and the display-only texture consumer. */
final class PreviewFraming32 {
    static final double TRANSPORT = 4.0 / 3.0;
    static final double DISPLAY = 1.5;

    private PreviewFraming32() {}

    static boolean hasAspect(int width, int height, double aspect) {
        if (width <= 0 || height <= 0) return false;
        return Math.abs((double) Math.max(width, height) / Math.min(width, height) - aspect) <= 0.01;
    }

    /**
     * Center-crop an existing SurfaceTexture transform in pixel space. The transform may flip or
     * rotate, and may already contain the desired producer crop. T' = T * centeredScale.
     */
    static boolean crop(float[] t, int width, int height) {
        if (t == null || t.length < 16 || width <= 0 || height <= 0) return false;
        for (int i = 0; i < 16; i++) if (!Float.isFinite(t[i])) return false;
        double ax = (double) width * t[0], ay = (double) height * t[1];
        double bx = (double) width * t[4], by = (double) height * t[5];
        double a = Math.hypot(ax, ay), b = Math.hypot(bx, by);
        if (Math.min(a, b) < 2 || Math.abs(ax * bx + ay * by) > a * b * 0.02) return false;
        double longSide = Math.max(a, b), shortSide = Math.min(a, b);
        // The GL buffer queue can inset texture coordinates slightly to avoid border sampling.
        if (Math.abs(longSide - DISPLAY * shortSide) <= 3.0) return false;
        boolean trimLong = longSide > DISPLAY * shortSide;
        int column = (trimLong == (a > b)) ? 0 : 4;
        float scale = (float) (trimLong ? DISPLAY * shortSide / longSide : longSide / (DISPLAY * shortSide));
        float shift = (1f - scale) * 0.5f;
        for (int i = 0; i < 4; i++) {
            float original = t[column + i];
            t[12 + i] += original * shift;
            t[column + i] = original * scale;
        }
        return true;
    }
}
