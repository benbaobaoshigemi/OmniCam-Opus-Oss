package local.jiege.hook.mastercolor;

import java.io.Reader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import local.jiege.settings.MasterStyle;
import local.jiege.settings.MasterStyles;

public final class PhotoPresetV2OfflineTest {
    private static final String[] COMMON = {"master_look_mode","master_blend_tone","master_blend_colour","master_look_vignette","master_vignette_luma_comp","master_vignette_style","master_vignette_strength","master_vignette_shape","master_exposure_mode_0","master_look_exposure_0","master_align_0","master_wb_temp_0","master_wb_tint_0","master_look_vignette_0","master_vignette_luma_comp_0"};
    private static void assertThat(boolean condition, String reason) {
        if (!condition) throw new AssertionError(reason);
    }

    public static void main(String[] args) throws Exception {
        Path root = Path.of(args.length == 0 ? "." : args[0]);
        Path cases = root.resolve("tools/offline_tests/photo_preset_v2_baseline.tsv");
        int count = 0;
        for (String row : Files.readAllLines(cases, StandardCharsets.UTF_8)) {
            String[] columns = row.split("\\t");
            int id = Integer.parseInt(columns[0]);
            int variant = Integer.parseInt(columns[1]);
            String[] keys = new String[COMMON.length + columns[2].split(" ").length];
            for (int i = 0; i < COMMON.length; i++) {
                String key = COMMON[i];
                keys[i] = i < 8 ? key : key.substring(0, key.length() - 1) + id;
            }
            System.arraycopy(columns[2].split(" "), 0, keys, COMMON.length, keys.length - COMMON.length);
            Map<String, Integer> expected = new LinkedHashMap<>();
            expected.put("master_look", id);
            for (int n = 0; n < keys.length; n++) expected.put(keys[n], n % 2 == 0 ? 600 + n : -600 - n);
            if (expected.containsKey("master_log_family")) expected.put("master_log_family", switch (variant) {
                case 2, 3 -> 1;
                case 4 -> 2;
                case 5 -> 3;
                default -> 0;
            });
            if (expected.containsKey("master_log_arri")) expected.put("master_log_arri", variant == 1 ? 1 : 0);
            if (expected.containsKey("master_log_apple")) expected.put("master_log_apple", variant == 3 ? 1 : 0);
            byte[] golden = HexFormat.of().parseHex(columns[3]);
            MasterStyle style = MasterStyles.byStoredId(id);
            assertThat(Arrays.equals(golden, new MasterPresetSettings(expected).encode(style)), row);
            assertThat(MasterPresetSettings.decode(ByteBuffer.wrap(golden)).equals(expected), "decode " + row);
            count++;
        }
        assertThat(count == 22, "expected all captured baseline styles and distinct Log branch layouts");
        try (Reader def = Files.newBufferedReader(root.resolve("app/src/main/assets/photo_preset_v2_parameters.def"))) {
            List<String> names = PhotoPresetV2Format.readParameterDictionary(def);
            String old = "exposure wb_temp wb_tint vignette vig_comp vig_k vig_f wb boost enhance filter frame grade grain halation "
                    + "light medium mono native preflash print push style user_lut black bleach color_chrome_blue color_chrome color "
                    + "contrast dir dr expired film_preflash gamma head_m head_y highlight hue light_b light_g light_r saturation "
                    + "shadow shoulder toe wb_b wb_r white";
            assertThat(names.equals(List.of(old.split(" "))), "frozen effective parameter position changed");
        }
        byte[] preset = {2, 4, 6};
        String xml = "<rdf:Description xmlns:oc=\"urn:omnicam:1\" oc:Preset=\"AgQG\">";
        assertThat(PhotoPresetV2Format.hasExactXmpRecord(xml, preset), "exact JPEG repeat");
        assertThat(!PhotoPresetV2Format.hasExactXmpRecord(xml, new byte[]{2, 4, 9}), "different JPEG payload");
        assertThat(Arrays.equals(PhotoPresetV2Format.heicRecord(preset), new byte[]{79,109,110,105,67,97,109,0,3,2,4,6}), "HEIC wire compatibility");
        assertThat(PhotoPresetV2Format.heicRecord(new byte[65536]) == null, "oversize HEIC payload");
        System.out.println("PhotoPresetV2OfflineTest: "+count+" old-byte fixtures, 49 parameter positions, and replay identity checks passed");
    }
}
