package top.nyqking.kb.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun ScheduleAboutSheet(version: String, onDismiss: () -> Unit) {
    val colors = LocalKbColors.current
    val context = LocalContext.current
    val license = remember {
        context.assets.open("course-schedule-LICENSE.txt").bufferedReader().use { it.readText() }
    }
    KbSheet(onDismiss) {
        Text("上理助手 v$version", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = colors.text)
        Spacer(Modifier.height(14.dp))
        AuthorCard()
        Spacer(Modifier.height(14.dp))
        Text(
            "畅课、教务与宿舍系统复用学校认证。电费默认直连，校外可设置本人专用的加密接入。住理钱包独立认证，未连接时仅提供本机记录与官方应用入口。退出时清除电费读数、接入配置和住理记录。公共校历与分享页面由 kb.nyqking.top 提供。",
            color = colors.muted, fontSize = 13.sp, lineHeight = 20.sp,
        )
        Spacer(Modifier.height(18.dp))
        HorizontalDivider(color = colors.divider)
        Spacer(Modifier.height(18.dp))
        Text("NielaoGanBu/course-schedule", color = colors.text, fontWeight = FontWeight.SemiBold)
        Text("上理版 2.7.2 · b96fd934", fontSize = 13.sp, color = colors.muted)
        Spacer(Modifier.height(12.dp))
        Text(license, color = colors.muted, fontSize = 12.sp, lineHeight = 18.sp)
        ZhuliAttribution()
    }
}
