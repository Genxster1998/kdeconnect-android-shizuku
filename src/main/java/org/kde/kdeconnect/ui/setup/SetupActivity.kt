/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.ui.setup

import android.content.ActivityNotFoundException
import android.content.Context
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceFragmentCompat
import org.kde.kdeconnect.KdeConnect
import org.kde.kdeconnect.base.BaseActivity
import org.kde.kdeconnect.helpers.ThreadHelper
import org.kde.kdeconnect.plugins.control.ControlHelper
import org.kde.kdeconnect_tp.R
import org.kde.kdeconnect_tp.databinding.ActivityPluginSettingsBinding
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuProvider
import java.io.IOException

/** Everything that this app needs to be allowed, in one place. Shizuku can do most of it at once. */
class SetupActivity : BaseActivity<ActivityPluginSettingsBinding>() {

    override val binding by lazy { ActivityPluginSettingsBinding.inflate(layoutInflater) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setSupportActionBar(binding.toolbarLayout.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        if (supportFragmentManager.findFragmentById(R.id.fragmentPlaceHolder) == null) {
            supportFragmentManager.beginTransaction().add(R.id.fragmentPlaceHolder, SetupFragment()).commit()
        }
    }

    override fun onSupportNavigateUp(): Boolean {
        onBackPressedDispatcher.onBackPressed()
        return true
    }
}

class SetupFragment : PreferenceFragmentCompat() {

    private lateinit var shizuku: Preference
    private val rows = mutableMapOf<SetupItem, Preference>()
    private var isBusy = false

    private val shizukuCame = Shizuku.OnBinderReceivedListener { update() }
    private val shizukuWent = Shizuku.OnBinderDeadListener { update() }
    private val shizukuAnswered = Shizuku.OnRequestPermissionResultListener { _, _ -> update() }

    private val asking = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { answers ->
        // Without a dialog, Android has been told not to ask again.
        if (answers.isNotEmpty() && answers.values.none { it }) lastAsked?.let(::openPage)
        lastAsked = null
        KdeConnect.getInstance().reloadAllDevicePlugins()
        update()
    }
    private var lastAsked: SetupItem? = null

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        val context = preferenceManager.context
        val screen = preferenceManager.createPreferenceScreen(context)
        shizuku = row(context) { useShizuku() }
        screen.addPreference(shizuku)
        val list = PreferenceCategory(context).apply { setTitle(R.string.setup_list) }
        screen.addPreference(list)
        for (item in SetupItem.all()) {
            rows[item] = row(context) { byHand(item) }.apply { setTitle(item.title) }.also(list::addPreference)
        }
        preferenceScreen = screen
    }

    private fun row(context: Context, onClick: () -> Unit) = Preference(context).apply {
        isPersistent = false
        onPreferenceClickListener = Preference.OnPreferenceClickListener {
            onClick()
            true
        }
    }

    override fun onResume() {
        super.onResume()
        Shizuku.addBinderReceivedListener(shizukuCame)
        Shizuku.addBinderDeadListener(shizukuWent)
        Shizuku.addRequestPermissionResultListener(shizukuAnswered)
        update()
    }

    override fun onPause() {
        Shizuku.removeBinderReceivedListener(shizukuCame)
        Shizuku.removeBinderDeadListener(shizukuWent)
        Shizuku.removeRequestPermissionResultListener(shizukuAnswered)
        super.onPause()
    }

    private fun missing(context: Context) = SetupItem.all().filter { !it.isDone(context) }

    private fun update() {
        val context = context ?: return
        val state = ControlHelper.instance(context).state
        val missing = missing(context)
        shizuku.isEnabled = !isBusy
        shizuku.setTitle(
            when (state) {
                ControlHelper.State.READY -> if (missing.isEmpty()) R.string.setup_all_done else R.string.setup_allow_all
                ControlHelper.State.DENIED -> R.string.setup_shizuku_denied
                ControlHelper.State.STOPPED -> R.string.setup_shizuku_stopped
                ControlHelper.State.MISSING -> R.string.setup_shizuku_missing
            }
        )
        shizuku.setSummary(if (state == ControlHelper.State.READY) R.string.setup_shizuku_ready else R.string.setup_shizuku_reason)
        for ((item, row) in rows) {
            val isDone = item !in missing
            row.summary = if (isDone) getString(R.string.setup_done) else getString(item.reason)
            row.isEnabled = !isDone && !isBusy
        }
    }

    private fun useShizuku() {
        val context = requireContext()
        when (ControlHelper.instance(context).state) {
            ControlHelper.State.READY -> allowAll(context.applicationContext)
            ControlHelper.State.DENIED -> try {
                Shizuku.requestPermission(0)
            } catch (e: RuntimeException) {
                Log.w(TAG, "Couldn't ask for Shizuku's permission", e)
            }
            ControlHelper.State.STOPPED ->
                context.packageManager.getLaunchIntentForPackage(ShizukuProvider.MANAGER_APPLICATION_ID)?.let(::startActivity)
            ControlHelper.State.MISSING -> Toast.makeText(context, R.string.setup_shizuku_reason, Toast.LENGTH_LONG).show()
        }
    }

    private fun allowAll(context: Context) {
        isBusy = true
        update()
        ThreadHelper.runOnNewThread {
            for (command in missing(context).flatMap { it.commands(context) }) {
                try {
                    val status = ControlHelper.instance(context).run(command)
                    // One that can't be had this way is still there to be done by hand.
                    if (status != 0) Log.w(TAG, "$command ended with $status")
                } catch (e: IOException) {
                    Log.w(TAG, command, e)
                }
            }
            KdeConnect.getInstance().reloadAllDevicePlugins()
            activity?.runOnUiThread {
                isBusy = false
                update()
            }
        }
    }

    private fun byHand(item: SetupItem) {
        val context = requireContext()
        val permissions = item.missing(context)
        if (permissions.isNotEmpty()) {
            lastAsked = item
            asking.launch(permissions.toTypedArray())
        } else {
            openPage(item)
        }
    }

    private fun openPage(item: SetupItem) {
        val page = item.page(requireContext())
        if (page == null) {
            Toast.makeText(requireContext(), R.string.setup_only_shizuku, Toast.LENGTH_LONG).show()
            return
        }
        try {
            startActivity(page)
        } catch (e: ActivityNotFoundException) {
            Log.w(TAG, "This phone has no page for $item", e)
        }
    }

    companion object {
        private const val TAG = "SetupActivity"
    }
}
