package io.github.zhan9san.kite

import android.app.Application
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import io.github.zhan9san.kite.ui.KiteApp
import io.github.zhan9san.kite.ui.KiteTheme

class KiteApplication : Application() {
    val updater by lazy { Updater(this) }
}

class MainActivity : ComponentActivity() {
    private val model: KiteViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) handle(intent)
        setContent {
            KiteTheme {
                KiteApp(model, onFinish = { finish() })
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onStart() {
        super.onStart()
        model.foreground(true)
    }

    override fun onStop() {
        super.onStop()
        model.foreground(false)
    }

    /**
     * A kite://pair link opened from outside the app, such as a camera app or
     * `adb shell am start`. Any web page or app can open one, so it waits for
     * the person to confirm it.
     */
    private fun handle(intent: Intent?) {
        val data = intent?.data ?: return
        if (data.scheme == "kite" && data.host == "pair") model.offerPair(data.toString())
    }
}
