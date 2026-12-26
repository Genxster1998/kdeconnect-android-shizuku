package org.kde.kdeconnect.plugins.control;

import android.os.ParcelFileDescriptor;

interface IControlService {
    // What comes from the service, and what goes to it. An IllegalStateException says why it can't be opened.
    ParcelFileDescriptor[] open(String service) = 1;
    // This number is the one that Shizuku ends the service with.
    void destroy() = 16777114;
}
