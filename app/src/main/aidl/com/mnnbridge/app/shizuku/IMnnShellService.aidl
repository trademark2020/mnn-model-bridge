package com.mnnbridge.app.shizuku;

import android.os.ParcelFileDescriptor;
import com.mnnbridge.app.shizuku.ITransferCallback;

interface IMnnShellService {
    void destroy() = 16777114;
    int getUid() = 1;
    String execShell(String command) = 2;
    String copyLocalFile(String srcPath, String destPath, ITransferCallback callback) = 3;
    String writeFromFd(String destPath, in ParcelFileDescriptor pfd, ITransferCallback callback) = 4;
    String writeBytes(String destPath, in byte[] data) = 5;
    String appendFromFd(String destPath, in ParcelFileDescriptor pfd, ITransferCallback callback) = 6;
}
