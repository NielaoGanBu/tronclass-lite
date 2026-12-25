package top.nyqking.kb.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.nyqking.kb.NextClassTile

/** 统一设置中的教务选项 */
private data class SettingRow(
    val glyph: MenuGlyph,
    val label: String,
    val trailing: String? = null,
    val trailingAccent: Boolean = false,
    val onClick: () -> Unit,
)

@Composable
private fun Option(row: SettingRow) {
    val colors = LocalKbColors.current
    val tint = colors.accent
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .bouncyClick(pressedScale = 0.98f, role = Role.Button, onClick = row.onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start,
    ) {
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(tint.copy(alpha = if (colors.dark) 0.18f else 0.1f)),
            contentAlignment = Alignment.Center,
        ) { MenuIcon(row.glyph, tint) }
        Spacer(Modifier.width(12.dp))
        Text(
            row.label,
            fontSize = 14.5.sp,
            fontWeight = FontWeight.Medium,
            color = colors.text,
            modifier = Modifier.weight(1f),
            maxLines = 1,
        )
        if (row.trailing != null) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (row.trailingAccent) colors.accentSoft else colors.surfaceSubtle)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            ) {
                Text(
                    row.trailing,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (row.trailingAccent) colors.accent else colors.muted,
                    style = TabNumStyle,
                )
            }
            Spacer(Modifier.width(6.dp))
        }
        IconChevron(left = false, color = colors.muted.copy(alpha = 0.7f), size = 12.dp)
    }
}

@Composable
internal fun ScheduleSettings(
    hasData: Boolean,
    alerts: Boolean,
    backgroundScore: Int,
    dismiss: () -> Unit,
    onRefresh: () -> Unit,
    onReminders: () -> Unit,
    onBackground: () -> Unit,
    onAppearance: () -> Unit,
    onCalendar: () -> Unit,
    onAddTile: () -> Unit,
    onBackup: () -> Unit,
    onPaste: () -> Unit,
    onAbout: () -> Unit,
) {
    val colors = LocalKbColors.current
    val rows = buildList {
        add(SettingRow(MenuGlyph.REFRESH, "同步教务数据", onClick = onRefresh))
        if (hasData) {
            add(SettingRow(MenuGlyph.BELL, "上课通知提醒", if (alerts) "已开启" else "未开启", alerts, onReminders))
            add(SettingRow(MenuGlyph.TILE, "后台运行与小组件", "$backgroundScore/4", backgroundScore == 4, onBackground))
            add(SettingRow(MenuGlyph.APPEARANCE, "课表配色", onClick = onAppearance))
            add(SettingRow(MenuGlyph.EXPORT, "导出到系统日历", onClick = onCalendar))
            if (NextClassTile.canAskToAdd()) {
                add(SettingRow(MenuGlyph.TILE, "添加下拉快捷开关", onClick = onAddTile))
            }
        }
        add(SettingRow(MenuGlyph.SHARE, "打开课表分享链接", onClick = onPaste))
        add(SettingRow(MenuGlyph.BACKUP, "备份与换机迁移", onClick = onBackup))
        add(SettingRow(MenuGlyph.UPDATE, "关于与开源许可", "作者", onClick = onAbout))
    }
    Text("教务与日程", style = MaterialTheme.typography.titleSmall, color = colors.text)
    Surface(shape = RoundedCornerShape(16.dp), color = colors.surfaceSubtle) {
        Column {
            rows.forEachIndexed { index, option ->
                if (index != 0) HorizontalDivider(Modifier.padding(start = 56.dp), color = colors.divider)
                Option(option.copy(onClick = { dismiss(); option.onClick() }))
            }
        }
    }
}

@Composable
internal fun ScheduleStatus(syncing: Boolean, error: String?, refresh: () -> Unit) {
    val colors = LocalKbColors.current
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (syncing) CircularProgressIndicator(Modifier.size(28.dp), color = colors.accent)
        else MenuIcon(MenuGlyph.EXAM, colors.muted, size = 32.dp)
        Text(
            if (syncing) "正在同步教务数据" else "尚未同步课表",
            color = colors.text, style = MaterialTheme.typography.titleMedium,
        )
        Text(
            if (syncing) "可先查看签到、作业和课程" else error ?: "使用当前学校会话获取本学期课表、考试与成绩",
            color = colors.muted, style = MaterialTheme.typography.bodyMedium,
        )
        if (!syncing) FilledTonalButton(onClick = refresh, Modifier.heightIn(min = 48.dp)) { Text("重新同步") }
    }
}
