package local.jiege.hook.gallery;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.util.Base64;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.util.Arrays;
import org.json.JSONArray;
import org.json.JSONObject;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Preserve the OPPO extension container as a unit. All its offsets are relative to
 * the trailing jxrs directory, not to the first byte of the primary image. */
final class HeifJpeg {
    private static final byte[] ISO = "urn:iso:std:iso:ts:21496:-1\0\0\0\0\0".getBytes(US_ASCII);
    private static final byte[] XMP = "http://ns.adobe.com/xap/1.0/\0".getBytes(US_ASCII);
    private static final byte[] EXIF = "Exif\0\0".getBytes(US_ASCII);
    private byte[] exif, profile, gainInfo;
    private String preset = "";
    private long suffix, gainStart;
    private int gainLength;

    static void convert(File source, File stage) throws Exception {
        try (RandomAccessFile in = new RandomAccessFile(source, "r");
             FileOutputStream file = new FileOutputStream(stage)) {
            HeifJpeg photo = new HeifJpeg();
            photo.metadata(in);
            photo.encode(source, in, file);
        }
    }

    private static byte[] read(RandomAccessFile in, long at, int length) throws IOException {
        byte[] bytes = new byte[length];
        in.seek(at);
        in.readFully(bytes);
        return bytes;
    }

    private void metadata(RandomAccessFile in) throws Exception {
        long size = in.length();
        in.seek(4);
        if (in.readInt() != 0x66747970) throw new IOException("Not HEIF");
        suffix = size;
        for (long pos = 0; pos + 8 <= size; ) {
            in.seek(pos);
            long length = Integer.toUnsignedLong(in.readInt());
            int type = in.readInt();
            if (length == 1) length = in.readLong();
            if (length == 0) length = size - pos;
            if (length < 8 || length > size - pos) throw new IOException("Invalid HEIF box");
            if (type == 0x6d646174) { // mdat
                suffix = pos + length;
                break;
            }
            if (type == 0x66726565 && length >= 17 && Arrays.equals(read(in, pos + 8, 7), "OmniCam".getBytes(US_ASCII))) {
                int count = in.readUnsignedShort();
                if (count > length - 17) throw new IOException("Invalid preset size");
                preset = " xmlns:oc=\"urn:omnicam:1\" oc:Preset=\"" +
                        Base64.encodeToString(read(in, pos + 17, count), Base64.NO_WRAP) + "\"";
            }
            if (type == 0x6d657461) {
                ByteBuffer meta = ByteBuffer.wrap(read(in, pos, Math.toIntExact(length)));
                for (int i = 4; i + 8 <= meta.limit(); i++) {
                    if (meta.getInt(i) != 0x636f6c72) continue; // colr
                    int kind = meta.getInt(i + 4);
                    int end = i - 4 + meta.getInt(i - 4);
                    if ((kind == 0x70726f66 || kind == 0x72494343) && end <= meta.limit() && end > i + 8) {
                        profile = Arrays.copyOfRange(meta.array(), i + 8, end);
                        break;
                    }
                }
            }
            pos += length;
        }
        try (MediaMetadataRetriever meta = new MediaMetadataRetriever()) {
            meta.setDataSource(in.getFD());
            String offset = meta.extractMetadata(MediaMetadataRetriever.METADATA_KEY_EXIF_OFFSET);
            if (offset != null) {
                int count = Integer.parseInt(meta.extractMetadata(MediaMetadataRetriever.METADATA_KEY_EXIF_LENGTH));
                byte[] data = read(in, Long.parseLong(offset), count);
                int at = 0;
                while (at <= 4 && !Arrays.equals(data, at, at + 6, EXIF, 0, 6)) at++;
                if (at > 4) throw new IOException("Unexpected EXIF layout");
                exif = Arrays.copyOfRange(data, at, count);
            }
        }
        in.seek(size - 8);
        if (in.readInt() != 0x6a787273) return;
        int n = Integer.reverseBytes(in.readInt());
        long directory = size - n;
        if (directory < suffix || n < 9) throw new IOException("Invalid OPPO directory");
        JSONArray entries = new JSONArray(new String(read(in, directory, n - 9), UTF_8));
        for (int i = 0; i < entries.length(); i++) {
            JSONObject entry = entries.getJSONObject(i);
            long start = directory - entry.getLong("offset");
            int count = entry.getInt("length");
            switch (entry.getString("name")) {
                case "local.uhdr.gainmap.data":
                    gainStart = start;
                    gainLength = count;
                    break;
                case "local.uhdr.gainmap.info":
                    gainInfo = read(in, start, count);
                    break;
            }
        }
        if (gainLength > 0 || gainInfo != null) {
            in.seek(gainStart);
            if (gainLength < 4 || gainInfo == null || gainInfo.length != 80 || in.readUnsignedShort() != 0xffd8)
                throw new IOException("Incomplete OPPO gain map");
        }
    }

    private static void app(DataOutputStream out, int marker, byte[] prefix, byte[] payload) throws IOException {
        int size = 2 + prefix.length + payload.length;
        if (size > 65535) throw new IOException("JPEG metadata segment too large");
        out.writeShort(0xffe0 + marker);
        out.writeShort(size);
        out.write(prefix);
        out.write(payload);
    }

    private static byte[] xmp(String attributes, String contents) {
        return ("<x:xmpmeta xmlns:x=\"adobe:ns:meta/\"><rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\">"
                + "<rdf:Description rdf:about=\"\"" + attributes + ">" + contents +
                "</rdf:Description></rdf:RDF></x:xmpmeta>").getBytes(UTF_8);
    }

    private static final String HDR = " xmlns:hdrgm=\"http://ns.adobe.com/hdr-gain-map/1.0/\" hdrgm:Version=\"1.0\"";

    private static double stops(float value) {
        return Math.log(value) / Math.log(2);
    }

    private byte[] gainHeader() throws IOException {
        ByteBuffer values = ByteBuffer.wrap(gainInfo).order(ByteOrder.LITTLE_ENDIAN);
        float[] f = new float[20];
        values.asFloatBuffer().get(f);
        for (int i = 1; i < 16; i += 3) {
            if (f[i] != f[i+1] || f[i] != f[i+2]) throw new IOException("Per-channel gain parameters");
        }
        double low = stops(f[16]), high = stops(f[17]), min = stops(f[1]), max = stops(f[4]);
        String attrs = HDR + " hdrgm:GainMapMin=\"" + min + "\" hdrgm:GainMapMax=\"" + max +
                "\" hdrgm:Gamma=\"" + f[7] + "\" hdrgm:OffsetSDR=\"" + f[10] + "\" hdrgm:OffsetHDR=\"" + f[13] +
                "\" hdrgm:HDRCapacityMin=\"" + low + "\" hdrgm:HDRCapacityMax=\"" + high + "\" hdrgm:BaseRenditionIsHDR=\"False\"";
        ByteBuffer iso = ByteBuffer.allocate(57);
        iso.put((byte) 0x40);
        for (double v : new double[]{low, high, min, max, f[7], f[10], f[13]})
            iso.putInt(Math.toIntExact(Math.round(v * (1 << 20)))).putInt(1 << 20);
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        DataOutputStream header = new DataOutputStream(buffer);
        header.writeShort(0xffd8);
        app(header, 1, XMP, xmp(attrs, ""));
        app(header, 2, ISO, iso.array());
        return buffer.toByteArray();
    }

    private static byte[] mpf(int primary, int gain, int offset) {
        ByteBuffer b = ByteBuffer.allocate(86);
        b.putInt(0x4d504600).putInt(0x4d4d002a).putInt(8).putShort((short) 3);
        b.putInt(0xb0000007).putInt(4).putInt(0x30313030);
        b.putInt(0xb0010004).putInt(1).putInt(2);
        b.putInt(0xb0020007).putInt(32).putInt(50).putInt(0);
        b.putInt(0x30000).putInt(primary).putLong(0);
        b.putInt(0).putInt(gain).putInt(offset).putInt(0);
        return b.array();
    }
    private void encode(File source, RandomAccessFile in, FileOutputStream file) throws IOException {
        DataOutputStream out = new DataOutputStream(new BufferedOutputStream(file, 131072));
        out.writeShort(0xffd8);
        if (exif != null) app(out, 1, new byte[0], exif);
        byte[] gain = null;
        int gainSize = 0, index = 0;
        if (gainLength > 0) {
            gain = gainHeader();
            gainSize = gain.length + gainLength - 2;
            String attrs = HDR + preset + " xmlns:Container=\"http://ns.google.com/photos/1.0/container/\""
                    + " xmlns:Item=\"http://ns.google.com/photos/1.0/container/item/\"";
            String contents = "<Container:Directory><rdf:Seq>"
                    + "<rdf:li rdf:parseType=\"Resource\"><Container:Item Item:Semantic=\"Primary\" Item:Mime=\"image/jpeg\"/></rdf:li>"
                    + "<rdf:li rdf:parseType=\"Resource\"><Container:Item Item:Semantic=\"GainMap\" Item:Mime=\"image/jpeg\" Item:Length=\""
                    + gainSize + "\"/></rdf:li></rdf:Seq></Container:Directory>";
            app(out, 1, XMP, xmp(attrs, contents));
            app(out, 2, ISO, new byte[0]);
            index = out.size() + 4;
            app(out, 2, new byte[0], new byte[86]);
        } else if (!preset.isEmpty()) app(out, 1, XMP, xmp(preset, ""));
        if (profile != null) app(out, 2, "ICC_PROFILE\0\1\1".getBytes(US_ASCII), profile);

        Bitmap image = BitmapFactory.decodeFile(source.getPath());
        if (image == null) throw new IOException("HEIF decode failed");
        try {
            if (image.hasGainmap()) {
                if (gain == null) throw new IOException("Unexpected embedded gain map");
                image.setGainmap(null);
            }
            if (!image.compress(Bitmap.CompressFormat.JPEG, 100, new JpegBody(out, profile != null)))
                throw new IOException("JPEG encode failed");
        } finally {
            image.recycle();
        }
        out.flush();
        FileChannel sink = file.getChannel();
        if (gain != null) {
            int primary = Math.toIntExact(sink.position());
            sink.position(index);
            out.write(mpf(primary, gainSize, primary - index - 4));
            out.flush();
            sink.position(primary);
            out.write(gain);
            out.flush();
            copy(in.getChannel(), gainStart + 2, gainLength - 2, sink);
        }
        copy(in.getChannel(), suffix, in.length() - suffix, sink);
        sink.force(false);
    }

    private static void copy(FileChannel source, long pos, long size, FileChannel sink) throws IOException {
        while (size > 0) {
            long n = source.transferTo(pos, size, sink);
            if (n == 0) throw new EOFException();
            pos += n;
            size -= n;
        }
    }

    // Stream the encoder's tables and scan directly to disk without a second full-size byte array.
    private static final class JpegBody extends OutputStream {
        private final OutputStream out;
        private final boolean replaceProfile;
        private final byte[] marker = new byte[4];
        private int skip = 2, used;
        private boolean body;

        JpegBody(OutputStream out, boolean replaceProfile) {
            this.out = out;
            this.replaceProfile = replaceProfile;
        }

        @Override public void write(int b) throws IOException {
            write(new byte[]{(byte)b}, 0, 1);
        }

        @Override public void write(byte[] data, int pos, int length) throws IOException {
            int end = pos + length;
            while (!body && pos < end) {
                int n = Math.min(skip, end - pos);
                skip -= n;
                pos += n;
                while (pos < end && used < 4) marker[used++] = data[pos++];
                if (used < 4) return;
                used = 0;
                int type = marker[1] & 255;
                if (type == 0xe0 || (type == 0xe2 && replaceProfile)) {
                    skip = (marker[2] & 255) * 256 + (marker[3] & 255) - 2;
                } else {
                    out.write(marker);
                    body = true;
                }
            }
            if (pos < end) out.write(data, pos, end - pos);
        }
    }
}
