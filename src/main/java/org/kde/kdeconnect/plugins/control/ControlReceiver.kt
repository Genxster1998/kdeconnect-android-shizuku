/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.control

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import org.kde.kdeconnect.plugins.Plugin

/** The buttons in the notifications of [ControlPlugin]. */
class ControlReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val deviceId = intent.data?.schemeSpecificPart ?: return
        val name = "${deviceId}_${Plugin.getPluginKey(ControlPlugin::class.java)}_preferences"
        val action = intent.action ?: return
        // The plugin, if there is one, notices by itself.
        ControlPlugin.answer(context.getSharedPreferences(name, Context.MODE_PRIVATE), action)
        NotificationManagerCompat.from(context).cancel("question:$deviceId", ControlPlugin.NOTIFICATION_ID)
    }
}
