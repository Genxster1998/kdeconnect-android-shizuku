/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect

import android.app.Application
import android.content.ContextWrapper
import android.content.res.Resources

/** Unit tests don't come with the app's own resources. This one has something to say for each text. */
internal class WithTexts(app: Application) : ContextWrapper(app) {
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
