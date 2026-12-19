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
        Spacer(Modifier.height(8.dp))
        Text(
            "畅课与教务直连学校，复用统一认证。课表与成绩可离线查看。公共校历和分享网页由 kb.nyqking.top 提供，可在应用设置中检查更新。",
            color = colors.muted, fontSize = 13.sp, lineHeight = 20.sp,
        )
        Spacer(Modifier.height(18.dp))
        HorizontalDivider(color = colors.divider)
        Spacer(Modifier.height(18.dp))
        Text("NielaoGanBu/course-schedule", color = colors.text, fontWeight = FontWeight.SemiBold)
        Text("上理版 2.7.2 · b96fd934", fontSize = 13.sp, color = colors.muted)
        Spacer(Modifier.height(12.dp))
        Text(license, color = colors.muted, fontSize = 12.sp, lineHeight = 18.sp)
    }
}
