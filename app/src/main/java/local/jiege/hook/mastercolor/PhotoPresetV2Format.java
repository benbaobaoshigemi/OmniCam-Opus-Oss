package local.jiege.hook.mastercolor;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import local.jiege.hook.common.Symbols;

/** Version 2 format used by already-saved photographs. Changes require a new format, not renumbering. */
final class PhotoPresetV2Format {
    static final String XMP_NAMESPACE = "urn:omnicam:1";
    static final String XMP_ATTRIBUTE = "oc:Preset=\"";
    private static final byte[] HEIC_MAGIC = "OmniCam".getBytes(StandardCharsets.US_ASCII);
    static final int HEIC_MAGIC_SIZE = HEIC_MAGIC.length;
    static final int HEIC_HEADER_SIZE = HEIC_MAGIC_SIZE + 2;
    private static final String DICTIONARY = "assets/photo_preset_v2_parameters.def";
    private static final Pattern PARAMETER = Pattern.compile("PHOTO_PRESET_V2_PARAM\\(([a-z0-9_]+)\\)");
    private static final int FROZEN_PARAMETER_COUNT = 49;
    private static volatile List<String> parameters;

    private PhotoPresetV2Format() {}

    static boolean hasHeicMagic(byte[] data) {
        return data.length >= HEIC_MAGIC_SIZE
                && Arrays.mismatch(data, 0, HEIC_MAGIC_SIZE, HEIC_MAGIC, 0, HEIC_MAGIC_SIZE) == -1;
    }

    static byte[] heicRecord(byte[] preset) {
        if (preset.length > 65535) return null;
        return ByteBuffer.allocate(HEIC_HEADER_SIZE + preset.length).put(HEIC_MAGIC)
                .putShort((short) preset.length).put(preset).array();
    }

    // OPPO fills the HEIC free box with ASCII '0' (0x30).
    static boolean isHeicPadding(byte[] bytes) {
        for (byte b : bytes) if (b != '0') return false;
        return true;
    }

    static String encodeXmpRecord(byte[] preset) { return Base64.getEncoder().encodeToString(preset); }

    static boolean hasExactXmpRecord(String xml, byte[] preset) {
        if (!xml.contains("xmlns:oc=\"" + XMP_NAMESPACE + "\"")) return false;
        int start = xml.indexOf(XMP_ATTRIBUTE);
        if (start < 0) return false;
        start += XMP_ATTRIBUTE.length();
        int end = xml.indexOf('"', start);
        return end >= 0 && xml.substring(start, end).equals(encodeXmpRecord(preset));
    }

    static synchronized String parameterName(int id) {
        if (parameters == null) {
            String path = Symbols.modulePath();
            if (path == null) throw new IllegalStateException("Module APK unavailable");
            try (ZipFile apk = new ZipFile(path)) {
                ZipEntry entry = apk.getEntry(DICTIONARY);
                if (entry == null) throw new IOException("Missing preset dictionary");
                try (Reader in = new InputStreamReader(apk.getInputStream(entry), StandardCharsets.US_ASCII)) {
                    parameters = readParameterDictionary(in);
                }
            } catch (IOException error) {
                throw new IllegalStateException("Cannot read the version 2 photo preset dictionary", error);
            }
        }
        if (id < 1 || id > parameters.size()) throw new IllegalArgumentException("Unknown photo parameter ID: " + id);
        return parameters.get(id - 1);
    }

    static List<String> readParameterDictionary(Reader input) throws IOException {
        BufferedReader in = new BufferedReader(input);
        List<String> ordered = new ArrayList<>();
        for (String line; (line = in.readLine()) != null;) {
            line = line.trim();
            if (line.isEmpty() || line.startsWith("//")) continue;
            Matcher m = PARAMETER.matcher(line);
            if (!m.matches() || ordered.contains(m.group(1))) throw new IOException("Invalid preset dictionary line");
            ordered.add(m.group(1));
        }
        if (ordered.size() != FROZEN_PARAMETER_COUNT) throw new IOException("Incomplete version 2 dictionary");
        return List.copyOf(ordered);
    }
}
