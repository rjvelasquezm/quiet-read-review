package com.chmouel.liseur.tts

import com.chmouel.liseur.readaloud.ModeSpeeds
import com.chmouel.liseur.readaloud.NarrationMode

internal data class PendingModeSpeed(val token: Long, val value: Float)

internal fun effectiveSpeeds(saved: ModeSpeeds, pending: Map<NarrationMode, PendingModeSpeed>): ModeSpeeds =
    pending.entries.fold(saved) { profile, (mode, edit) -> profile.with(mode, edit.value) }

internal fun acknowledgeSpeed(
    pending: Map<NarrationMode, PendingModeSpeed>, mode: NarrationMode,
    request: PendingModeSpeed, saved: ModeSpeeds,
): Map<NarrationMode, PendingModeSpeed> =
    if (pending[mode]?.token == request.token && saved[mode] == request.value) pending - mode else pending

/** Requested and last accepted transport rate, never an assumed silent fallback. */
data class AppliedRate(val requested: Float = 1f, val effective: Float = 1f, val rejected: Boolean = false)

/** One instance per real track. An unsupported unchanged request is not
 * retried on each nonblocking PCM write. User can retry by selecting another
 * rate first; another actual track starts with its own defaults. */
internal class TrackRateState {
    var value = AppliedRate()
        private set

    fun request(newRate: Float, apply: (Float) -> Unit): AppliedRate {
        val wanted = ReadAloudSpeed.of(newRate)
        if (wanted == value.requested) return value
        if (wanted == value.effective) {
            value = AppliedRate(wanted, wanted)
            return value
        }
        value = try {
            apply(wanted)
            AppliedRate(wanted, wanted)
        } catch (_: IllegalArgumentException) {
            AppliedRate(wanted, value.effective, rejected = true)
        } catch (_: IllegalStateException) {
            AppliedRate(wanted, value.effective, rejected = true)
        }
        return value
    }
}
