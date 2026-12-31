package org.kde.kdeconnect.ui.compose

import android.app.Application
import android.content.ComponentName
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Surface
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.kde.kdeconnect.PairingHandler
import org.kde.kdeconnect.codepairing.ScanCodeScreen
import org.kde.kdeconnect.codepairing.ScanState
import org.kde.kdeconnect.plugins.Plugin
import org.kde.kdeconnect.ui.compose.model.device.DeviceUiModel
import org.kde.kdeconnect.ui.compose.screen.device.DevicePairingScreen
import org.kde.kdeconnect.ui.compose.screen.device.PluginsScreen
import org.kde.kdeconnect.ui.compose.screen.pairing.PairingScreen
import org.kde.kdeconnect.ui.compose.screen.pairing.PairingUiState
import org.kde.kdeconnect_tp.R
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration

/** Draws the screens with made-up devices, when DOMO_SCREENS names a folder for the pictures. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
// Not the whole app, which would start its services.
@Config(application = Application::class, sdk = [34], qualifiers = "w411dp-h800dp-xhdpi")
class ScreensTest {
    private fun draw(name: String, content: @Composable () -> Unit) {
        val folder = System.getenv("DOMO_SCREENS")
        assumeTrue(folder != null)
        for (isDark in listOf(true, false)) {
            RuntimeEnvironment.setQualifiers(if (isDark) "+night" else "+notnight")
            val app = ApplicationProvider.getApplicationContext<Application>()
            shadowOf(app.packageManager).addOrUpdateActivity(ActivityInfo().apply {
                this.name = ComponentActivity::class.java.name
                packageName = app.packageName
                theme = R.style.KdeConnectTheme
            })
            val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
            val activity = controller.get()
            activity.setContent { KdeTheme(LocalContext.current) { Surface { content() } } }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(700))
            val view = activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            val colors = (0 until bitmap.height step 7).flatMap { y -> (0 until bitmap.width step 7).map { x -> bitmap.getPixel(x, y) } }.toSet()
            assertTrue("$name is empty", colors.size > 5)
            File(folder!!).mkdirs()
            File(folder, "$name-${if (isDark) "dark" else "light"}.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            controller.pause().stop().destroy()
        }
    }

    private val files = Plugin.PluginUiButton("Send files", R.drawable.share_plugin_action_24dp) {}
    private val clipboard = Plugin.PluginUiButton("Send clipboard", R.drawable.ic_baseline_content_paste_24) {}

    private fun device(id: String, name: String, icon: Int, isReachable: Boolean, isPaired: Boolean, battery: Int? = null) =
        DeviceUiModel(id, icon, name, 0, isReachable, isPaired, battery, false, if (isReachable && isPaired) listOf(files, clipboard) else emptyList())

    private fun state(connected: List<DeviceUiModel>, available: List<DeviceUiModel>, remembered: List<DeviceUiModel>) =
        PairingUiState(
            isWifiAvailable = true, hasNotificationsPermission = true, hasLocalNetworkPermission = true, isTrustedNetwork = true,
            hasDuplicateNames = false, connected = connected, available = available, remembered = remembered
        )

    @Test
    fun devices() = draw("devices") {
        PairingScreen(
            uiState = state(
                connected = listOf(device("a", "Robin's MacBook Air", R.drawable.ic_device_laptop_32dp, true, true, 82)),
                available = listOf(device("bc", "Desk Computer", R.drawable.ic_device_desktop_32dp, true, false)),
                remembered = listOf(device("cde", "Old Tablet with Quite a Long Name for a Tablet", R.drawable.ic_device_tablet_32dp, false, true))
            ),
            onClick = {}
        )
    }

    @Test
    fun scanning() {
        for ((name, state) in mapOf("looking" to ScanState.Looking(), "pairing" to ScanState.Pairing, "refused" to ScanState.Failed(R.string.scan_code_refused), "not-allowed" to ScanState.NotAllowed)) {
            draw("scan-$name") { ScanCodeScreen(state = state, onNavigateUp = {}, onAllow = {}, onAgain = {}, camera = { Box(it.background(Color.DarkGray)) }) }
        }
    }

    @Test
    fun nobodyThere() = draw("searching") { PairingScreen(uiState = state(emptyList(), emptyList(), emptyList()), onClick = {}) }

    @Test
    fun oneDevice() = draw("device") {
        PluginsScreen(
            pluginsWithButtons = listOf(
                files, clipboard, Plugin.PluginUiButton("Multimedia control", R.drawable.mpris_plugin_action_24dp) {},
                Plugin.PluginUiButton("Mouse and keyboard input", R.drawable.touchpad_plugin_action_24dp) {},
                Plugin.PluginUiButton("Run Command", R.drawable.run_command_plugin_icon_24dp) {}
            ),
            pluginsNeedPermissions = emptyList(), pluginsNeedOptionalPermissions = emptyList(),
            onButtonClick = {}, actionNeedPermissions = {}, actionNeedOptionalPermissions = {}
        )
    }

    @Test
    fun pairing() = draw("pairing") {
        DevicePairingScreen(
            pairStatus = PairingHandler.PairState.RequestedByPeer, verificationKey = "54DC916E",
            onRequestPairing = {}, onAcceptPairing = {}, onRejectPairing = {}
        )
    }
}
