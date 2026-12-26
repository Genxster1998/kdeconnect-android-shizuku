/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.control

import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * Shizuku runs this in a process of its own, which outlives the app. Some phones end apps to save
 * power, whatever their owner has allowed, and don't start them again.
 */
class KeeperService : IKeeperService.Stub() {

    private val worker = Executors.newSingleThreadScheduledExecutor()
    private val revivals = Revivals()

    /** Nothing is heard of its end once this is cleaned up. */
    @Volatile
    private var watched: IBinder? = null

    override fun watch(app: IBinder, packageName: String) {
        watched = app
        app.linkToDeath({ worker.schedule({ revive(packageName) }, PATIENCE_SECONDS, TimeUnit.SECONDS) }, 0)
    }

    private fun revive(packageName: String) {
        if (!revivals.mayHappen(SystemClock.elapsedRealtime())) return
        val status = ProcessBuilder("/system/bin/sh", "-c", command(packageName)).redirectErrorStream(true).start()
            .apply { inputStream.use { it.readBytes() } }.waitFor()
        Log.i("KeeperService", "The app was gone: $status")
    }

    override fun destroy() {
        exitProcess(0)
    }

    companion object {
        /** Android itself may start it again, or its owner. */
        private const val PATIENCE_SECONDS = 6L

        /**
         * Not if it's back already, and not if its owner stopped it in the settings. For a moment, the app
         * may start its service from the background.
         */
        fun command(packageName: String) = """
            pidof $packageName >/dev/null && exit 1
            dumpsys package $packageName | grep ' User 0:' | grep -q ' stopped=true' && exit 2
            cmd deviceidle tempwhitelist -d 20000 $packageName
            am broadcast -n $packageName/${KeeperReceiver::class.java.name}
        """.trimIndent()
    }
}

/** Not over and over, if the app can't run at all. */
internal class Revivals {
    private val times = ArrayDeque<Long>()

    fun mayHappen(now: Long): Boolean {
        while (times.isNotEmpty() && now - times.first() > SPAN_MILLIS) times.removeFirst()
        if (times.size >= MOST) return false
        times.addLast(now)
        return true
    }

    companion object {
        const val MOST = 6
        const val SPAN_MILLIS = 3_600_000L
    }
}
