package local.jiege.hook.guard;

import java.io.ByteArrayInputStream;
import java.io.FileNotFoundException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.Properties;

/** Manual JVM fixture: no Android device, /odm, or installed APK is read. */
public final class MountedPayloadOfflineTest {
    public static void main(String[] args) throws Exception {
        String config = "etc/camera/config/camera_unit_feature_config.protobuf";
        String route = "lib64/libAlgoInterface.so";
        String filter = "lib64/libmsnativefilter.so";
        String lut = "etc/camera/meishe_lut/polaroid_sdr.mslut";
        String layer = "etc/camera/meishe_lut/polaroid-layer1.rgba";
        String[] paths = {config, route, filter, lut, layer, "etc/camera/meishe_lut/polaroid-layer2.rgba"};
        Properties expected = new Properties();
        expected.setProperty("role.camera-config", config);
        expected.setProperty("role.shared-libraries", route + "," + filter);
        expected.setProperty("role.shared-lookups", lut + "," + layer + "," + paths[5]);
        Map<String, byte[]> visible = new HashMap<>();
        for (String path : paths) {
            byte[] data = path.getBytes(StandardCharsets.US_ASCII);
            visible.put(path, data);
            expected.setProperty(path, data.length + ":" + HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(data)));
        }
        MountedPayload.OpenFile read = path -> {
            byte[] data = visible.get(path);
            if (data == null) throw new FileNotFoundException(path);
            return new ByteArrayInputStream(data);
        };
        require(MountedPayload.inspect(expected, read, true).cameraReady(), "all six stable files verified");
        byte[] configBytes = visible.remove(config);
        require(!MountedPayload.inspect(expected, read, true).cameraReady(), "camera rejects missing mode config");
        require(MountedPayload.inspect(expected, read, false).galleryReady(), "gallery does not rely on camera mode config");
        visible.put(config, configBytes);

        byte[] routeBytes = visible.get(route);
        byte[] stock = routeBytes.clone();
        stock[0] ^= 1;
        visible.put(route, stock);
        var stale = MountedPayload.inspect(expected, read, true);
        require(!stale.libraries() && stale.lookups() && !stale.cameraReady(), "same-size stock library does not pass");
        visible.put(route, routeBytes);

        byte[] filterBytes = visible.remove(filter);
        require(!MountedPayload.inspect(expected, read, false).galleryReady(), "missing Meishe library fails gallery");
        visible.put(filter, filterBytes);
        visible.remove(layer);
        var incomplete = MountedPayload.inspect(expected, read, true);
        require(incomplete.libraries() && !incomplete.lookups(), "Polaroid sentinel alone does not pass");
        visible.put(layer, layer.getBytes(StandardCharsets.US_ASCII));
        expected.remove(lut);
        require(!MountedPayload.inspect(expected, read, true).cameraReady(), "absent manifest entry fails closed");
        expected.setProperty(lut, visible.get(lut).length + ":" + HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(visible.get(lut))));
        class CountedInput extends ByteArrayInputStream {
            final String path;
            final int[] bytes;
            CountedInput(String path, byte[] payload, int[] bytes) {
                super(payload); this.path = path; this.bytes = bytes;
            }
            @Override public synchronized int read(byte[] data, int off, int len) {
                int n = super.read(data, off, len);
                if (n > 0) bytes[0] += n;
                return n;
            }
        }
        int[] readBytes = {0};
        Map<String, String> identities = new HashMap<>();
        int expectedBytes = 0;
        for (String path : paths) {
            identities.put(path, "fstat:" + path + ":0");
            expectedBytes += visible.get(path).length;
        }
        MountedPayload.OpenFile counted = path -> {
            byte[] data = visible.get(path);
            if (data == null) throw new FileNotFoundException(path);
            return new CountedInput(path, data, readBytes);
        };
        MountedPayload.OpenIdentity identity = input -> identities.get(((CountedInput) input).path);
        Properties first = new Properties();
        require(MountedPayload.inspect(expected, counted, identity, new Properties(), first, true).cameraReady()
                && first.size() == 6 && readBytes[0] == expectedBytes, "cold check hashes everything");
        readBytes[0] = 0;
        Properties repeat = new Properties();
        require(MountedPayload.inspect(expected, counted, identity, first, repeat, true).cameraReady()
                && first.equals(repeat) && readBytes[0] == 0, "warm check reads no payload bytes");

        // A replacement of equal length reserves no shortcut even if its bytes are unchanged.
        identities.put(route, "fstat:" + route + ":1");
        Properties afterReplace = new Properties();
        require(MountedPayload.inspect(expected, counted, identity, repeat, afterReplace, true).cameraReady()
                && readBytes[0] == routeBytes.length, "changed inode or timestamp invalidates one file");
        readBytes[0] = 0;
        String previousDigest = expected.getProperty(route);
        expected.setProperty(route, routeBytes.length + ":" + "0".repeat(64));
        require(!MountedPayload.inspect(expected, counted, identity, afterReplace, new Properties(), true).cameraReady()
                && readBytes[0] == routeBytes.length, "changed expected digest invalidates one file");
        expected.setProperty(route, previousDigest);

        readBytes[0] = 0;
        identities.remove(route);
        Properties noIdentity = new Properties();
        require(MountedPayload.inspect(expected, counted, identity, afterReplace, noIdentity, true).cameraReady()
                && readBytes[0] == routeBytes.length && !noIdentity.containsKey(route), "unavailable identity hashes and does not cache");
        readBytes[0] = 0;
        identities.put(route, "fstat:" + route + ":1");
        afterReplace.setProperty(route, "broken-cache-token");
        require(MountedPayload.inspect(expected, counted, identity, afterReplace, new Properties(), true).cameraReady()
                && readBytes[0] == routeBytes.length, "corrupt cache entry hashes and cannot grant a hit");
        readBytes[0] = 0;
        Properties prior = new Properties();
        MountedPayload.inspect(expected, counted, identity, new Properties(), prior, true);
        readBytes[0] = 0;
        visible.remove(route);
        require(!MountedPayload.inspect(expected, counted, identity, prior, new Properties(), true).cameraReady()
                && readBytes[0] == 0, "cache never permits a missing payload");
        visible.put(route, routeBytes);
        int[] routeStats = {0};
        MountedPayload.OpenIdentity unstable = input -> {
            String path = ((CountedInput) input).path;
            return route.equals(path) && ++routeStats[0] > 1 ? "fstat:changed-during-check" : identities.get(path);
        };
        Properties raceOutput = new Properties();
        require(!MountedPayload.inspect(expected, counted, unstable, prior, raceOutput, true).cameraReady()
                && !raceOutput.containsKey(route), "identity race cannot reuse or publish a successful cache entry");
        System.out.println("MountedPayloadOfflineTest: 15 checks passed (warm launch reads zero payload bytes)");
    }
    private static void require(boolean value, String label) {
        if (!value) throw new AssertionError(label);
    }
}
