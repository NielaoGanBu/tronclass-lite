package top.nyqking.tronclasslite.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import top.nyqking.tronclasslite.data.Fmt
import top.nyqking.tronclasslite.data.TodoItem

internal val LocalCampusTimeMillis = compositionLocalOf { System.currentTimeMillis() }

@Composable
internal fun minuteClock(): Long = LocalCampusTimeMillis.current

@Composable
internal fun PaperSearch(query: String, hint: String, onChange: (String) -> Unit) {
    val p = LocalLiteColors.current
    val shape = RoundedCornerShape(LiteSize.well)
    var focused by remember { mutableStateOf(false) }
    BasicTextField(
        value = query, onValueChange = onChange, singleLine = true,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = p.ink),
        cursorBrush = SolidColor(p.primary),
        modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }
            .semantics { contentDescription = hint }
            .background(p.card, shape)
            .then(if (focused) Modifier.border(2.dp, p.primary, shape) else Modifier),
    ) { field ->
        Row(Modifier.heightIn(min = 44.dp).padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            LiteIconView(LiteIcon.Search, p.ink3, size = 18.dp)
            Spacer(Modifier.width(10.dp))
            Box(Modifier.weight(1f)) {
                if (query.isEmpty()) Text(hint, style = MaterialTheme.typography.bodyLarge,
                    color = p.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                field()
            }
            if (query.isNotEmpty()) {
                Box(Modifier.size(44.dp).semantics { contentDescription = "清除搜索" }
                    .springClickable { onChange("") }, contentAlignment = Alignment.Center) {
                    Box(Modifier.size(24.dp).background(p.cardAlt, CircleShape), contentAlignment = Alignment.Center) {
                        LiteIconView(LiteIcon.Close, p.ink2, size = 12.dp)
                    }
                }
            }
        }
    }
}

@Composable
internal fun highlighted(text: String, query: String): androidx.compose.ui.text.AnnotatedString {
    val p = LocalLiteColors.current
    return buildAnnotatedString {
        append(text)
        val term = query.trim()
        if (term.isNotEmpty()) {
            var start = text.indexOf(term, ignoreCase = true)
            while (start >= 0) {
                addStyle(SpanStyle(color = p.primary, background = p.primarySoft), start, start + term.length)
                start = text.indexOf(term, start + term.length, ignoreCase = true)
            }
        }
    }
}

internal enum class DeadlineGroup(val title: String) {
    Overdue("已逾期"), Urgent("24 小时内"), Week("7 天内"), Later("更晚"), None("无截止"), Search("搜索结果"),
}

internal const val WeekMillis = 7 * 24 * 3600_000L

/** 先找尚可提交的最近截止，全部逾期时才提示最近错过的一项。忽略无效或未指定的时间。 */
internal fun nextDeadline(todos: List<TodoItem>, now: Long): TodoItem? {
    val dated = todos.mapNotNull { todo -> Fmt.parseInstant(todo.endTime)?.toEpochMilli()?.let { it to todo } }
    return (dated.filter { it.first >= now }.minByOrNull { it.first }
        ?: dated.maxByOrNull { it.first })?.second
}

internal fun deadlineGroup(endTime: String?, now: Long): DeadlineGroup {
    val delta = (Fmt.parseInstant(endTime)?.toEpochMilli() ?: return DeadlineGroup.None) - now
    return when {
        delta < 0 -> DeadlineGroup.Overdue
        delta <= 24 * 3600_000L -> DeadlineGroup.Urgent
        delta <= WeekMillis -> DeadlineGroup.Week
        else -> DeadlineGroup.Later
    }
}

@Composable
internal fun TasksScreen(app: AppState, browse: HomeBrowseState) {
    var query by browse::taskQuery
    val now = minuteClock()
    val todos = app.todos
    val filtered = remember(todos, query) {
        val q = query.trim()
        todos.filter { it.title.contains(q, true) || it.courseName.contains(q, true) }
            .sortedWith(compareBy<TodoItem> { Fmt.parseInstant(it.endTime)?.toEpochMilli() ?: Long.MAX_VALUE }.thenBy { it.id })
    }
    val focus = remember(filtered, query, now) { if (query.isBlank()) nextDeadline(filtered, now) else null }
    val groups = remember(filtered, focus, now, query) {
        if (query.isNotBlank()) mapOf(DeadlineGroup.Search to filtered)
        else filtered.filterNot { it === focus }.groupBy { deadlineGroup(it.endTime, now) }.toSortedMap()
    }
    LiteElasticOverscrollBox(Modifier.fillMaxSize()) {
        LazyColumn(
            state = browse.tasks, modifier = Modifier.fillMaxSize(), contentPadding = homePadding(),
            verticalArrangement = Arrangement.spacedBy(LiteSize.gap),
        ) {
            if (todos.isNotEmpty()) item("search") {
                PaperSearch(query, "搜索待交作业或课程名称") { query = it }
            }
            when {
                app.loadingTodos && todos.isEmpty() -> item { LoadingPaper() }
                filtered.isEmpty() -> item {
                    Box(Modifier.fillParentMaxHeight(.75f)) {
                        EmptyPlaceholder(
                            LiteIcon.Task, app.todoError ?: if (query.isBlank()) "暂无待交作业" else "没有匹配的待办",
                            when {
                                app.todoError != null -> "点击刷新，重新获取待办"
                                query.isBlank() -> "可以从「课程」进入查看全部历史作业和课件"
                                else -> "换个关键词试试"
                            },
                            if (query.isBlank()) "刷新" else "清除搜索",
                        ) { if (query.isBlank()) app.refreshAll(userInitiated = true) else query = "" }
                    }
                }
                else -> {
                    if (focus != null) item("focus") {
                        LiteElasticCard(0, filtered.size) {
                            NextDeadlineSpotCard(focus, now) { app.openActivity(focus.id, focus.courseId, focus.courseName) }
                        }
                    }
                    var offset = if (focus == null) 0 else 1
                    groups.forEach { (group, list) ->
                        item(group.name) {
                            SectionLabel(group.title, Modifier.padding(top = 16.dp), trailing = "${list.size} 项",
                                urgent = group == DeadlineGroup.Overdue || group == DeadlineGroup.Urgent)
                        }
                        val base = offset
                        items(list.size, key = { list[it].id }) { i ->
                            val todo = list[i]
                            LiteElasticCard(base + i, filtered.size) {
                                TodoCard(todo, query, now) { app.openActivity(todo.id, todo.courseId, todo.courseName) }
                            }
                        }
                        offset += list.size
                    }
                }
            }
        }
    }
}

@Composable
internal fun DeadlineBadge(rem: Fmt.Remaining) {
    val p = LocalLiteColors.current
    when {
        rem.overdue -> GlassBadge(rem.text, p.onSignal, p.signal)
        rem.urgent -> GlassBadge(rem.text, p.signal, p.signalSoft)
        else -> GlassBadge(rem.text, p.ink2, p.cardAlt)
    }
}

@Composable
private fun NextDeadlineSpotCard(todo: TodoItem, now: Long, onClick: () -> Unit) {
    val p = LocalLiteColors.current
    val rem = remember(todo.endTime, now) { Fmt.remaining(todo.endTime) }
    val urgent = rem != null && (rem.urgent || rem.overdue)
    SpotCard(onClick = onClick, glow = urgent) {
        Column(Modifier.padding(20.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text(if (rem?.overdue == true) "最近逾期" else "下一个截止", color = p.ink2, style = MaterialTheme.typography.labelMedium)
                if (rem != null) DeadlineBadge(rem)
                else GlassBadge(Fmt.activityTypeLabel(todo.type), p.ink2, p.cardAlt)
            }
            if (rem != null) {
                Spacer(Modifier.height(12.dp))
                val large = MaterialTheme.typography.displayMedium.toSpanStyle()
                val small = MaterialTheme.typography.titleSmall.toSpanStyle()
                AnimatedContent(rem.text, transitionSpec = {
                    (slideInVertically(tween(280)) { it * 3 / 5 } + fadeIn(tween(280))).togetherWith(fadeOut(tween(100)))
                }, label = "countdown") { time ->
                    Text(buildAnnotatedString {
                        val value = time.removePrefix("剩余 ")
                            .replace(Regex("(?<=[0-9])(?=[^0-9])"), "\u2009")
                            .replace(Regex("(?<=[天时])(?=[0-9])"), "\u2002")
                        append(value)
                        Regex("[0-9]+|[^0-9]+").findAll(value).forEach { match ->
                            val digit = match.value.first().isDigit()
                            val color = if (urgent) p.signal else if (digit) p.ink else p.ink2
                            addStyle((if (digit) large else small).copy(color = color), match.range.first, match.range.last + 1)
                        }
                    }, style = MaterialTheme.typography.displayMedium)
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(todo.title, style = MaterialTheme.typography.titleMedium, color = p.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).background(courseToneOf(todo.courseId).mark, CircleShape))
                Spacer(Modifier.width(8.dp))
                Text(todo.courseName.ifBlank { "课程作业" }, Modifier.weight(1f), color = p.ink2,
                    style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (rem != null) {
                    LiteIconView(LiteIcon.Clock, p.ink3, size = 14.dp)
                    Spacer(Modifier.width(4.dp))
                    Text(Fmt.shortDateTime(todo.endTime), color = p.ink2, style = MaterialTheme.typography.bodySmall)
                }
            }
            if (rem != null) {
                val target = if (rem.overdue) 1f else
                    (((Fmt.parseInstant(todo.endTime)?.toEpochMilli() ?: now) - now) / WeekMillis.toFloat()).coerceIn(.02f, 1f)
                val fill = remember(todo.id) { Animatable(0f) }
                LaunchedEffect(fill, target) { fill.animateTo(target, tween(500)) }
                Spacer(Modifier.height(14.dp))
                Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(p.cardAlt).drawBehind {
                    val width = size.width * fill.value
                    val color = if (urgent) p.signal else p.primary
                    drawRect(if (rem.overdue) color.copy(alpha = .4f) else color, size = size.copy(width = width))
                    if (rem.overdue) {
                        var x = 0f
                        while (x < width) {
                            drawLine(color, Offset(x, size.height), Offset(x + size.height, 0f), 2.dp.toPx())
                            x += 6.dp.toPx()
                        }
                    }
                })
            }
        }
    }
}

@Composable
private fun TodoCard(todo: TodoItem, query: String, now: Long, onClick: () -> Unit) {
    val p = LocalLiteColors.current
    val rem = remember(todo.endTime, now) { Fmt.remaining(todo.endTime) }
    GlassCard(onClick = onClick) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).background(courseToneOf(todo.courseId).mark, CircleShape))
                Spacer(Modifier.width(8.dp))
                Text(highlighted(todo.courseName.ifBlank { "课程作业" }, query), Modifier.weight(1f),
                    color = p.ink2, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (rem != null) DeadlineBadge(rem)
                else GlassBadge(Fmt.activityTypeLabel(todo.type), p.ink2, p.cardAlt)
            }
            Text(highlighted(todo.title, query), color = p.ink, style = MaterialTheme.typography.titleSmall,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (!todo.endTime.isNullOrBlank()) {
                val tint = if (rem?.overdue == true) p.signal else p.ink3
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LiteIconView(LiteIcon.Clock, tint, size = 14.dp)
                    Spacer(Modifier.width(4.dp))
                    Text("截止 ${Fmt.fullDateTime(todo.endTime)}", color = tint, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
