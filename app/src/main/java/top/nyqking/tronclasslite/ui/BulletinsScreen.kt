package top.nyqking.tronclasslite.ui

import android.graphics.Bitmap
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import top.nyqking.tronclasslite.data.BulletinItem
import top.nyqking.tronclasslite.data.Fmt
import top.nyqking.tronclasslite.data.UploadFile

@Composable
internal fun BulletinActions(unread: Int, markAll: () -> Unit) {
    val p = LocalLiteColors.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(if (unread > 0) "$unread 条未读" else "已全部阅读", Modifier.weight(1f),
            style = MaterialTheme.typography.labelMedium, color = p.ink2)
        TextButton(enabled = unread > 0, onClick = markAll) { Text("全部标为已读") }
    }
}

@Composable
fun BulletinCard(bulletin: BulletinItem, unread: Boolean, onClick: () -> Unit) {
    val p = LocalLiteColors.current
    val excerpt = remember(bulletin.content) { Fmt.stripHtmlExcerpt(bulletin.content) }
    val hasImg = remember(bulletin.content) { Fmt.hasInlineImages(bulletin.content) }

    GlassCard(onClick = onClick) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (bulletin.courseName.isNotBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(courseToneOf(bulletin.courseId).mark),
                        )
                        Spacer(Modifier.width(7.dp))
                        Text(
                            text = bulletin.courseName,
                            style = MaterialTheme.typography.labelMedium,
                            color = p.ink2,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else {
                    Spacer(Modifier.weight(1f))
                }
                val time = Fmt.shortDateTime(bulletin.publishedAt)
                if (time.isNotBlank()) {
                    Text(time, style = MaterialTheme.typography.labelSmall, color = p.ink3)
                }
            }

            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (unread) {
                    Box(Modifier.size(7.dp).background(p.accent, CircleShape)
                        .semantics { contentDescription = "未读" })
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    text = bulletin.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = if (unread) FontWeight.Bold else FontWeight.Medium,
                    color = if (unread) p.ink else p.ink2,
                )
            }
            if (excerpt.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = excerpt,
                    style = MaterialTheme.typography.bodyMedium,
                    color = p.ink2,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (bulletin.uploads.isNotEmpty() || hasImg) {
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (bulletin.uploads.isNotEmpty()) {
                        LiteIconView(LiteIcon.Clip, p.ink3, size = 14.dp)
                        Text("${bulletin.uploads.size} 个附件", style = MaterialTheme.typography.bodySmall, color = p.ink3)
                    }
                    if (hasImg) {
                        LiteIconView(LiteIcon.Preview, p.ink3, size = 14.dp)
                        Text("含图片", style = MaterialTheme.typography.bodySmall, color = p.ink3)
                    }
                }
            }
        }
    }
}

@Composable
fun BulletinDetailScreen(
    app: AppState,
    bulletin: BulletinItem,
    onBack: () -> Unit,
) {
    val p = LocalLiteColors.current
    var current by remember(bulletin.id) { mutableStateOf(bulletin) }
    var previewTarget by remember { mutableStateOf<UploadFile?>(null) }
    var inlineImageTarget by remember { mutableStateOf<Pair<String, Bitmap?>?>(null) }

    LaunchedEffect(bulletin.id, bulletin.courseId) {
        if (bulletin.courseId > 0L) {
            app.api.courseBulletinDetail(bulletin.courseId, bulletin.id, bulletin.courseName)?.let { fresh ->
                current = fresh
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(p.canvas),
    ) {
        GlassTopBar(
            title = "公告详情",
            subtitle = current.courseName.ifBlank { null },
            onBack = onBack,
        )

        LiteElasticOverscrollBox(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 36.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item("headline") {
                    Column(Modifier.padding(horizontal = 4.dp)) {
                        Text(current.title, style = MaterialTheme.typography.headlineSmall, color = p.ink)
                        val meta = listOfNotNull(
                            current.author.takeIf { it.isNotBlank() }?.let { "发布人：$it" },
                            Fmt.fullDateTime(current.publishedAt).takeIf { it.isNotBlank() },
                        ).joinToString(" · ")
                        if (meta.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            Text(meta, style = MaterialTheme.typography.bodySmall, color = p.ink3)
                        }
                    }
                }
                item(key = "body") {
                    GlassCard {
                        Column(Modifier.fillMaxWidth().padding(18.dp)) {
                            RichContentView(
                                app = app,
                                html = current.content,
                                emptyHint = if (current.uploads.isNotEmpty()) "无文字内容，请查看下方附件。" else "无正文内容",
                                onImageClick = { url, bmp -> inlineImageTarget = url to bmp },
                            )
                        }
                    }
                }

                if (current.uploads.isNotEmpty()) {
                    item("attachments_title") { SectionLabel("公告附件", trailing = current.uploads.size.toString()) }
                    item(key = "attachments") {
                        GlassCard {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                current.uploads.forEach { file ->
                                    AttachmentRow(
                                        app = app,
                                        file = file,
                                        referId = current.id,
                                        referType = "bulletin",
                                        onPreview = { previewTarget = file },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    previewTarget?.let { file ->
        AttachmentPreviewDialog(
            app = app,
            file = file,
            referId = current.id,
            referType = "bulletin",
            onDismiss = { previewTarget = null },
        )
    }

    inlineImageTarget?.let { (url, bmp) ->
        InlineImageViewerDialog(
            app = app,
            url = url,
            initialBitmap = bmp,
            onDismiss = { inlineImageTarget = null },
        )
    }
}
