package local.jiege.hook.common;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Read-through cache for packaged sounds that the host SoundPool opens by file path. */
public final class ModuleSoundAssetCache {
    private static final int MAX_SOUND_BYTES = 4 * 1024 * 1024;

    private ModuleSoundAssetCache() {}

    public static synchronized File materializePackagedSound(Context context, String assetPath) throws Exception {
        if (!assetPath.endsWith(".ogg")) throw new IOException("Expected a packaged Ogg sound");

        String path = Symbols.modulePath();
        if (path == null) throw new IOException("Module APK unavailable");
        byte[] bytes;
        try (ZipFile apk = new ZipFile(path)) {
            ZipEntry entry = apk.getEntry("assets/" + assetPath);
            if (entry == null || entry.isDirectory()
                    || entry.getSize() <= 0 || entry.getSize() > MAX_SOUND_BYTES) throw new IOException("Missing or invalid packaged sound: " + assetPath);
            try (InputStream in = apk.getInputStream(entry); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                for (int n; (n = in.read(buffer)) > 0;) {
                    if (out.size() > MAX_SOUND_BYTES - n) throw new IOException("Packaged sound too large: " + assetPath);
                    out.write(buffer, 0, n);
                }
                bytes = out.toByteArray();
            }
            if (bytes.length != entry.getSize()) throw new IOException("Incomplete packaged sound: " + assetPath);
        }
        Path cache = new File(context.getCacheDir(), "omnicam_packaged_sounds").toPath();
        Files.createDirectories(cache);
        Path result = cache.resolve(contentId(bytes) + ".ogg");
        if (hasExactBytes(result, bytes)) return result.toFile();

        Path staged = Files.createTempFile(cache, ".sound-", ".part");
        try {
            Files.write(staged, bytes);
            try {
                Files.move(staged, result, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException error) {
                // Host APIs receive only a completed file; do not publish a partial copy.
                throw new IOException("Cannot atomically publish packaged sound", error);
            }
            if (!hasExactBytes(result, bytes)) throw new IOException("Packaged sound not published");
        } finally {
            Files.deleteIfExists(staged); // Only our own private temporary file.
        }
        return result.toFile();
    }

    static String contentId(byte[] bytes) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
        StringBuilder id = new StringBuilder(64);
        for (byte b : digest) id.append(String.format(Locale.ROOT, "%02x", b & 255));
        return id.toString();
    }

    static boolean hasExactBytes(Path file, byte[] bytes) throws IOException {
        return Files.isRegularFile(file) && Files.size(file) == bytes.length
                && Arrays.equals(Files.readAllBytes(file), bytes);
    }
}
