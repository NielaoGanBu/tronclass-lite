package top.nyqking.tronclasslite

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import top.nyqking.tronclasslite.data.Store
import top.nyqking.tronclasslite.ui.TronClassLiteRoot

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val store = Store(applicationContext)

        setContent {
            TronClassLiteRoot(store)
        }
    }
}
