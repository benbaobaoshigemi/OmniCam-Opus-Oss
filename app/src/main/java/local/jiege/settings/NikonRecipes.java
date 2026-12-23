package local.jiege.settings;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/** NP3 uses big-endian TLV records. Store the fields used by the Z8 colour renderer in native order. */
public final class NikonRecipes {
    public static final String PREFIX = "nikon_np3_";
    private static final String FILTER_PREFIX = "mc_nikon_z8_np3_";
    private static final String SUFFIX = ".cube.rgb.bin";
    private final File dir;
    private int nextId = 1;

    public static String filterId(int id) {
        return FILTER_PREFIX + id + SUFFIX;
    }

    public static int importId(String filter) {
        if (!filter.startsWith(FILTER_PREFIX) || !filter.endsWith(SUFFIX)) return 0;
        return Integer.parseInt(filter.substring(FILTER_PREFIX.length(), filter.length() - SUFFIX.length()));
    }
    private final File index;

    public NikonRecipes(File dir) {
        this.dir = dir;
        index = new File(dir, "nikon_recipes.txt");
    }

    public Map<Integer, String> items() throws IOException {
        Map<Integer, String> names = new LinkedHashMap<>();
        if (index.isFile()) for (String line : Files.readAllLines(index.toPath())) {
            int sep = line.indexOf('\t');
            if (line.startsWith("#next=")) nextId = Integer.parseInt(line.substring(6));
            if (sep > 0) {
                int id = Integer.parseInt(line.substring(0, sep));
                names.put(id, line.substring(sep + 1));
                nextId = Math.max(nextId, id + 1);
            }
        }
        return names;
    }

    // IDs are also stored in camera presets. Never recycle the last deleted ID.
    private void save(Map<Integer, String> names) throws IOException {
        StringBuilder text = new StringBuilder("#next=").append(nextId).append('\n');
        names.forEach((id, title) -> text.append(id).append('\t').append(title).append('\n'));
        publish(index, text.toString().getBytes(StandardCharsets.UTF_8));
    }

    void rename(int id, String title) throws IOException {
        Map<Integer, String> names = items();
        if (names.replace(id, title) != null) save(names);
    }

    void delete(int id) throws IOException {
        Map<Integer, String> names = items();
        if (names.remove(id) == null) return;
        save(names);
        Files.deleteIfExists(new File(dir, PREFIX + id).toPath());
    }

    private static void publish(File target, byte[] bytes) throws IOException {
        File temp = new File(target.getParentFile(), target.getName() + ".tmp");
        Files.write(temp.toPath(), bytes);
        temp.setReadable(true, false);
        Files.move(temp.toPath(), target.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }

    private static int value(byte raw, byte scale, int def) {
        int n = raw & 255;
        return n < 2 || n == 255 ? def : (n - 128) / Math.max(1, scale & 255);
    }

    public synchronized int add(byte[] file) throws IOException {
        ByteBuffer src = ByteBuffer.wrap(file);
        if (src.remaining() < 4 || src.getInt() != 0x4e435000) throw new IOException("无效的 NP3 文件");
        int[] p = new int[298];
        p[38] = 50;
        String name = "";
        boolean mixer = false, grading = false;
        while (src.hasRemaining()) {
            if (src.remaining() == 4 && src.getInt(src.position()) == 0) break;
            if (src.remaining() < 8) throw new IOException("NP3 记录头不完整");
            int tag = src.getInt(), n = src.getInt();
            if (n < 0 || n > src.remaining()) throw new IOException("NP3 数据不完整");
            int at = src.position();
            if (tag == 0x200) {
                int end = at;
                // Nikon cloud names use a creator suffix after the style name.
                while (end < at + n && file[end] != 0 && file[end] != '_') end++;
                name = new String(file, at, end - at, StandardCharsets.US_ASCII).replaceAll("\\p{Cntrl}", " ").trim();
            } else if (tag >= 0x1a00 && tag <= 0x1e00 && (tag & 255) == 0 && n >= 2) {
                p[(tag >> 8) - 26] = value(file[at], file[at+1], 0);
            } else if (tag == 0x1f00 && n >= 27) {
                mixer = true;
                for (int i=0; i<24; i++) p[5+i] = value(file[at+i], file[at+24+i%3], 0);
            } else if (tag == 0x2000 && n >= 20) {
                grading = true;
                for (int i=0; i<3; i++) {
                    int hue = src.getShort(at+4*i) & 65535;
                    p[29+3*i] = hue == 65535 ? 0 : (hue-32768) / Math.max(1, file[at+12]&255);
                    p[30+3*i] = value(file[at+4*i+2], file[at+13], 0);
                    p[31+3*i] = value(file[at+4*i+3], file[at+14], 0);
                }
                p[38] = value(file[at+16], file[at+17], 50);
                p[39] = value(file[at+18], file[at+19], 0);
            } else if (tag == 2) {
                if (n < 578) throw new IOException("NP3 曲线不完整");
                p[40] = 1;
                for (int i=0; i<257; i++) p[41+i] = src.getShort(at+64+2*i)&65535;
            }
            src.position(at+n);
        }
        if (name.isEmpty() || !mixer || !grading) throw new IOException("请选择尼康灵活色彩 NP3 配方");
        ByteBuffer buffer = ByteBuffer.allocate(p.length*4).order(ByteOrder.LITTLE_ENDIAN);
        buffer.asIntBuffer().put(p);
        Map<Integer, String> names = items();
        for (Map.Entry<Integer, String> item : names.entrySet()) {
            int key = item.getKey();
            if (item.getValue().equals(name) && Arrays.equals(buffer.array(),
                    Files.readAllBytes(new File(dir, PREFIX+key).toPath()))) return key;
        }
        int id = nextId++;
        dir.mkdirs();
        publish(new File(dir, PREFIX+id), buffer.array());
        names.put(id, name);
        save(names);
        return id;
    }
}
