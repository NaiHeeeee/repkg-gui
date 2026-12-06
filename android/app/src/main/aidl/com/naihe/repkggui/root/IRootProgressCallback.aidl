package com.naihe.repkggui.root;

oneway interface IRootProgressCallback {
    void onProgress(long batchId, long tokenId, int current, int total, String entryPath);
}
