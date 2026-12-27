package com.mnnbridge.app.shizuku;

oneway interface ITransferCallback {
    void onBytesWritten(long bytesWritten);
}
