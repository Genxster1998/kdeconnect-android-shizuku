/*
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.notifications

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class AppKindTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun install(name: String, action: String, scheme: String) {
        val activity = ComponentName(name, "$name.Main")
        val packages = shadowOf(context.packageManager)
        packages.addActivityIfNotPresent(activity)
        packages.addIntentFilterForActivity(activity, IntentFilter(action).apply {
            addCategory(Intent.CATEGORY_DEFAULT)
            addDataScheme(scheme)
        })
    }

    @Test
    fun appsAreKnownByTheLinksTheyOpen() {
        install("org.example.keys", Intent.ACTION_VIEW, "otpauth")
        install("org.example.sms", Intent.ACTION_SENDTO, "smsto")
        install("org.example.post", Intent.ACTION_SENDTO, "mailto")
        install("org.example.video", Intent.ACTION_VIEW, "https")

        assertEquals(AppKind.CODES, AppKind.of(context, "org.example.keys", false))
        assertEquals(AppKind.TEXTS, AppKind.of(context, "org.example.sms", true))
        assertEquals(AppKind.MAIL, AppKind.of(context, "org.example.post", false))
        assertEquals(AppKind.OTHER, AppKind.of(context, "org.example.video", false))
        assertEquals(AppKind.OTHER, AppKind.of(context, "org.example.gone", false))
        // Remembered as what it is, and not by its last notification.
        assertEquals(AppKind.CHAT, AppKind.of(context, "org.example.video", true))
        assertEquals(AppKind.OTHER, AppKind.of(context, "org.example.video", false))
    }
}
