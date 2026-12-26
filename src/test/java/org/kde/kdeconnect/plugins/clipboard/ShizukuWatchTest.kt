package org.kde.kdeconnect.plugins.clipboard

import android.app.Application
import android.app.NotificationManager
import android.content.ContextWrapper
import android.content.res.Resources
import android.os.Looper
import androidx.core.content.getSystemService
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import rikka.shizuku.ShizukuProvider
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ShizukuWatchTest {

    private lateinit var app: Application
    private lateinit var watch: ShizukuWatch
    private var isRunning = false

    private val notification
        get() = shadowOf(app.getSystemService<NotificationManager>()!!).getNotification(ShizukuWatch.NOTIFICATION_ID)

    @Before
    fun setup() {
        app = ApplicationProvider.getApplicationContext()
        watch = ShizukuWatch(WithTexts(app)) { isRunning }
    }

    /** Unit tests don't come with the app's own resources. */
    private class WithTexts(app: Application) : ContextWrapper(app) {
        @Suppress("DEPRECATION")
        private val resources = object : Resources(app.assets, app.resources.displayMetrics, app.resources.configuration) {
            override fun getText(id: Int): CharSequence = try {
                super.getText(id)
            } catch (_: NotFoundException) {
                "Text $id"
            }
        }

        override fun getResources(): Resources = resources
    }

    private fun pass(minutes: Long) = shadowOf(Looper.getMainLooper()).idleFor(minutes, TimeUnit.MINUTES)

    @Test
    fun tellsThatItIsMissing() {
        shadowOf(app).grantPermissions(ShizukuProvider.PERMISSION)
        watch.start()
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(notification)
        pass(6)
        assertNotNull(notification)

        // Once is enough, until it has been back.
        app.getSystemService<NotificationManager>()!!.cancel(ShizukuWatch.NOTIFICATION_ID)
        watch.start()
        pass(6)
        assertNull(notification)

        watch.stop()
        watch.stop()
        watch.stop()
        pass(1)
    }

    @Test
    fun hidesItWhenNobodyIsConnected() {
        shadowOf(app).grantPermissions(ShizukuProvider.PERMISSION)
        watch.start()
        watch.start()
        pass(6)
        watch.stop()
        pass(1)
        assertNotNull(notification)
        watch.stop()
        pass(1)
        assertNull(notification)
    }

    @Test
    fun keepsQuietWithoutReason() {
        // Never allowed, so it isn't used here.
        watch.start()
        pass(6)
        assertNull(notification)
        watch.stop()
        pass(1)

        shadowOf(app).grantPermissions(ShizukuProvider.PERMISSION)
        isRunning = true
        watch.start()
        pass(6)
        assertNull(notification)
        watch.stop()
        pass(1)
    }
}
