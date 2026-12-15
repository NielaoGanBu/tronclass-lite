package top.nyqking.tronclasslite

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import top.nyqking.tronclasslite.data.Store
import top.nyqking.tronclasslite.ui.TronClassLiteRoot

class MainActivity : ComponentActivity() {
    companion object {
        const val OPEN_ROLLCALL = "top.nyqking.tronclasslite.OPEN_ROLLCALL"
    }

    private var rollcallRequest by mutableIntStateOf(0)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == OPEN_ROLLCALL) rollcallRequest++
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null && intent.action == OPEN_ROLLCALL) rollcallRequest++
        enableEdgeToEdge()
        val store = Store(applicationContext)

        setContent {
            TronClassLiteRoot(store, rollcallRequest)
        }
    }
}
