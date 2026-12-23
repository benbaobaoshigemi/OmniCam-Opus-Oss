package local.jiege.hook.mastercolor;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.StringJoiner;

import local.jiege.settings.HncsStyle;
import local.jiege.settings.X100viStyle;
import local.jiege.settings.LogLutStore;
import local.jiege.settings.LogStyle;
import local.jiege.settings.MasterAlign;
import local.jiege.settings.MasterFilterContract;
import local.jiege.settings.NikonRecipes;
import local.jiege.settings.NikonStyle;
import local.jiege.settings.MasterStyle;
import local.jiege.settings.MasterStyles;
import local.jiege.settings.ModuleSettings;

/** Reads the capture record written by MasterPresetWriter and encodePreset in master_color.cpp. */
public record PhotoPreset(String label, String settings) {
    public static PhotoPreset read(File file) throws IOException {
        try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
            byte[] bytes = in.readUnsignedShort() == 0xffd8 ? jpeg(in) : heic(in);
            if (bytes == null || bytes.length < 4 || bytes[0] != 2) return null;
            return decode(bytes);
        }
    }

    private static byte[] heic(RandomAccessFile in) throws IOException {
        long size = in.length();
        for (long pos = 0; pos + 8 <= size;) {
            in.seek(pos);
            long length = Integer.toUnsignedLong(in.readInt());
            int type = in.readInt();
            if (length < 8 || length > size - pos || type == 0x6d646174) break;
            if (type == 0x66726565 && length >= 8 + PhotoPresetV2Format.HEIC_HEADER_SIZE) {
                byte[] magic = new byte[PhotoPresetV2Format.HEIC_MAGIC_SIZE];
                in.readFully(magic);
                if (PhotoPresetV2Format.hasHeicMagic(magic)) {
                    int count = in.readUnsignedShort();
                    if (count > length - 8 - PhotoPresetV2Format.HEIC_HEADER_SIZE) return null;
                    byte[] bytes = new byte[count];
                    in.readFully(bytes);
                    return bytes;
                }
            }
            pos += length;
        }
        return null;
    }

    private static byte[] jpeg(RandomAccessFile in) throws IOException {
        String field = PhotoPresetV2Format.XMP_ATTRIBUTE;
        while (in.readUnsignedByte() == 255) {
            int marker = in.readUnsignedByte();
            if (marker == 0xda || marker == 0xd9) break;
            int n = in.readUnsignedShort() - 2;
            if (n < 0) break;
            if (marker != 0xe1) {
                in.seek(in.getFilePointer() + n);
                continue;
            }
            byte[] segment = new byte[n];
            in.readFully(segment);
            String xml = new String(segment, StandardCharsets.UTF_8);
            if (!xml.contains(PhotoPresetV2Format.XMP_NAMESPACE)) continue;
            int start = xml.indexOf(field);
            if (start < 0) continue;
            start += field.length();
            int end = xml.indexOf('"', start);
            if (end > start) return Base64.getDecoder().decode(xml.substring(start, end));
        }
        return null;
    }

    private static String string(ByteBuffer buffer) {
        byte[] bytes = new byte[buffer.get() & 255];
        buffer.get(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    static PhotoPreset decode(byte[] bytes) {
        ByteBuffer buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        buffer.get();
        int length = buffer.getShort() & 65535;
        ByteBuffer raw = buffer.slice();
        raw.limit(length);
        int index = raw.get(0) & 255;
        MasterStyle style = MasterStyles.byStoredId(index);
        if (style.index != index) return null;
        Map<String, Integer> values = MasterPresetSettings.decode(raw);
        buffer.position(buffer.position() + length);
        MasterStyle.IntLookup lookup = key -> values.getOrDefault(key, 0);
        String label = style.label;
        StringJoiner text = new StringJoiner("\n");
        StringJoiner details = new StringJoiner("\n");
        if (style instanceof LogStyle) {
            String base = LogStyle.baseFor(index, lookup);
            label = switch (base) {
                case "llog" -> "LeicaLooks";
                case "arri_c3" -> "LogC3";
                case "arri_c4" -> "LogC4";
                case "applelog" -> "Apple Log";
                case "applelog2" -> "Apple Log 2";
                default -> "D-Log";
            };
            int pick = lookup.get(LogStyle.pickKey(base));
            if ("llog".equals(base)) details.add("基底　L-Log");
            String name = pick < 0 ? imported(base, -pick) : LogStyle.pickLabels(base)[pick];
            details.add("滤镜　" + name);
            details.add("亮度　" + LogStyle.LEVEL_LABELS[lookup.get(LogStyle.levelKey(index))]);
        } else {
            MasterStyle.Choice[] choices = style.choices();
            int grain = style instanceof HncsStyle ? HncsStyle.GRAIN_PRESET.indexOf(lookup) : 0;
            boolean customGrain = grain == HncsStyle.GRAIN_PRESET_CUSTOM;
            for (MasterStyle.Choice choice : choices) {
                int pick = lookup.get(choice.key);
                String name = index == NikonStyle.INDEX && pick < 0 ? imported(null, -pick)
                        : choice.label(choice.indexOf(lookup), lookup);
                boolean used = choice.visible.test(lookup) && choice.offered(choice.indexOf(lookup), lookup);
                if (choice == HncsStyle.GRAIN_TYPE) used = customGrain;
                if (choice == X100viStyle.GRAIN_SIZE) used = X100viStyle.GRAIN_STRENGTH.indexOf(lookup) != 0;
                if (used) details.add(choice.title + "　" + name);
                if (index == 3 && choice == choices[0]) label = name.replace(" ", "");
            }
            if (grain > 0 && !customGrain) {
                int[] preset = HncsStyle.GRAIN_PRESET_VALUES[grain];
                details.add("颗粒类型　" + HncsStyle.GRAIN_TYPE.labels[preset[0]]);
                for (int i = 0; i < HncsStyle.GRAIN_PARAMS.length; i++)
                    details.add(HncsStyle.GRAIN_PARAMS[i].title + "　" + preset[i + 1]);
            }
            MasterStyle.Param[] active = customGrain ? HncsStyle.GRAIN_PARAMS : style.params(lookup);
            for (MasterStyle.Param param : active) {
                int value = lookup.get(param.key);
                String display = param.display(value);
                String title = param.title;
                if (index == 7) title = (param.key.contains("_agx_") ? "AgX " :
                        param.key.contains("_filmic_") ? "Filmic " : "Sigmoid ") + title;
                details.add(title + "　" + display);
            }
        }
        text.add("大师色彩 · " + (index == 3 ? style.label : label));
        if (details.length() > 0) text.add(details.toString());

        string(buffer);
        int tone = buffer.get() & 255;
        int colour = buffer.get() & 255;
        Float effectiveEv = null;
        boolean split = false;
        while (buffer.hasRemaining()) {
            int tag = buffer.get() & 255;
            int id = tag & 127;
            String key = id == 0 ? string(buffer) : PhotoPresetV2Format.parameterName(id);
            float value = tag >= 128 ? buffer.get() : buffer.getFloat();
            if ("exposure".equals(key)) effectiveEv = value;
            if ("filter_base".equals(key)) split = value != 0;
        }
        if (style.blendable()) {
            boolean blend = !split && lookup.get(ModuleSettings.MASTER_LOOK_MODE) == MasterStyles.MODE_BLEND;
            text.add("色彩混合　" + (blend ? "混合模式" : "替换模式"));
            if (blend) text.add("混合比例　影调 " + tone + "% · 色彩 " + colour + "%");
            text.add("\n【曝光与白平衡】");
            if (lookup.get(MasterAlign.exposureModeKey(index)) == MasterAlign.MODE_ALIGN) {
                if (MasterAlign.covered(style.lookId(lookup)))
                    text.add("曝光补偿　对齐原厂 · " + MasterAlign.LABELS[lookup.get(MasterAlign.alignKey(index))]);
                if (!split && effectiveEv != null) text.add("基底曝光补偿　" + signed(effectiveEv) + " EV");
            } else {
                text.add("曝光补偿　偏移量 " + signed(lookup.get(MasterAlign.exposureKey(index)) / 100.0) + " EV");
            }
            text.add("色温偏移　" + signed(lookup.get(MasterAlign.wbTempKey(index))) + " K");
            text.add("青品偏移　" + signed(lookup.get(MasterAlign.wbTintKey(index))));
        }

        int mode = lookup.get(ModuleSettings.MASTER_FILM_VIGNETTE);
        boolean follow = mode == ModuleSettings.VIGNETTE_FOLLOW_ENGINE;
        boolean on = follow ? lookup.get(ModuleSettings.vignetteKey(index)) > 0 : mode == ModuleSettings.VIGNETTE_ON;
        text.add("\n【光学暗角】");
        text.add("暗角模拟　" + (follow ? "跟随引擎 · " : "") + enabled(on));
        if (on) {
            boolean flavour = lookup.get(ModuleSettings.MASTER_VIGNETTE_STYLE) == ModuleSettings.VIGNETTE_STYLE_FLAVOUR;
            text.add("暗角风格　" + (flavour ? "风味" : "物理"));
            if (flavour) {
                text.add("暗角强度　" + new String[]{"轻", "中", "重"}[lookup.get(ModuleSettings.MASTER_VIGNETTE_STRENGTH)]);
                text.add("暗角形状　" + new String[]{"广角", "标准", "中焦"}[lookup.get(ModuleSettings.MASTER_VIGNETTE_SHAPE)]);
            }
            if (index != 0 && (tone != 0 || colour != 0)) {
                if (follow) text.add("引擎亮度补偿　" + lookup.get(ModuleSettings.vignetteCompKey(index)) + "%");
                else text.add("全局亮度补偿　" + lookup.get(ModuleSettings.MASTER_VIGNETTE_LUMA_COMP) + "%");
            }
        }
        text.add("\n设置码　" + Base64.getEncoder().encodeToString(bytes));
        return new PhotoPreset(label, text.toString());
    }

    private static String enabled(boolean on) {
        return on ? "开启" : "关闭";
    }

    private static String number(double value) {
        return java.math.BigDecimal.valueOf(value).setScale(3, java.math.RoundingMode.HALF_UP)
                .stripTrailingZeros().toPlainString();
    }

    private static String signed(double value) {
        return (value > 0 ? "+" : "") + number(value);
    }

    private static String imported(String base, int id) {
        String fallback = (base == null ? "导入配方 #" : "导入 LUT #") + id;
        try {
            File prefs = new de.robv.android.xposed.XSharedPreferences(
                    MasterFilterContract.MODULE_PACKAGE, ModuleSettings.FILE).getFile();
            if (prefs == null) return fallback;
            File dir = prefs.getParentFile();
            if (base == null) return new NikonRecipes(dir).items().getOrDefault(id, fallback);
            for (LogLutStore.Item item : new LogLutStore(dir).items(base))
                if (item.id == id) return item.title;
        } catch (IOException e) {
            local.jiege.hook.common.Log.e("MasterPhotoTag", "read imported title", e);
        }
        return fallback;
    }
}
