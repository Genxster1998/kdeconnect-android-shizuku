/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.control

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.edit
import org.kde.kdeconnect.NetworkPacket
import org.kde.kdeconnect.helpers.NotificationHelper
import org.kde.kdeconnect.helpers.ThreadHelper
import org.kde.kdeconnect.helpers.security.SslHelper
import org.kde.kdeconnect.plugins.Plugin
import org.kde.kdeconnect.plugins.PluginFactory.LoadablePlugin
import org.kde.kdeconnect.ui.PluginSettingsFragment
import org.kde.kdeconnect_tp.R
import rikka.shizuku.Shizuku
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket
import javax.net.ssl.SSLSocket

/**
 * Gives a computer the rights that it would have over adb, by way of Shizuku and over the connection
 * that both are paired for. Whoever has this phone allows each computer by itself, sees when it's in
 * use, and can end it.
 */
@LoadablePlugin
class ControlPlugin : Plugin() {

    @VisibleForTesting
    internal var inBackground: (() -> Unit) -> Unit = { work -> ThreadHelper.runOnNewThread(work) }

    @VisibleForTesting
    internal var shizukuState: () -> ControlHelper.State = { ControlHelper.instance(context).state }

    @VisibleForTesting
    internal var open: (String) -> Pair<InputStream, OutputStream> = { ControlHelper.instance(context).open(it) }

    @VisibleForTesting
    internal var secure: (Socket) -> Socket = ::secured

    private val handler = Handler(Looper.getMainLooper())
    private var server: ControlServer? = null

    /** Nothing listens for computers that don't know what this is. */
    private var wasAsked = false

    private val shizukuCame = Shizuku.OnBinderReceivedListener { inBackground(::update) }
    private val shizukuWent = Shizuku.OnBinderDeadListener { inBackground(::update) }
    private val shizukuAnswered = Shizuku.OnRequestPermissionResultListener { _, _ -> inBackground(::update) }
    private val settingsChanged = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> inBackground(::update) }

    override val displayName: String
        get() = context.getString(R.string.pref_plugin_control)

    override val description: String
        get() = context.getString(R.string.pref_plugin_control_desc)

    override val hasSettings: Boolean = true

    override val settingsScope: SettingsScope = SettingsScope.PER_DEVICE

    override fun getSettingsFragment(activity: Activity): PluginSettingsFragment =
        PluginSettingsFragment.newInstance(pluginKey, device.deviceId, R.xml.controlplugin_preferences)

    private val isAllowed: Boolean get() = preferences.getBoolean(KEY_ALLOWED, false)

    /** Whether other plugins may use Shizuku for this computer. */
    internal val isUsable: Boolean get() = isAllowed && shizukuState() == ControlHelper.State.READY

    /** Runs a command with adb's rights and returns its status, or is null while that isn't allowed or possible. */
    internal val runner: ((String) -> Int)?
        get() = if (isUsable) ControlHelper.instance(context)::run else null

    /** Then it may not ask again. */
    private val isRefused: Boolean get() = !isAllowed && preferences.getBoolean(KEY_REFUSED, false)

    override fun onCreate() {
        Shizuku.addBinderReceivedListener(shizukuCame)
        Shizuku.addBinderDeadListener(shizukuWent)
        Shizuku.addRequestPermissionResultListener(shizukuAnswered)
        preferences.registerOnSharedPreferenceChangeListener(settingsChanged)
    }

    override fun onDestroy() {
        Shizuku.removeBinderReceivedListener(shizukuCame)
        Shizuku.removeBinderDeadListener(shizukuWent)
        Shizuku.removeRequestPermissionResultListener(shizukuAnswered)
        preferences.unregisterOnSharedPreferenceChangeListener(settingsChanged)
        synchronized(this) {
            wasAsked = false
            wasUsable = false
            server?.close()
            server = null
        }
        handler.removeCallbacksAndMessages(null)
        hide(QUESTION)
        hide(SIGN)
    }

    override fun onDeviceUnpaired(context: Context, deviceId: String) {
        context.getSharedPreferences("${deviceId}_${pluginKey}_preferences", Context.MODE_PRIVATE).edit { clear() }
    }

    override fun onPacketReceived(np: NetworkPacket): Boolean {
        if (np.type != PACKET_TYPE_CONTROL_REQUEST) return false
        synchronized(this) { wasAsked = true }
        if (np.getBoolean("ask")) ask()
        inBackground(::update)
        return true
    }

    /** Starts or ends the server as it's needed, and tells the computer. */
    @Synchronized
    private fun update() {
        if (!wasAsked) return
        val shizuku = shizukuState()
        if (isAllowed && shizuku == ControlHelper.State.READY) {
            if (server == null) server = ControlServer(secure, open, ::showUse)
        } else {
            server?.close()
            server = null
        }
        if (isAllowed) hide(QUESTION)
        val np = NetworkPacket(PACKET_TYPE_CONTROL)
        np["isAllowed"] = isAllowed
        np["isRefused"] = isRefused
        np["canAsk"] = !isRefused && NotificationManagerCompat.from(context).areNotificationsEnabled()
        np["shizuku"] = shizuku.word
        server?.let { np["port"] = it.port }
        device.sendPacket(np)
        // Some plugins only run with this.
        val isUsable = server != null
        if (isUsable != wasUsable) device.launchBackgroundReloadPluginsFromSettings()
        wasUsable = isUsable
    }

    private var wasUsable = false

    private fun secured(socket: Socket): Socket {
        val secured = SslHelper.convertToSslSocket(context, socket, device.deviceId, isDeviceTrusted = true, clientMode = false)
        (secured as SSLSocket).startHandshake()
        // The handshake made sure of it already. This opens the whole phone, though.
        if (secured.session.peerCertificates.firstOrNull() != device.certificate) {
            secured.close()
            throw IOException("not the paired computer")
        }
        return secured
    }

    // What it shows

    private fun ask() {
        if (isAllowed) {
            if (shizukuState() == ControlHelper.State.DENIED) {
                try {
                    Shizuku.requestPermission(REQUEST_CODE)
                } catch (e: RuntimeException) {
                    Log.w(TAG, "Couldn't ask for Shizuku's permission", e)
                }
            }
            return
        }
        if (isRefused) return
        val text = context.getString(R.string.control_question_text)
        val allow = NotificationCompat.Action.Builder(0, context.getString(R.string.control_allow), intent(ACTION_ALLOW))
            .setAuthenticationRequired(true)
            .build()
        show(
            QUESTION,
            NotificationCompat.Builder(context, NotificationHelper.Channels.HIGHPRIORITY)
                .setContentTitle(context.getString(R.string.control_question_title, device.name))
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .addAction(allow)
                .addAction(0, context.getString(R.string.control_refuse), intent(ACTION_REFUSE))
        )
    }

    private fun showUse(isInUse: Boolean) {
        handler.post {
            handler.removeCallbacksAndMessages(SIGN)
            if (!isInUse) {
                // Between two short commands it would only flicker.
                handler.postAtTime({ hide(SIGN) }, SIGN, android.os.SystemClock.uptimeMillis() + LINGER_MILLIS)
                return@post
            }
            if (synchronized(this) { server == null }) return@post
            show(
                SIGN,
                NotificationCompat.Builder(context, NotificationHelper.Channels.CONTROL)
                    .setContentTitle(context.getString(R.string.control_sign_title, device.name))
                    .setContentText(context.getString(R.string.control_sign_text))
                    .setPriority(NotificationCompat.PRIORITY_LOW)
                    .setOngoing(true)
                    .setOnlyAlertOnce(true)
                    .addAction(0, context.getString(R.string.control_stop), intent(ACTION_END))
            )
        }
    }

    private fun intent(action: String): PendingIntent {
        val intent = Intent(context, ControlReceiver::class.java).setAction(action)
            // Makes it another one for each computer.
            .setData(Uri.fromParts("domo", device.deviceId, null))
        return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun show(what: String, notification: NotificationCompat.Builder) {
        try {
            NotificationManagerCompat.from(context).notify(what + device.deviceId, NOTIFICATION_ID, notification.setSmallIcon(R.drawable.ic_notification).build())
        } catch (e: SecurityException) {
            Log.w(TAG, "Not allowed to show notifications", e)
        }
    }

    private fun hide(what: String) = NotificationManagerCompat.from(context).cancel(what + device.deviceId, NOTIFICATION_ID)

    override val supportedPacketTypes: Array<String> = arrayOf(PACKET_TYPE_CONTROL_REQUEST)

    override val outgoingPacketTypes: Array<String> = arrayOf(PACKET_TYPE_CONTROL)

    companion object {
        private const val TAG = "ControlPlugin"
        private const val QUESTION = "question:"
        private const val SIGN = "sign:"
        private const val REQUEST_CODE = 0x5514
        private const val LINGER_MILLIS = 3000L

        @VisibleForTesting
        const val NOTIFICATION_ID = 0x5513

        const val ACTION_ALLOW = "org.kde.kdeconnect.plugins.control.allow"
        const val ACTION_REFUSE = "org.kde.kdeconnect.plugins.control.refuse"
        const val ACTION_END = "org.kde.kdeconnect.plugins.control.end"

        private const val KEY_ALLOWED = "control_allowed"
        private const val KEY_REFUSED = "control_refused"

        /** Also for a computer that isn't connected. */
        internal fun isAllowed(context: Context, deviceId: String): Boolean =
            context.getSharedPreferences("${deviceId}_${getPluginKey(ControlPlugin::class.java)}_preferences", Context.MODE_PRIVATE).getBoolean(KEY_ALLOWED, false)

        /** For a computer that isn't connected right now, too. */
        internal fun answer(preferences: SharedPreferences, action: String) = preferences.edit {
            putBoolean(KEY_ALLOWED, action == ACTION_ALLOW)
            putBoolean(KEY_REFUSED, action == ACTION_REFUSE)
        }

        /** Empty to be told the state and every change of it, or { "ask": true } to have the phone ask. */
        const val PACKET_TYPE_CONTROL_REQUEST = "kdeconnect.domo.control.request"

        /**
         * { "isAllowed", "isRefused", "canAsk", "shizuku": "ready", "denied", "stopped" or "missing" }, and
         * the "port" of a [ControlServer] when all is well.
         */
        const val PACKET_TYPE_CONTROL = "kdeconnect.domo.control"
    }
}
