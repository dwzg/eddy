package app.eddy

import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import app.eddy.ui.EddyApp
import app.eddy.ui.EddyTheme
import app.eddy.ui.VolumeKeys

class MainActivity : ComponentActivity() {
    private val vm: EddyViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { EddyTheme { EddyApp(vm) } }
    }

    private var volumeTaken = false

    /** Volume keys step the gear (or calibration) while a tuning screen asks for them. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val up = when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> true
            KeyEvent.KEYCODE_VOLUME_DOWN -> false
            else -> return super.onKeyDown(keyCode, event)
        }
        volumeTaken = VolumeKeys.handler?.invoke(up, event.repeatCount > 0) == true
        return volumeTaken || super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if ((keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) && volumeTaken) return true
        return super.onKeyUp(keyCode, event)
    }
}
