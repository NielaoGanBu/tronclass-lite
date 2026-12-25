package top.nyqking.kb.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.nyqking.kb.ChosenSection
import top.nyqking.kb.OfficialRoster
import top.nyqking.kb.SelectionCredits

internal data class RosterState(
    val roster: OfficialRoster? = null, val failure: OfficialRoster.Failure? = null, val loading: Boolean = true,
)

private const val PREVIEW = 4

/** 打开自主选课就显示本人在官网的已选。刷新失败时保留上次读到的内容。 */
@Composable
internal fun OfficialRosterCard(state: RosterState, onRefresh: () -> Unit, onLogin: () -> Unit) {
    val c = LocalKbColors.current
    val roster = state.roster
    var all by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().background(c.surface, RoundedCornerShape(20.dp)).testTag("official-roster")
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("官网已选" + roster?.let { " · ${it.chosen.size} 个教学班" }.orEmpty(),
                    color = c.text, fontSize = 17.sp, lineHeight = 23.sp, fontWeight = FontWeight.Bold)
                roster?.credits?.takeIf { roster.chosen.isNotEmpty() }?.let {
                    Text("共 ${SelectionCredits.format(it)} 学分", color = c.muted, fontSize = 13.sp, lineHeight = 18.sp)
                }
            }
            if (!state.loading && (roster != null || state.failure?.needsLogin == false)) {
                SelectionChip(if (roster == null) "重试" else "刷新", false, onClick = onRefresh)
            }
        }
        if (state.loading) {
            if (roster == null) Text("正在读取你在教务官网的已选课程…", color = c.muted, fontSize = 14.sp, lineHeight = 20.sp)
            LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp), color = c.accent, trackColor = c.surfaceSubtle)
        }
        state.failure?.let { failure ->
            Text(failure.text, color = c.mustInk, fontSize = 14.sp, lineHeight = 20.sp)
            Text("诊断码 ${failure.code}", color = c.muted, fontSize = 12.sp, lineHeight = 17.sp)
            if (failure.needsLogin) SelectionChip("重新登录", true, onClick = onLogin)
        }
        if (roster != null) {
            if (roster.chosen.isEmpty()) {
                Text("官网返回的已选列表为空。", color = c.muted, fontSize = 14.sp, lineHeight = 20.sp)
            }
            roster.chosen.take(if (all) Int.MAX_VALUE else PREVIEW).forEachIndexed { index, item ->
                if (index > 0) HorizontalDivider(color = c.surfaceSubtle)
                RosterRow(item)
            }
            if (roster.chosen.size > PREVIEW) {
                SelectionChip(if (all) "收起" else "展开全部 ${roster.chosen.size} 个", false) { all = !all }
            }
            if (!roster.open) Text("官网当前未开放选课，只能查看。", color = c.muted, fontSize = 12.sp, lineHeight = 17.sp)
        }
    }
}

@Composable
private fun RosterRow(item: ChosenSection) {
    val c = LocalKbColors.current
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(item.name, Modifier.weight(1f), color = c.text, fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold)
            item.credits?.let { Text("${SelectionCredits.format(it)} 学分", color = c.muted, fontSize = 13.sp, lineHeight = 21.sp) }
        }
        for (line in listOf(listOf(item.code, item.className, item.teacher), listOf(item.time, item.room))) {
            val text = line.filter(String::isNotBlank).joinToString(" · ")
            if (text.isNotEmpty()) Text(text, color = c.muted, fontSize = 13.sp, lineHeight = 19.sp)
        }
    }
}
