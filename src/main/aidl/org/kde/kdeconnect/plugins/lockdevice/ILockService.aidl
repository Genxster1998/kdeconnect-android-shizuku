package org.kde.kdeconnect.plugins.lockdevice;

interface ILockService {
    boolean lock() = 1;
    // This number is the one that Shizuku ends the service with.
    void destroy() = 16777114;
}
