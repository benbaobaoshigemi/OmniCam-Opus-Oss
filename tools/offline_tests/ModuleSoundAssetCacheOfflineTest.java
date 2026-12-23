package local.jiege.hook.common;

import java.nio.file.Files;

public final class ModuleSoundAssetCacheOfflineTest {
    public static void main(String[] args) throws Exception {
        byte[] original = {1,2,3};
        byte[] changed = {1,2,4};
        if (ModuleSoundAssetCache.contentId(original).equals(ModuleSoundAssetCache.contentId(changed)))
            throw new AssertionError("changed equal-length asset reused identity");
        if (!ModuleSoundAssetCache.contentId(original).equals(ModuleSoundAssetCache.contentId(original.clone())))
            throw new AssertionError("identical packaged content did not reuse identity");
        var file = Files.createTempFile("omnicam-packaged-sound-test-", ".ogg");
        Files.write(file, changed);
        if (ModuleSoundAssetCache.hasExactBytes(file, original) || !ModuleSoundAssetCache.hasExactBytes(file, changed))
            throw new AssertionError("on-disk identity is not content-based");
        System.out.println("ModuleSoundAssetCacheOfflineTest: unchanged reuse, equal-length change and disk content checks passed");
    }
}
