package org.kde.kdeconnect.plugins.control;

interface IKeeperService {
    // Brings the app back once whoever holds this binder is gone.
    void watch(IBinder app, String packageName) = 1;
    // This number is the one that Shizuku ends the service with.
    void destroy() = 16777114;
}
