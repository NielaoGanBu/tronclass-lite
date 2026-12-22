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
import top.nyqking.tronclasslite.data.NoticeDelivery
import top.nyqking.tronclasslite.data.Store
import top.nyqking.tronclasslite.ui.LiteTab
import top.nyqking.tronclasslite.ui.TronClassLiteRoot

/** 对外动作绑定语义目标，分页顺序与底栏数量改变时保持兼容。 */
internal fun campusAction(action: String?): LiteTab? = when (action) {
    MainActivity.OPEN_ROLLCALL -> LiteTab.Rollcall
    ScheduleNavigation.TODAY -> LiteTab.Today
    ScheduleNavigation.WEEK -> LiteTab.Schedule
    ScheduleNavigation.SELECTION -> LiteTab.Tools
    else -> null
}

class MainActivity : ComponentActivity() {
    companion object {
        const val OPEN_ROLLCALL = "top.nyqking.tronclasslite.OPEN_ROLLCALL"
    }

    private var rollcallRequest by mutableIntStateOf(0)
    private var rollcallSequence = 0
    private var requestedPage by mutableStateOf<LiteTab?>(null)
    private var sharedSchedule by mutableStateOf<String?>(null)
    private var noticeTarget by mutableStateOf<Long?>(null)

    private fun route(request: Intent) {
        // 只识别本机导航动作和白名单内的课表分享，不接收外部传来的账号或地址。
        noticeTarget = null
        if (request.action == NoticeDelivery.ACTION) {
            val id = request.getLongExtra(NoticeDelivery.ID, 0L)
            if (id == 0L) return
            requestedPage = null
            rollcallRequest = 0
            sharedSchedule = null
            noticeTarget = id
            return
        }
        when (val page = campusAction(request.action)) {
            LiteTab.Rollcall -> {
                requestedPage = null
                sharedSchedule = null
                rollcallRequest = ++rollcallSequence
            }
            null -> if (request.action == Intent.ACTION_VIEW) {
                val payload = ShareCodec.payloadOf(request.data)
                if (payload == null) {
                    android.widget.Toast.makeText(this, "课表分享链接无效或不完整", android.widget.Toast.LENGTH_SHORT).show()
                } else {
                    requestedPage = null
                    rollcallRequest = 0
                    sharedSchedule = payload
                }
            }
            else -> {
                rollcallRequest = 0
                sharedSchedule = null
                requestedPage = page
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
                noticeTarget = noticeTarget, onNoticeHandled = { noticeTarget = null },
            )
        }
    }
}
