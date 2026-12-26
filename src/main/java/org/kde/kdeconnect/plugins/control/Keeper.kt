/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.control

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Binder
import android.os.IBinder
import android.os.RemoteException
import android.util.Log
import org.kde.kdeconnect.BackgroundService
import org.kde.kdeconnect_tp.BuildConfig
import rikka.shizuku.Shizuku

/** Has [KeeperService] watch over this app whenever Shizuku is there. */
@SuppressLint("StaticFieldLeak") // The application's context lives as long as the app
internal object Keeper {
    private const val TAG = "Keeper"

    private lateinit var context: Context

    /** Lives as long as this process. */
    private val life = Binder()

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            try {
                IKeeperService.Stub.asInterface(binder)?.watch(life, context.packageName)
            } catch (e: RemoteException) {
                Log.w(TAG, "It's gone already", e)
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) = Unit
    }

    fun start(context: Context) {
        this.context = context.applicationContext
        Shizuku.addBinderReceivedListenerSticky(::bind)
        Shizuku.addRequestPermissionResultListener { _, _ -> bind() }
    }

    private fun bind() {
        try {
            if (Shizuku.isPreV11() || Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) return
            val args = Shizuku.UserServiceArgs(ComponentName(context, KeeperService::class.java))
                .daemon(true)
                .tag("keeper")
                .processNameSuffix("keeper")
                .version(BuildConfig.VERSION_CODE)
                .debuggable(BuildConfig.DEBUG)
            Shizuku.bindUserService(args, connection)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Couldn't start it", e)
        }
    }
}

/** Only for adb's user: others don't have the permission that the manifest asks for. */
class KeeperReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        try {
            BackgroundService.Start(context)
        } catch (e: IllegalStateException) { // Android says that it may not start from the background
            Log.w("KeeperReceiver", "Couldn't start again", e)
        }
    }
}
