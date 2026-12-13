package top.nyqking.tronclasslite.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.nyqking.tronclasslite.data.Fmt
import top.nyqking.tronclasslite.data.TodoItem

@Composable
fun TasksScreen(app: AppState) {
    val p = LocalLiteColors.current
    var query by remember { mutableStateOf("") }

    val filtered = remember(app.todos, query) {
        val q = query.trim().lowercase()
        val list = if (q.isBlank()) {
            app.todos
        } else {
            app.todos.filter {
                it.title.lowercase().contains(q) || it.courseName.lowercase().contains(q)
            }
        }
        list.sortedWith(compareBy<TodoItem> { it.endTime ?: "9999" }.thenBy { it.id })
    }

    Column(modifier = Modifier.fillMaxSize()) {
        if (app.todos.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = p.card,
                border = BorderStroke(0.75.dp, p.line),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LiteIconView(LiteIcon.Search, tint = p.ink3, size = 17.dp)
                    Spacer(Modifier.width(10.dp))
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) {
                            Text(
                                text = "搜索待交作业或课程名称",
                                style = MaterialTheme.typography.bodyMedium,
                                color = p.ink3,
                            )
                        }
                        BasicTextField(
                            value = query,
                            onValueChange = { query = it },
                            singleLine = true,
                            textStyle = TextStyle(
                                color = p.ink,
                                fontSize = 14.5.sp,
                            ),
                            cursorBrush = SolidColor(p.accent),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (query.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .size(26.dp)
                                .clip(CircleShape)
                                .background(p.cardAlt)
                                .springClickable(onClick = { query = "" }),
                            contentAlignment = Alignment.Center,
                        ) {
                            LiteIconView(LiteIcon.Close, tint = p.ink2, size = 13.dp)
                        }
                    }
                }
            }
        }

        when {
            app.loadingTodos && app.todos.isEmpty() -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = p.primary)
                }
            }

            filtered.isEmpty() -> {
                EmptyPlaceholder(
                    icon = LiteIcon.Task,
                    title = app.todoError ?: if (query.isBlank()) "暂无待交作业" else "没有匹配的待办",
                    subtitle = when {
                        app.todoError != null -> "点击刷新，重新获取待办"
                        query.isBlank() -> "可以从「课程」进入查看全部历史作业和课件"
                        else -> "换个关键词试试"
                    },
                    actionLabel = "刷新",
                    onAction = { app.refreshAll(userInitiated = true) },
                )
            }

            else -> {
                val focusTodo = if (query.isBlank()) filtered.firstOrNull() else null
                val restList = if (focusTodo != null) filtered.drop(1) else filtered
                val totalCards = filtered.size

                LiteElasticOverscrollBox(modifier = Modifier.fillMaxSize()) {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 104.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (focusTodo != null) {
                            item(key = "spot_next") {
                                LiteElasticCard(index = 0, totalCount = totalCards) {
                                    NextDeadlineSpotCard(
                                        todo = focusTodo,
                                        onClick = { app.openActivity(focusTodo.id, focusTodo.courseId, focusTodo.courseName) },
                                    )
                                }
                            }
                        }

                        if (restList.isNotEmpty()) {
                            item(key = "rest_header") {
                                SectionLabel(
                                    title = if (focusTodo != null) "后续日程" else "搜索结果",
                                    trailing = "${restList.size} 项",
                                    modifier = Modifier.padding(top = if (focusTodo != null) 4.dp else 0.dp),
                                )
                            }
                            val baseIndex = if (focusTodo != null) 1 else 0
                            items(restList.size, key = { idx -> restList[idx].id }) { idx ->
                                val todo = restList[idx]
                                LiteElasticCard(index = baseIndex + idx, totalCount = totalCards) {
                                    TodoCard(
                                        todo = todo,
                                        onClick = { app.openActivity(todo.id, todo.courseId, todo.courseName) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NextDeadlineSpotCard(todo: TodoItem, onClick: () -> Unit) {
    val p = LocalLiteColors.current
    val rem = remember(todo.endTime) { Fmt.remaining(todo.endTime) }

    SpotCard(onClick = onClick) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "下一个截止",
                    color = p.spotMute,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                if (rem != null) {
                    GlassBadge(
                        text = rem.text,
                        fg = if (rem.overdue || rem.urgent) Color.White else p.spotInk,
                        bg = if (rem.overdue) p.signal else if (rem.urgent) p.signal.copy(alpha = 0.78f) else Color.White.copy(alpha = 0.14f),
                    )
                } else {
                    GlassBadge(
                        text = Fmt.activityTypeLabel(todo.type),
                        fg = p.spotInk,
                        bg = Color.White.copy(alpha = 0.14f),
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
            Text(
                text = todo.title,
                color = p.spotInk,
                fontSize = 17.5.sp,
                fontWeight = FontWeight.Bold,
                lineHeight = 23.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f),
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(courseColorOf(todo.courseId)),
                    )
                    Spacer(Modifier.width(7.dp))
                    Text(
                        text = todo.courseName.ifBlank { "课程作业" },
                        color = p.spotMute,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (!todo.endTime.isNullOrBlank()) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = Fmt.fullDateTime(todo.endTime),
                        color = p.spotMute,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        }
    }
}

@Composable
private fun TodoCard(todo: TodoItem, onClick: () -> Unit) {
    val p = LocalLiteColors.current
    val rem = remember(todo.endTime) { Fmt.remaining(todo.endTime) }

    GlassCard(onClick = onClick) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f),
                ) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(courseColorOf(todo.courseId)),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = todo.courseName.ifBlank { "课程作业" },
                        style = MaterialTheme.typography.labelMedium,
                        color = p.ink2,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
                Spacer(Modifier.width(8.dp))
                if (rem != null) {
                    GlassBadge(
                        text = rem.text,
                        fg = when {
                            rem.overdue -> Color.White
                            rem.urgent -> p.signal
                            else -> p.ink2
                        },
                        bg = when {
                            rem.overdue -> p.signal
                            rem.urgent -> p.signalSoft
                            else -> p.cardAlt
                        },
                    )
                } else {
                    GlassBadge(Fmt.activityTypeLabel(todo.type), p.ink2, p.cardAlt)
                }
            }

            Spacer(Modifier.height(8.dp))
            Text(
                text = todo.title,
                style = MaterialTheme.typography.titleMedium,
                color = p.ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            if (!todo.endTime.isNullOrBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "截止：${Fmt.fullDateTime(todo.endTime)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (rem?.overdue == true) p.signal else p.ink3,
                )
            }
        }
    }
}
