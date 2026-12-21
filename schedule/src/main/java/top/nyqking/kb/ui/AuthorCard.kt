package top.nyqking.kb.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri

object AuthorLinks {
    const val BLOG = "https://blog.nyqking.top/"
    const val PROJECTS = "https://proj.knie.dev/"
    const val EMAIL = "nielaoganbu@163.com"
}

/** 只响应用户点击，不预取站点，也不向外部应用附加设备或学校数据。 */
@Composable
fun AuthorCard() {
    val ctx = LocalContext.current
    val c = LocalKbColors.current
    var feedback by remember { mutableStateOf<String?>(null) }

    fun copyEmail(missingApp: Boolean = false) {
        feedback = runCatching {
            checkNotNull(ctx.getSystemService(ClipboardManager::class.java))
                .setPrimaryClip(ClipData.newPlainText("作者邮箱", AuthorLinks.EMAIL))
            if (missingApp) "未找到邮件应用，已复制作者邮箱。" else "已复制作者邮箱"
        }.getOrElse { "无法复制，请手动记录上方邮箱。" }
    }

    Column(Modifier.fillMaxWidth().background(c.surfaceSubtle, RoundedCornerShape(16.dp)).padding(horizontal = 14.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("作者", color = c.muted, fontSize = 13.sp)
            Text("Kieran Nie", color = c.text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        }
        for ((label, link) in listOf("博客" to AuthorLinks.BLOG, "作品集" to AuthorLinks.PROJECTS)) {
            HorizontalDivider(color = c.divider)
            Row(Modifier.fillMaxWidth().heightIn(min = 50.dp).bouncyClick(role = Role.Button) {
                feedback = null
                runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, link.toUri())) }
                    .onFailure { feedback = "没有可打开该网址的浏览器。" }
            }.padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(label, color = c.text, fontWeight = FontWeight.Medium, fontSize = 14.sp)
                Text(link.toUri().host.orEmpty(), Modifier.weight(1f), fontSize = 13.sp, color = c.accent)
                IconChevron(false, c.muted, size = 14.dp)
            }
        }
        HorizontalDivider(color = c.divider)
        val width = LocalWindowInfo.current.containerSize.width
        val compact = with(LocalDensity.current) { width.toDp() / fontScale < 355.dp }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).heightIn(min = 48.dp).bouncyClick(role = Role.Button) {
                feedback = null
                runCatching { ctx.startActivity(Intent(Intent.ACTION_SENDTO, "mailto:${AuthorLinks.EMAIL}".toUri())) }
                    .onFailure { copyEmail(missingApp = true) }
            }.padding(vertical = 9.dp)) {
                Text("联系邮箱", fontSize = 13.sp, color = c.muted)
                Text(AuthorLinks.EMAIL, fontSize = 14.sp, lineHeight = 19.sp, color = c.accent)
            }
            if (!compact) TextButton(onClick = { copyEmail() }) { Text("复制邮箱", fontSize = 13.sp) }
        }
        if (compact) TextButton(onClick = { copyEmail() }, modifier = Modifier.fillMaxWidth()) { Text("复制邮箱") }
        feedback?.let {
            Text(it, Modifier.padding(bottom = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
                fontSize = 13.sp, color = c.text)
        }
    }
}
