package com.naihe.repkggui.root;

import android.os.ParcelFileDescriptor;
import com.naihe.repkggui.root.IRootProgressCallback;

interface IRootRepkgService {
    ParcelFileDescriptor scanDirectory(String rootPath, String extensionsCsv, int maxDepth);
    ParcelFileDescriptor inspectWallpaper(String filePath);
    @nullable ParcelFileDescriptor openPreview(String filePath, String entry, boolean embedded);
    ParcelFileDescriptor extractFile(String requestJson, long batchId, long tokenId, IRootProgressCallback callback);
    void cancelExtraction(long tokenId);
}
