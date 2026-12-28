package org.kde.kdeconnect.plugins.control;

import android.os.ParcelFileDescriptor;

interface IControlService {
    // What comes from the service, and what goes to it. An IllegalStateException says why it can't be opened.
    ParcelFileDescriptor[] open(String service) = 1;
    // What InputInjector does.
    void touch(int action, float x, float y) = 2;
    void scroll(float x, float y, float steps) = 3;
    void press(int key) = 4;
    // Turns the screen off and locks the phone. Whether that went well.
    boolean lock() = 5;
    // What HotspotSwitch does.
    boolean setHotspot(boolean isOn) = 6;
    @nullable String[] hotspotAccess() = 7;
    // This number is the one that Shizuku ends the service with.
    void destroy() = 16777114;
}
