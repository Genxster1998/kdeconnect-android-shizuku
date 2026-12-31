/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.codepairing

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.kde.kdeconnect.BackgroundService
import org.kde.kdeconnect.Device
import org.kde.kdeconnect.KdeConnect
import org.kde.kdeconnect.PairingHandler
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** Pairs with the Mac whose code was scanned. */
object CodePairing {
    enum class Outcome { PAIRED, UNREACHABLE, WRONG_KEY, REFUSED }

    suspend fun pair(context: Context, offer: PairingOffer): Outcome = withContext(Dispatchers.IO) {
        val device = connected(offer) ?: run {
            val service = service(context) ?: return@withContext Outcome.UNREACHABLE
            service.connectTo(offer)
            // Its link becomes a device a moment later.
            withTimeoutOrNull(3.seconds) {
                while (connected(offer) == null) delay(100.milliseconds)
                connected(offer)
            }
        } ?: return@withContext Outcome.UNREACHABLE

        if (!offer.isFrom(device.certificate)) {
            Log.w(TAG, "What answered has another key than the code says")
            return@withContext Outcome.WRONG_KEY
        }
        val isPaired = CompletableDeferred<Boolean>()
        val callback = object : PairingHandler.PairingCallback {
            override fun incomingPairRequest() {}

            override fun pairingFailed(error: String) {
                isPaired.complete(false)
            }

            override fun pairingSuccessful() {
                isPaired.complete(true)
            }

            override fun unpaired(device: Device) {
                isPaired.complete(false)
            }
        }
        device.addPairingCallback(callback)
        try {
            device.requestPairing(offer)
            // The request itself ends after 30 seconds.
            if (withTimeoutOrNull(35.seconds) { isPaired.await() } == true) Outcome.PAIRED else Outcome.REFUSED
        } finally {
            device.removePairingCallback(callback)
        }
    }

    private fun connected(offer: PairingOffer) = KdeConnect.getInstance().getDevice(offer.deviceId)?.takeIf(Device::isReachable)

    private suspend fun service(context: Context): BackgroundService? {
        BackgroundService.instance?.let { return it }
        BackgroundService.Start(context)
        return withTimeoutOrNull(5.seconds) {
            while (BackgroundService.instance == null) delay(100.milliseconds)
            BackgroundService.instance
        }
    }

    private const val TAG = "CodePairing"
}
