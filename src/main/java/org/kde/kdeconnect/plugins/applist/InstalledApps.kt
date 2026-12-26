/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.applist

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.DisplayMetrics
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.graphics.createBitmap
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

/** The apps that the home screen has, with their names and icons. */
internal class InstalledApps(private val context: Context) {

    /** [updated] changes with every version, so an icon only has to be sent again with it. */
    data class App(val component: String, val name: String, val updated: Long)

    private val packages: PackageManager
        get() = context.packageManager

    fun list(): List<App> = entries(null).map { entry ->
        val app = entry.activityInfo
        val updated = try {
            packages.getPackageInfo(app.packageName, 0).lastUpdateTime
        } catch (_: PackageManager.NameNotFoundException) {
            0
        }
        App(component(app), app.loadLabel(packages).toString(), updated)
    }

    /**
     * Three things for each of these [components]: the component itself, the name, and the icon as a PNG.
     * Each comes after its length in four bytes, which is 0 for an icon that can't be drawn.
     */
    fun icons(components: Collection<String>): ByteArray {
        val wanted = components.toSet()
        val data = ByteArrayOutputStream()
        val answer = DataOutputStream(data)
        for (name in wanted.map { it.substringBefore('/') }.toSet()) {
            for (entry in entries(name)) {
                val app = entry.activityInfo
                if (component(app) !in wanted) continue
                for (part in arrayOf(component(app).toByteArray(), app.loadLabel(packages).toString().toByteArray(), icon(app))) {
                    answer.writeInt(part.size)
                    answer.write(part)
                }
            }
        }
        return data.toByteArray()
    }

    private fun component(app: ActivityInfo) = "${app.packageName}/${app.name}"

    private fun entries(packageName: String?): List<ResolveInfo> {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(packageName)
        return packages.queryIntentActivities(home, 0)
    }

    /** One that can't be drawn is no reason to do without the others. */
    private fun icon(app: ActivityInfo): ByteArray = try {
        val icon = load(app)
        val picture = (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) square(icon) else null)
            ?: createBitmap(SIZE, SIZE).also {
                icon.setBounds(0, 0, SIZE, SIZE)
                icon.draw(Canvas(it))
            }
        val file = ByteArrayOutputStream()
        picture.compress(Bitmap.CompressFormat.PNG, 100, file)
        picture.recycle()
        file.toByteArray()
    } catch (e: Exception) {
        Log.w("InstalledApps", "Couldn't draw the icon of ${app.packageName}", e)
        ByteArray(0)
    }

    /** As sharp as the app has it, or the one that Android shows without any. */
    private fun load(app: ActivityInfo): Drawable {
        try {
            packages.getResourcesForApplication(app.applicationInfo)
                .getDrawableForDensity(app.iconResource, DisplayMetrics.DENSITY_XXXHIGH, null)?.let { return it }
        } catch (_: Exception) {
            // Android tries as well.
        }
        return app.loadUnbadgedIcon(packages)
    }

    /**
     * Since Android 8, an icon has two layers without a shape, which every launcher cuts out as it likes.
     * Here it stays a full square, for the computer to cut. Null for an icon that has a shape of its own.
     */
    @RequiresApi(Build.VERSION_CODES.O)
    private fun square(icon: Drawable): Bitmap? {
        if (icon !is AdaptiveIconDrawable) return null
        val picture = createBitmap(SIZE, SIZE)
        val canvas = Canvas(picture)
        // The layers reach further than what is ever seen of them, by a quarter on each side.
        val more = SIZE / 4
        for (layer in arrayOf(icon.background, icon.foreground)) {
            layer ?: continue
            layer.setBounds(-more, -more, SIZE + more, SIZE + more)
            layer.draw(canvas)
        }
        val pixels = IntArray(SIZE * SIZE)
        picture.getPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE)
        // If something shines through, it isn't a square.
        if (pixels.any { it ushr 24 != 255 }) return null
        picture.setHasAlpha(false)
        return picture
    }

    private companion object {
        /** What an icon measures on the sharpest screens. */
        const val SIZE = 192
    }
}
