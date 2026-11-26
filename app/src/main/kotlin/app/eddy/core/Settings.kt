package app.eddy.core

import app.eddy.protocol.ButtonMap
import kotlinx.coroutines.flow.update

/** Button mapping (0x9C) and riding mode (0x93 + 0x63), each with Undo. */
class Settings internal constructor(private val core: Core, private val stand: StandMode) {

    fun applyButtons(map: ButtonMap, undoable: Boolean = true) {
        val previous = core.now.buttons
        core.launch { s ->
            core.runWrite("Saving buttons…") {
                val echoed = s.writer.setButtons(map)
                core.state.update { it.copy(buttons = echoed) }
                if (undoable && previous != null && previous != echoed) {
                    core.toast("Buttons updated", "Undo") { applyButtons(previous, undoable = false) }
                } else {
                    core.toast("Buttons updated")
                }
            }
        }
    }

    fun setRacing(racing: Boolean, undoable: Boolean = true) {
        val previous = core.now.racing
        core.launch { s ->
            core.runWrite(if (racing) "Switching to Racing…" else "Switching to Standard…") {
                s.writer.setMode(racing, core.now.batteryPercent)
                stand.modeWritten()
                core.state.update { it.copy(racing = racing) }
                stand.apply()
                val text = if (racing) "Racing mode on" else "Standard mode on"
                if (undoable && previous != null && previous != racing) core.toast(text, "Undo") { setRacing(previous, undoable = false) }
                else core.toast(text)
            }
        }
    }
}
