package local.jiege.hook.mastercolor;

import android.app.AndroidAppHelper;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.system.Os;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteOrder;
import java.util.Locale;
import java.io.FileDescriptor;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.ByteBuffer;
import java.util.Arrays;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import local.jiege.hook.common.Log;
import local.jiege.hook.common.Symbols;

import static java.nio.charset.StandardCharsets.ISO_8859_1;
import static java.nio.charset.StandardCharsets.US_ASCII;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Embed the capture selection in the final MediaStore item without moving any existing data. */
final class MasterPresetWriter {
    private static final String TAG = "MasterPreset";
    private static final String XMP = "http://ns.adobe.com/xap/1.0/\0";
    private static final Object[] MEDIA_WRITE_LOCKS = new Object[32];
    static {
        for (int i = 0; i < MEDIA_WRITE_LOCKS.length; i++) MEDIA_WRITE_LOCKS[i] = new Object();
    }
    private enum Result { WRITTEN, ALREADY_PRESENT, NO_SAFE_SLOT }
    private static native byte[] nativeReadCapturePreset(long shotId, double[] gainMapMax);

    static void install() {
        XposedBridge.hookMethod(Symbols.get().method("Storage.updateImage"), new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                if (param.hasThrowable() || param.args[0] == null) return;
                try {
                    publishCapturePreset(param.args[0]);
                } catch (Exception e) {
                    Log.e(TAG, "saving capture settings", e);
                }
            }
        });
    }

    private static void publishCapturePreset(Object picture) throws Exception {
        Uri uri = null;
        Field[] fields = picture.getClass().getDeclaredFields();
        for (Field field : fields) {
            if (!Modifier.isStatic(field.getModifiers()) && field.getType() == Uri.class) {
                field.setAccessible(true);
                Uri candidate = (Uri) field.get(picture);
                if (candidate != null) uri = candidate;
            }
        }
        if (uri == null || AndroidAppHelper.currentApplication() == null) return;

        byte[] preset = null;
        double[] gainMapMax = new double[1];
        long shot = 0;
        // The APS timestamp resolves a capture record; asking for it does not consume it.
        for (Field field : fields) {
            if (Modifier.isStatic(field.getModifiers()) || field.getType() != long.class) continue;
            field.setAccessible(true);
            shot = field.getLong(picture);
            if (shot > 0 && (preset = nativeReadCapturePreset(shot, gainMapMax)) != null) break;
        }
        if (preset == null) return;
        android.content.ContentResolver resolver = AndroidAppHelper.currentApplication().getContentResolver();
        Uri identity;
        try {
            identity = resolver.canonicalize(uri);
        } catch (UnsupportedOperationException ignored) {
            identity = null;
        }
        int stripe = (identity == null ? uri : identity).hashCode() & (MEDIA_WRITE_LOCKS.length - 1);
        synchronized (MEDIA_WRITE_LOCKS[stripe]) {
            try (ParcelFileDescriptor item = resolver.openFileDescriptor(uri, "rw")) {
                if (item == null) return;
                FileDescriptor fd = item.getFileDescriptor();
                byte[] header = read(fd, 0, 8);
                Result result;
                if (header[0] == -1 && header[1] == -40) {
                    if (gainMapMax[0] > 0) jpegGain(fd, gainMapMax[0]);
                    result = jpeg(fd, preset);
                } else if (ByteBuffer.wrap(header).getInt(4) == 0x66747970) {
                    if (gainMapMax[0] > 0) heicGain(fd, gainMapMax[0]);
                    result = heic(fd, preset);
                } else return;
                if (result != Result.ALREADY_PRESENT) {
                    Log.i(TAG, "shot=" + shot + " bytes=" + preset.length
                            + (result == Result.WRITTEN ? " saved" : " no safe slot"));
                }
            }
        }
    }

    private static byte[] read(FileDescriptor fd, long offset, int length) throws Exception {
        byte[] bytes = new byte[length];
        for (int at = 0; at < length; ) {
            int n = Os.pread(fd, bytes, at, length - at, offset + at);
            if (n <= 0) throw new EOFException();
            at += n;
        }
        return bytes;
    }

    private static void writeIfChanged(FileDescriptor fd, long offset, byte[] bytes) throws Exception {
        if (Arrays.equals(read(fd, offset, bytes.length), bytes)) return;
        for (int at = 0; at < bytes.length; ) {
            int n = Os.pwrite(fd, bytes, at, bytes.length - at, offset + at);
            if (n <= 0) throw new EOFException();
            at += n;
        }
        if (!Arrays.equals(read(fd, offset, bytes.length), bytes)) throw new IOException("Photo metadata write not confirmed");
    }

    // HEIC carries linear ratios in OPPO's 80-byte gain map record.
    private static void heicGain(FileDescriptor fd, double max) throws Exception {
        long size = Os.fstat(fd).st_size;
        ByteBuffer footer = ByteBuffer.wrap(read(fd, size - 8, 8));
        if (footer.getInt() != 0x6a787273) return;
        int length = Integer.reverseBytes(footer.getInt());
        long directory = size - length;
        if (length < 9 || directory < 0) throw new IOException("Invalid OPPO directory");
        JSONArray entries = new JSONArray(new String(read(fd, directory, length - 9), UTF_8));
        for (int i = 0; i < entries.length(); ++i) {
            JSONObject entry = entries.getJSONObject(i);
            if (!"local.uhdr.gainmap.info".equals(entry.getString("name"))) continue;
            long start = directory - entry.getLong("offset");
            if (entry.getInt("length") != 80 || start < 0 || start + 80 > directory)
                throw new IOException("Invalid HEIC gain info");
            ByteBuffer info = ByteBuffer.wrap(read(fd, start, 80)).order(ByteOrder.LITTLE_ENDIAN);
            for (int index : new int[]{4, 5, 6, 17, 18}) info.putFloat(index * 4, (float) max);
            writeIfChanged(fd, start, info.array());
            return;
        }
    }

    // The OPPO MP index has two entries. Its secondary offset is relative to
    // the TIFF header, not EOF (the camera can append other assets).
    private static void jpegGain(FileDescriptor fd, double max) throws Exception {
        for (long pos = 2; ; ) {
            ByteBuffer marker = ByteBuffer.wrap(read(fd, pos, 4));
            int type = marker.getShort() & 65535;
            int length = marker.getShort() & 65535;
            if (type == 0xffda || type == 0xffd9 || length < 2) return;
            if (type == 0xffe2 && length >= 88) {
                ByteBuffer mp = ByteBuffer.wrap(read(fd, pos + 4, 86));
                if (mp.getInt(0) == 0x4d504600 && mp.getInt(4) == 0x4d4d002a
                        && mp.getShort(38) == (short) 0xb002 && mp.getInt(46) == 50) {
                    long start = pos + 8 + Integer.toUnsignedLong(mp.getInt(78));
                    int size = mp.getInt(74);
                    if (size < 4 || start + size > Os.fstat(fd).st_size) throw new IOException("Invalid MP offset");
                    byte[] head = read(fd, start, Math.min(size, 4096));
                    int count = updateGainHeader(head, max);
                    if (count > 0) writeIfChanged(fd, start, Arrays.copyOf(head, count));
                    return;
                }
            }
            pos += length + 2L;
        }
    }

    // Change XMP and ISO 21496-1 together without changing marker lengths.
    private static int updateGainHeader(byte[] head, double max) throws IOException {
        double stops = Math.log(max) / Math.log(2);
        ByteBuffer data = ByteBuffer.wrap(head);
        if ((data.getShort(0) & 65535) != 0xffd8) throw new IOException("Missing gain image");
        int end = 0;
        for (int pos = 2; pos + 4 <= head.length; ) {
            int type = data.getShort(pos) & 65535;
            int len = data.getShort(pos + 2) & 65535;
            if (type != 0xffe1 && type != 0xffe2) break;
            if (len < 2 || pos + 2 + len > head.length) throw new IOException("Invalid gain header");
            int payload = pos + 4;
            String segment = new String(head, payload, len - 2, ISO_8859_1);
            if (type == 0xffe1 && segment.startsWith(XMP)) {
                for (String name : new String[]{"hdrgm:GainMapMax=\"", "hdrgm:HDRCapacityMax=\""}) {
                    int at = segment.indexOf(name);
                    if (at < 0) throw new IOException("Missing " + name);
                    at += name.length();
                    int width = segment.indexOf('"', at) - at;
                    if (width < 3 || width > 24) throw new IOException("Invalid gain value");
                    String value = String.format(Locale.ROOT, "%." + (width - 2) + "f", stops);
                    byte[] formatted = value.getBytes(US_ASCII);
                    if (formatted.length != width) throw new IOException("Gain value does not fit reserved width");
                    data.position(payload + at);
                    data.put(formatted);
                }
                end = pos + 2 + len;
            } else if (type == 0xffe2 && segment.startsWith("urn:iso:std:iso:ts:21496:-1\0")) {
                if (len != 91 || data.getInt(payload + 28) != 0 || head[payload + 32] != 0x40)
                    throw new IOException("Unexpected ISO gain layout");
                for (int at : new int[]{payload + 41, payload + 57}) {
                    data.putInt(at, (int) Math.round(stops * data.getInt(at + 4)));
                }
                end = pos + 2 + len;
            }
            pos += len + 2;
        }
        return end;
    }

    private static Result heic(FileDescriptor fd, byte[] preset) throws Exception {
        byte[] bytes = PhotoPresetV2Format.heicRecord(preset);
        if (bytes == null) return Result.NO_SAFE_SLOT;
        long size = Os.fstat(fd).st_size;
        long firstEmpty = -1;
        for (long pos = 0; pos + 8 <= size; ) {
            ByteBuffer box = ByteBuffer.wrap(read(fd, pos, 8));
            long length = Integer.toUnsignedLong(box.getInt());
            int type = box.getInt();
            if (type == 0x6d646174) break; // mdat
            if (length < 8 || length > size - pos) return Result.NO_SAFE_SLOT;
            if (type == 0x66726565 && length >= 8 + PhotoPresetV2Format.HEIC_HEADER_SIZE) { // free
                byte[] header = read(fd, pos + 8, PhotoPresetV2Format.HEIC_HEADER_SIZE);
                if (PhotoPresetV2Format.hasHeicMagic(header)) {
                    return length >= 8 + bytes.length && Arrays.equals(read(fd, pos + 8, bytes.length), bytes)
                            ? Result.ALREADY_PRESENT : Result.NO_SAFE_SLOT;
                }
                if (firstEmpty < 0 && length >= 8 + bytes.length
                        && PhotoPresetV2Format.isHeicPadding(read(fd, pos + 8, bytes.length))) firstEmpty = pos + 8;
            }
            pos += length;
        }
        if (firstEmpty < 0) return Result.NO_SAFE_SLOT;
        writeIfChanged(fd, firstEmpty, bytes);
        return Result.WRITTEN;
    }

    private static Result jpeg(FileDescriptor fd, byte[] preset) throws Exception {
        for (long pos = 2; ; ) {
            byte[] marker = read(fd, pos, 4);
            int type = marker[1] & 255;
            int length = (marker[2] & 255) * 256 + (marker[3] & 255);
            if (marker[0] != -1 || type == 0xda || type == 0xd9 || length < 2) return Result.NO_SAFE_SLOT;
            if (type == 0xe1 && length > XMP.length() + 2
                    && Arrays.equals(read(fd, pos + 4, XMP.length()), XMP.getBytes(US_ASCII))) {
                long start = pos + 4 + XMP.length();
                int size = length - 2 - XMP.length();
                String xml = new String(read(fd, start, size), UTF_8);
                if (PhotoPresetV2Format.hasExactXmpRecord(xml, preset)) return Result.ALREADY_PRESENT;
                byte[] result = embed(xml, size, preset);
                if (result == null) return Result.NO_SAFE_SLOT;
                writeIfChanged(fd, start, result);
                return Result.WRITTEN;
            }
            pos += 2L + length;
        }
    }

    // OPPO's container XMP uses indentation both between elements and before attributes.
    // Keep all line breaks, attribute values and original names intact.
    static byte[] embed(String xml, int size, byte[] preset) {
        String tag = "<rdf:Description";
        int index = xml.indexOf(tag);
        if (index < 0 || !xml.contains("<Container:Directory>") || xml.contains("xmlns:oc=")) return null;
        int at = index + tag.length();
        String field = " xmlns:oc=\"" + PhotoPresetV2Format.XMP_NAMESPACE + "\" "
                + PhotoPresetV2Format.XMP_ATTRIBUTE + PhotoPresetV2Format.encodeXmpRecord(preset) + "\"";
        String updated = xml.substring(0, at) + field + xml.substring(at);
        byte[] encoded = updated.replaceAll("\n +(?=<|[\\w:.-]+=)", "\n").getBytes(UTF_8);
        if (encoded.length > size) return null;
        byte[] result = Arrays.copyOf(encoded, size);
        Arrays.fill(result, encoded.length, size, (byte) ' ');
        return result;
    }
}
