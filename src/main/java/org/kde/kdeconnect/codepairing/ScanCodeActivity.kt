/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.codepairing

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.TextureView
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.kde.kdeconnect.ui.compose.KdeTheme
import org.kde.kdeconnect.ui.compose.KdeTopAppBar
import org.kde.kdeconnect_tp.R

/** Reads the code that Domo for macOS shows, and pairs. Its result is the id of the paired device. */
class ScanCodeActivity : AppCompatActivity() {
    private val viewModel by viewModels<ScanCodeViewModel>()

    private val asking = registerForActivityResult(ActivityResultContracts.RequestPermission()) { isAllowed ->
        viewModel.cameraIsAllowed(isAllowed)
        if (!isAllowed) mayAsk = shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)
    }
    /** Android shows no dialog anymore once it was refused twice. */
    private var mayAsk = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null && !isAllowed()) asking.launch(Manifest.permission.CAMERA)
        setContent {
            KdeTheme(this) {
                val state by viewModel.state.collectAsStateWithLifecycle()
                LaunchedEffect(state) {
                    (state as? ScanState.Paired)?.let {
                        setResult(Activity.RESULT_OK, Intent().putExtra(EXTRA_DEVICE_ID, it.deviceId))
                        finish()
                    }
                }
                ScanCodeScreen(
                    state = state,
                    onNavigateUp = { onBackPressedDispatcher.onBackPressed() },
                    onAllow = ::allow,
                    onAgain = viewModel::again,
                    camera = { modifier -> Camera(viewModel::found, viewModel::cameraFailed, modifier) }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // It may have been allowed in the settings.
        if (isAllowed()) viewModel.cameraIsAllowed(true)
    }

    private fun isAllowed() = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun allow() {
        if (mayAsk) {
            asking.launch(Manifest.permission.CAMERA)
        } else {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        }
    }

    object Contract : ActivityResultContract<Unit, String?>() {
        override fun createIntent(context: Context, input: Unit) = Intent(context, ScanCodeActivity::class.java)

        override fun parseResult(resultCode: Int, intent: Intent?): String? =
            intent?.takeIf { resultCode == Activity.RESULT_OK }?.getStringExtra(EXTRA_DEVICE_ID)
    }

    private companion object {
        const val EXTRA_DEVICE_ID = "deviceId"
    }
}

sealed interface ScanState {
    /** What it sees may be a code of something else. */
    data class Looking(val sawOther: Boolean = false) : ScanState
    data object Pairing : ScanState
    data class Failed(val message: Int) : ScanState
    data object NotAllowed : ScanState
    data class Paired(val deviceId: String) : ScanState
}

class ScanCodeViewModel(application: Application) : AndroidViewModel(application) {
    private val _state = MutableStateFlow<ScanState>(ScanState.NotAllowed)
    val state: StateFlow<ScanState> = _state.asStateFlow()

    fun cameraIsAllowed(isAllowed: Boolean) {
        if (!isAllowed) _state.value = ScanState.NotAllowed else if (_state.value == ScanState.NotAllowed) again()
    }

    fun cameraFailed() {
        _state.value = ScanState.Failed(R.string.scan_code_no_camera)
    }

    fun again() {
        _state.value = ScanState.Looking()
    }

    fun found(text: String) {
        if (_state.value !is ScanState.Looking) return
        val offer = PairingOffer.parse(text)
        if (offer == null) {
            _state.value = ScanState.Looking(sawOther = true)
            return
        }
        _state.value = ScanState.Pairing
        viewModelScope.launch {
            _state.value = when (CodePairing.pair(getApplication(), offer)) {
                CodePairing.Outcome.PAIRED -> ScanState.Paired(offer.deviceId)
                CodePairing.Outcome.UNREACHABLE -> ScanState.Failed(R.string.scan_code_unreachable)
                CodePairing.Outcome.WRONG_KEY -> ScanState.Failed(R.string.scan_code_wrong_key)
                CodePairing.Outcome.REFUSED -> ScanState.Failed(R.string.scan_code_refused)
            }
        }
    }
}

@Composable
fun ScanCodeScreen(
    state: ScanState,
    onNavigateUp: () -> Unit,
    onAllow: () -> Unit,
    onAgain: () -> Unit,
    camera: @Composable (Modifier) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Scaffold(
        topBar = {
            KdeTopAppBar(
                title = stringResource(R.string.scan_code),
                navIconDescription = stringResource(androidx.appcompat.R.string.abc_action_bar_up_description),
                navIconOnClick = onNavigateUp
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(colors.surfaceContainer)
            ) {
                if (state is ScanState.Looking) camera(Modifier.fillMaxSize())
                if (state is ScanState.Pairing) CircularProgressIndicator()
            }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
                // Keeps its place, so that the camera's picture doesn't jump.
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 128.dp)
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Text(
                    text = stringResource(
                        when (state) {
                            is ScanState.Looking -> if (state.sawOther) R.string.scan_code_other else R.string.scan_code_hint
                            is ScanState.Failed -> state.message
                            ScanState.NotAllowed -> R.string.scan_code_not_allowed
                            else -> R.string.scan_code_pairing
                        }
                    ),
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (state is ScanState.Failed) colors.error else colors.onSurface,
                    textAlign = TextAlign.Center
                )
                when (state) {
                    ScanState.NotAllowed -> FilledTonalButton(onClick = onAllow) { Text(stringResource(R.string.scan_code_allow)) }
                    is ScanState.Failed -> FilledTonalButton(onClick = onAgain) { Text(stringResource(R.string.scan_code_again)) }
                    else -> {}
                }
            }
        }
    }
}

/** Off while the screen isn't in front. */
@Composable
private fun Camera(onCode: (String) -> Unit, onFailure: () -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val view = remember { TextureView(context) }
    AndroidView(factory = { view }, modifier = modifier)
    DisposableEffect(owner) {
        val camera = CodeCamera(context, view, onCode, onFailure)
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> camera.start()
                Lifecycle.Event.ON_PAUSE -> camera.stop()
                else -> {}
            }
        }
        // Tells of a resume that has already been, too.
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            camera.stop()
        }
    }
}
