package com.naihe.repkggui.root;

import android.os.ParcelFileDescriptor;
import com.naihe.repkggui.root.IRootProgressCallback;

interface IRootRepkgService {
    ParcelFileDescriptor scanDirectory(String rootPath, String extensionsCsv, int maxDepth);
    ParcelFileDescriptor resources(String filePath, String version, int index);
    ParcelFileDescriptor inspectWallpaper(String filePath);
    @nullable ParcelFileDescriptor openPreview(String filePath, String entry, boolean embedded);
    @nullable ParcelFileDescriptor openPackage(String filePath);
    boolean deletePackage(
        String filePath,
        String managedDirPath,
        long expectedDev,
        long expectedIno,
        long expectedSize,
        long expectedMtimeSec,
        long expectedMtimeNsec
    );
    ParcelFileDescriptor extractFile(String requestJson, long batchId, long tokenId, IRootProgressCallback callback);
    void cancelExtraction(long tokenId);
}
