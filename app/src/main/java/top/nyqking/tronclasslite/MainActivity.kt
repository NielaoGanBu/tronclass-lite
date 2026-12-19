package top.nyqking.tronclasslite

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import top.nyqking.kb.ScheduleNavigation
import top.nyqking.kb.ShareCodec
import top.nyqking.tronclasslite.data.Store
import top.nyqking.tronclasslite.ui.LiteTab
import top.nyqking.tronclasslite.ui.TronClassLiteRoot

class MainActivity : ComponentActivity() {
    companion object {
        const val OPEN_ROLLCALL = "top.nyqking.tronclasslite.OPEN_ROLLCALL"
    }

    private var rollcallRequest by mutableIntStateOf(0)
    private var requestedPage by mutableStateOf<LiteTab?>(null)
    private var sharedSchedule by mutableStateOf<String?>(null)

    private fun route(request: Intent) {
        // 只识别本机导航动作和白名单内的课表分享，不接收外部传来的账号或地址。
        when (request.action) {
            OPEN_ROLLCALL -> rollcallRequest++
            ScheduleNavigation.TODAY -> requestedPage = LiteTab.Today
            ScheduleNavigation.WEEK -> requestedPage = LiteTab.Schedule
            Intent.ACTION_VIEW -> {
                sharedSchedule = ShareCodec.payloadOf(request.data)
                if (sharedSchedule == null) {
                    android.widget.Toast.makeText(this, "课表分享链接无效或不完整", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        route(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) route(intent)
        enableEdgeToEdge()
        val store = Store(applicationContext)

        setContent {
            TronClassLiteRoot(
                store = store,
                rollcallRequest = rollcallRequest,
                requestedPage = requestedPage,
                onPageHandled = { requestedPage = null },
                sharedSchedule = sharedSchedule,
                onShareHandled = { sharedSchedule = null },
            )
        }
    }
}
