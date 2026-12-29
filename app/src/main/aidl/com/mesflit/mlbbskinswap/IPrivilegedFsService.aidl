package com.mesflit.mlbbskinswap;

import android.os.ParcelFileDescriptor;
import java.util.List;

interface IPrivilegedFsService {
    String ping();
    List<String> filterExisting(in List<String> fullPaths);
    List<String> listDirMatching(String dirPath, in List<String> regexPatterns);
    boolean copyFromRemote(String remoteFullPath, in ParcelFileDescriptor dstFd);
    boolean copyToRemote(in ParcelFileDescriptor srcFd, String remoteFullPath);
    boolean deleteFile(String remoteFullPath);
    void forceStopPackage(String packageName);
    void destroy();
}
