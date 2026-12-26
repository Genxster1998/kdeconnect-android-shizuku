/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.control

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import android.util.Log
import org.kde.kdeconnect_tp.BuildConfig
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuProvider
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** The app's side of [ControlService], one for all computers. */
internal class ControlHelper private constructor(private val context: Context) {

    enum class State(val word: String) { READY("ready"), DENIED("denied"), STOPPED("stopped"), MISSING("missing") }

    private var service: CompletableFuture<IControlService>? = null

    private val args = rikka.shizuku.Shizuku.UserServiceArgs(ComponentName(context, ControlService::class.java))
        .daemon(false)
        .tag("control")
        .processNameSuffix("control")
        .version(BuildConfig.VERSION_CODE)
        .debuggable(BuildConfig.DEBUG)

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val found = IControlService.Stub.asInterface(binder)
            synchronized(this@ControlHelper) {
                if (found != null) service?.complete(found)
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) = forget()
    }

    @Synchronized
    private fun forget() {
        service?.completeExceptionally(IOException("Shizuku's helper ended"))
        service = null
    }

    @Synchronized
    private fun bind(): CompletableFuture<IControlService> {
        service?.let { known ->
            if (!known.isDone || !known.isCompletedExceptionally && known.get().asBinder().pingBinder()) return known
        }
        val coming = CompletableFuture<IControlService>()
        service = coming
        try {
            Shizuku.bindUserService(args, connection)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Couldn't start Shizuku's helper", e)
            coming.completeExceptionally(IOException("Shizuku didn't start its helper"))
        }
        return coming
    }

    /** Takes a moment the first time, and throws if it doesn't start. */
    fun service(): IControlService = bind().get(PATIENCE_SECONDS, TimeUnit.SECONDS)

    /** What comes from one of [AdbServices], and what goes to it. Takes a moment the first time. */
    fun open(name: String): Pair<InputStream, OutputStream> {
        val pipes = try {
            bind().get(PATIENCE_SECONDS, TimeUnit.SECONDS).open(name)
        } catch (e: IllegalStateException) {
            throw IOException(e.message)
        } catch (e: ExecutionException) {
            throw IOException(e.cause?.message)
        } catch (_: TimeoutException) {
            forget()
            throw IOException("Shizuku's helper didn't start")
        } catch (_: RemoteException) {
            forget()
            throw IOException("Shizuku's helper ended")
        }
        return ParcelFileDescriptor.AutoCloseInputStream(pipes[0]) to ParcelFileDescriptor.AutoCloseOutputStream(pipes[1])
    }

    /** Runs a command with adb's rights, and returns how it ended. What it says goes to the log. */
    fun run(command: String): Int {
        val (output, input) = open(AdbServices.SHELL + command)
        return input.use { DataInputStream(output).use(::follow) }
    }

    private fun follow(from: DataInputStream): Int {
        val header = ByteArray(ShellPackets.HEADER)
        while (true) {
            from.readFully(header)
            val data = ByteArray(ByteBuffer.wrap(header, 1, 4).order(ByteOrder.LITTLE_ENDIAN).int).also(from::readFully)
            if (header[0].toInt() == ShellPackets.EXIT) return data[0].toInt() and 0xFF
            Log.i(TAG, String(data).trim())
        }
    }

    val state: State
        get() = try {
            when {
                !Shizuku.pingBinder() -> if (isInstalled) State.STOPPED else State.MISSING
                Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED -> State.DENIED
                else -> State.READY
            }
        } catch (_: RuntimeException) {
            State.STOPPED
        }

    private val isInstalled: Boolean
        get() = context.packageManager.getLaunchIntentForPackage(ShizukuProvider.MANAGER_APPLICATION_ID) != null

    companion object {
        private const val TAG = "ControlHelper"
        private const val PATIENCE_SECONDS = 10L

        @SuppressLint("StaticFieldLeak") // The application's context lives as long as the app
        private var instance: ControlHelper? = null

        @Synchronized
        fun instance(context: Context): ControlHelper =
            instance ?: ControlHelper(context.applicationContext).also { instance = it }
    }
}
