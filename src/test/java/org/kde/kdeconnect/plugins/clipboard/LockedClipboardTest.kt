/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.clipboard

import android.app.Application
import android.app.KeyguardManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.core.content.getSystemService
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class LockedClipboardTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val clipboard = app.getSystemService<ClipboardManager>()!!
    private val lock = shadowOf(app.getSystemService<KeyguardManager>()!!)

    private fun unlock() {
        lock.setKeyguardLocked(false)
        app.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT))
        ShadowLooper.idleMainLooper()
    }

    private val text: String? get() = clipboard.primaryClip?.getItemAt(0)?.text?.toString()

    @Test
    fun arrivesOnceThePhoneIsUnlocked() {
        val listener = ClipboardListener.instance(app)
        ShadowLooper.idleMainLooper()
        lock.setKeyguardLocked(true)
        listener.setText("first")
        listener.setText("from the Mac")
        // As if the phone hadn't taken it.
        clipboard.clearPrimaryClip()
        unlock()
        assertEquals("from the Mac", text)

        // Not in place of something newer.
        lock.setKeyguardLocked(true)
        listener.setText("old")
        clipboard.setPrimaryClip(ClipData.newPlainText(null, "copied since"))
        ShadowLooper.idleMainLooper()
        unlock()
        assertEquals("copied since", text)
    }
}
