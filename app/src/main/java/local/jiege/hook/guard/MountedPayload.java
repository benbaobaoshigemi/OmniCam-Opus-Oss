package local.jiege.hook.guard;

import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

/** Process-visible identity of the stable /odm payload, independent of mount implementation. */
final class MountedPayload {
    @FunctionalInterface
    interface OpenFile {
        InputStream open(String odmRelativePath) throws IOException;
    }

    @FunctionalInterface
    interface OpenIdentity {
        // Null means there is no defensible shortcut for this descriptor.
        String fingerprint(InputStream input);
    }

    record State(boolean config, boolean libraries, boolean lookups, String detail) {
        boolean cameraReady() { return config && libraries && lookups; }
        // The gallery does not consume the camera process's mode config.
        boolean galleryReady() { return libraries && lookups; }
    }

    static State inspect(Properties expected, OpenFile open, boolean checkCamera) {
        return inspect(expected, open, input -> null, new Properties(), new Properties(), checkCamera);
    }

    static State inspect(Properties expected, OpenFile open, OpenIdentity identity,
            Properties previous, Properties verified, boolean checkCamera) {
        List<String> failures = new ArrayList<>();
        boolean config = checkCamera && verifyRole("camera-config", expected, open, identity, previous, verified, failures);
        boolean lookups = verifyRole("shared-lookups", expected, open, identity, previous, verified, failures);
        boolean libraries = verifyRole("shared-libraries", expected, open, identity, previous, verified, failures);
        return new State(config, libraries, lookups, failures.isEmpty() ? "key payload verified" : String.join("; ", failures));
    }

    private static boolean verifyRole(String role, Properties expected, OpenFile open, OpenIdentity identity,
            Properties previous, Properties verified, List<String> failures) {
        String paths = expected.getProperty("role." + role, "");
        boolean all = true;
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (String path : paths.split(",", -1)) {
            if (!path.matches("(?:etc/camera/|lib64/)[A-Za-z0-9_./-]+")
                    || path.contains("..") || !seen.add(path)) {
                failures.add("invalid payload role " + role);
                return false;
            }
            all &= matches(expected, open, identity, previous, verified, path, failures);
        }
        return all;
    }

    private static boolean matches(Properties expected, OpenFile open, OpenIdentity identity,
            Properties previous, Properties verified, String path, List<String> failures) {
        String record = expected.getProperty(path, "");
        int delimiter = record.indexOf(':');
        try {
            if (delimiter <= 0 || record.length() != delimiter + 65)
                throw new IllegalArgumentException("invalid build manifest entry");
            long size = Long.parseLong(record.substring(0, delimiter));
            if (size <= 0) throw new IllegalArgumentException("empty build payload");
            byte[] wanted = new byte[32];
            for (int i = 0; i < wanted.length; i++) {
                int hi = Character.digit(record.charAt(delimiter + 1 + 2 * i), 16);
                int lo = Character.digit(record.charAt(delimiter + 2 + 2 * i), 16);
                if (hi < 0 || lo < 0) throw new IllegalArgumentException("invalid build payload digest");
                wanted[i] = (byte) ((hi << 4) | lo);
            }
            // Compare what open() exposes to this process. NoMount can redirect reads without changing path st_dev.
            try (InputStream in = open.open(path)) {
                String before = identity.fingerprint(in);
                String token = before == null ? null : record + "@" + before;
                if (token != null && token.equals(previous.getProperty(path)) && before.equals(identity.fingerprint(in))) {
                    verified.setProperty(path, token);
                    return true;
                }
                MessageDigest digest = MessageDigest.getInstance("SHA-256");
                byte[] buf = new byte[65536];
                long seen = 0;
                while (seen < size) {
                    int n = in.read(buf, 0, (int) Math.min(buf.length, size - seen));
                    if (n < 0) break;
                    if (n == 0) throw new IOException("zero-length read");
                    digest.update(buf, 0, n);
                    seen += n;
                }
                if (seen != size || in.read() != -1 || !MessageDigest.isEqual(digest.digest(), wanted)) {
                    failures.add(path + " differs from APK payload manifest");
                    return false;
                }
                String after = identity.fingerprint(in);
                if (before != null && after != null && !before.equals(after)) {
                    failures.add(path + " changed during verification");
                    return false;
                }
                if (before != null && before.equals(after)) verified.setProperty(path, token);
            }
            return true;
        } catch (IOException | SecurityException ex) {
            failures.add(path + " unavailable (" + ex.getClass().getSimpleName() + ")");
            return false;
        } catch (IllegalArgumentException | NoSuchAlgorithmException ex) {
            failures.add(path + " cannot be verified (" + ex.getMessage() + ")");
            return false;
        }
    }

    private MountedPayload() {}
}
