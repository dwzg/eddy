package app.eddy.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update

/**
 * Stand mode (roadmap item 1): while a tuning or calibration screen is open, keep the
 * derailleur awake (0x63 01) and let it sleep again (0x63 00) when the last one closes. Not
 * needed in Racing, which keeps it awake anyway. If the link drops while it's held awake, the
 * next connect lets it sleep (the flag is kept in the store).
 */
class StandMode internal constructor(private val core: Core) {
    private var users = 0
    private var releaseJob: Job? = null
    @Volatile private var awakeSent = false
    @Volatile private var busy = false

    /** Whether Eddy currently holds the derailleur awake. */
    internal val holdsAwake: Boolean get() = awakeSent

    /** A tuning or calibration screen opened: keep the derailleur awake while it's open. */
    fun enter() {
        users++
        releaseJob?.cancel()
        releaseJob = null
        apply()
    }

    /** That screen closed. Let the derailleur sleep again, unless another one opens right away. */
    fun leave() {
        users = (users - 1).coerceAtLeast(0)
        if (users > 0) return
        releaseJob?.cancel()
        releaseJob = core.launch { s ->
            delay(RELEASE_DELAY_MS) // switching from Tune to calibration shouldn't flap 0x63
            release(s)
        }
    }

    /** Send 0x63 01 if a screen needs it and nothing else keeps the derailleur awake. */
    internal fun apply() {
        val st = core.now
        // Racing keeps it awake anyway; unknown mode: don't guess
        if (users == 0 || awakeSent || busy || st.racing != false || !st.canChange) return
        busy = true
        core.launch { s ->
            try {
                s.writer.setKeepAwake(true)
                awakeSent = true
                if (!s.demo) core.store.putBoolean(PREF_AWAKE_LEFT_ON, true)
                core.state.update { it.copy(stayingAwake = true) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                core.toast("Couldn't keep the derailleur awake: ${core.friendly(e)}")
            } finally {
                busy = false
            }
        }
    }

    internal suspend fun release(s: Session) {
        if (!awakeSent) return
        if (core.now.racing == true) {
            awakeSent = false
            return
        }
        try {
            s.writer.setKeepAwake(false)
            awakeSent = false
            core.store.remove(PREF_AWAKE_LEFT_ON)
            core.state.update { it.copy(stayingAwake = false) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // stays recorded in the store; the next connect cleans up
        }
    }

    /** If the last session ended while Eddy held the derailleur awake, let it sleep again now. */
    internal suspend fun cleanUpAfterUncleanExit(s: Session) {
        if (s.demo || !core.store.getBoolean(PREF_AWAKE_LEFT_ON)) return
        if (core.now.racing != false) return
        runCatching { s.writer.setKeepAwake(false) }.onSuccess { core.store.remove(PREF_AWAKE_LEFT_ON) }
    }

    /** A riding-mode write also set 0x63 (awake in Racing, sleep in Standard): nothing is held any more. */
    internal fun modeWritten() {
        awakeSent = false
        core.store.remove(PREF_AWAKE_LEFT_ON)
        core.state.update { it.copy(stayingAwake = false) }
    }

    /** The link is gone or new: whatever was sent before no longer counts. */
    internal fun forget() {
        awakeSent = false
    }

    internal companion object {
        const val PREF_AWAKE_LEFT_ON = "awakeLeftOn"
        const val RELEASE_DELAY_MS = 1_500L
    }
}
