/*
 * SPDX-FileCopyrightText: 2026 Genxster1998
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.notifications

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import java.util.concurrent.ConcurrentHashMap

/**
 * What an app is for, by the links it opens and not by its name: there are far
 * too many apps for messages and mail to list. Domo on the Mac looks for login
 * codes only in notifications of apps that get some.
 */
enum class AppKind(val id: String) {
    /** Keeps one-time codes. */
    CODES("codes"),
    TEXTS("texts"),
    MAIL("mail"),
    /** Shows conversations, though it doesn't send text messages. */
    CHAT("chat"),
    OTHER("other");

    companion object {
        private class Answer(val kind: AppKind, val time: Long)

        private val known = ConcurrentHashMap<String, Answer>()

        /** An update of an app may open other links. */
        private const val LIFETIME = 60 * 60 * 1000L

        fun of(context: Context, packageName: String, isConversation: Boolean): AppKind {
            val now = SystemClock.elapsedRealtime()
            val kind = known[packageName]?.takeIf { now - it.time < LIFETIME }?.kind
                ?: find(context, packageName).also { known[packageName] = Answer(it, now) }
            return if (kind == OTHER && isConversation) CHAT else kind
        }

        internal fun find(context: Context, packageName: String): AppKind {
            fun opens(action: String, link: String): Boolean = try {
                val intent = Intent(action, Uri.parse(link)).setPackage(packageName)
                context.packageManager.queryIntentActivities(intent, 0).isNotEmpty()
            } catch (_: RuntimeException) {
                false
            }
            return when {
                opens(Intent.ACTION_VIEW, "otpauth://totp/a?secret=a") -> CODES
                opens(Intent.ACTION_SENDTO, "smsto:1") -> TEXTS
                opens(Intent.ACTION_SENDTO, "mailto:a@example.com") -> MAIL
                else -> OTHER
            }
        }
    }
}
