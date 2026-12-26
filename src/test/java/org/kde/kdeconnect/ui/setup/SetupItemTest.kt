/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.ui.setup

import android.Manifest
import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class SetupItemTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun asksOnlyForWhatIsMissing() {
        assertFalse(SetupItem.MESSAGES.isDone(app))
        shadowOf(app).grantPermissions(Manifest.permission.READ_SMS, Manifest.permission.SEND_SMS)
        assertEquals(listOf("pm grant ${app.packageName} ${Manifest.permission.RECEIVE_SMS}"), SetupItem.MESSAGES.commands(app))
        shadowOf(app).grantPermissions(Manifest.permission.RECEIVE_SMS)
        assertTrue(SetupItem.MESSAGES.isDone(app))
        assertTrue(SetupItem.MESSAGES.commands(app).isEmpty())
    }

    @Test
    fun leavesOutWhatAndroidDoesNotHave() {
        assertFalse(SetupItem.CODES in SetupItem.all())
        assertTrue(SetupItem.SHOWING in SetupItem.all())
        assertNull(SetupItem.CODES.page(app))
    }

    @Test
    @Config(sdk = [28])
    fun suitsOlderPhones() {
        assertEquals(
            listOf(SetupItem.NOTIFICATIONS, SetupItem.CALLS, SetupItem.MESSAGES, SetupItem.POINTER, SetupItem.BATTERY),
            SetupItem.all()
        )
        assertTrue(SetupItem.NOTIFICATIONS.commands(app).single().endsWith("/org.kde.kdeconnect.plugins.notifications.NotificationReceiver"))
    }
}
