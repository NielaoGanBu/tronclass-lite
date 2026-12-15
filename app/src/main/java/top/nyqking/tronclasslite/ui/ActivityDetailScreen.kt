package top.nyqking.tronclasslite.ui

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import top.nyqking.tronclasslite.data.ActivityItem
import top.nyqking.tronclasslite.data.Fmt
import top.nyqking.tronclasslite.data.HomeworkDetail
import top.nyqking.tronclasslite.data.SubmissionItem
import top.nyqking.tronclasslite.data.UploadFile

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActivityDetailScreen(
    app: AppState,
    activityId: Long,
    courseId: Long,
    courseName: String,
    initialActivity: ActivityItem? = null,
    onBack: () -> Unit,
) {
    val p = LocalLiteColors.current
    val scope = rememberCoroutineScope()

    var activity by remember { mutableStateOf(initialActivity) }
    var homework by remember { mutableStateOf<HomeworkDetail?>(null) }
    var loading by remember { mutableStateOf(true) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var previewTarget by remember { mutableStateOf<UploadFile?>(null) }
    var inlineImageTarget by remember { mutableStateOf<Pair<String, Bitmap?>?>(null) }
    var showSubmitSheet by remember { mutableStateOf(false) }
    var retractTarget by remember { mutableStateOf<SubmissionItem?>(null) }
    var retractBusy by remember { mutableStateOf(false) }

    fun load() {
        loading = true
        errorMsg = null
        scope.launch {
            runCatching {
                val act = app.api.activityDetail(activityId, courseName)
                activity = act
                if (act.type == "homework" && !act.isLocked) {
                    homework = app.api.homeworkDetail(activityId, courseName)
                }
            }.onFailure {
                errorMsg = it.message ?: "加载失败"
            }
            loading = false
        }
    }

    LaunchedEffect(activityId) { load() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(p.canvas),
    ) {
        GlassTopBar(
            title = activity?.title ?: "活动详情",
            subtitle = courseName,
            onBack = onBack,
            actions = {
                GlassIconButton(icon = LiteIcon.Refresh, spinning = loading, onClick = { load() })
            },
        )

        if (loading && activity == null) {
            LoadingPaper()
        } else if (errorMsg != null && activity == null) {
            EmptyPlaceholder(
                icon = LiteIcon.Task,
                title = "加载失败",
                subtitle = errorMsg ?: "",
                actionLabel = "重试",
                onAction = { load() },
            )
        } else {
            val act = activity!!
            val rem = remember(act.deadline, minuteClock()) { Fmt.remaining(act.deadline) }
            val drafts = homework?.submissions?.filter { it.isDraft }.orEmpty()
            val formal = homework?.submissions?.filter { !it.isDraft }.orEmpty()

            val hw = homework
            val blockReason = when {
                act.submitByGroup -> "小组作业暂不支持在精简端提交，请在学校网页端完成"
                act.mode != "normal" -> "非普通附件作业（如选择题），请在学校网页端完成"
                act.isClosed -> "作业已截止关闭"
                hw != null && !hw.canSubmitInApp -> "已达到提交次数限制或不允许重交"
                else -> null
            }
            val canSubmit = act.type == "homework" && !act.isLocked && blockReason == null
            LiteElasticOverscrollBox(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 34.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item(key = "head") {
                        Column(Modifier.padding(horizontal = 4.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                GlassBadge(Fmt.activityTypeLabel(act.type), p.primary, p.primarySoft)
                                if (act.isClosed) GlassBadge("已关闭", p.ink2, p.cardAlt)
                                else if (rem != null) DeadlineBadge(rem)
                            }
                            Spacer(Modifier.height(12.dp))
                            Text(act.title, style = MaterialTheme.typography.headlineSmall, color = p.ink)
                            if (!act.deadline.isNullOrBlank()) {
                                val color = if (rem?.overdue == true && !act.isClosed) p.signal else p.ink2
                                Spacer(Modifier.height(8.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    LiteIconView(LiteIcon.Clock, color, size = 16.dp)
                                    Spacer(Modifier.width(6.dp))
                                    Text("截止时间：${Fmt.fullDateTime(act.deadline)}", style = MaterialTheme.typography.bodySmall, color = color)
                                }
                            }
                        }
                    }
                    item(key = "description") {
                        GlassCard {
                            Column(Modifier.fillMaxWidth().padding(18.dp)) {
                                RichContentView(
                                    app = app,
                                    html = act.description,
                                    emptyHint = if (act.uploads.isNotEmpty()) "无文字说明，请查看下方附件。" else "暂无文字说明和附件。",
                                    onImageClick = { url, bmp -> inlineImageTarget = url to bmp },
                                )
                            }
                        }
                    }

                    if (act.uploads.isNotEmpty()) {
                        item("files_header") { SectionLabel("附件", trailing = act.uploads.size.toString()) }
                        item(key = "attachments") {
                            GlassCard {
                                Column(
                                    modifier = Modifier.padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    act.uploads.forEach { file ->
                                        AttachmentRow(
                                            app = app,
                                            file = file,
                                            referId = act.id,
                                            referType = "learning_activity",
                                            onPreview = { previewTarget = file },
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (act.type == "homework" && !act.isLocked) {
                        item(key = "hw_action") {
                            GlassCard {
                                Column(
                                    modifier = Modifier.padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text("作业提交", style = MaterialTheme.typography.titleSmall, color = p.ink)
                                        val countText = if (act.nonSubmitTimes) {
                                            "已提交 ${act.userSubmitCount} 次"
                                        } else {
                                            "已提交 ${act.userSubmitCount}/${act.submitTimes} 次"
                                        }
                                        Text(countText, style = MaterialTheme.typography.labelMedium, color = p.ink3)
                                    }

                                    if (blockReason != null) {
                                        Row(Modifier.fillMaxWidth().background(p.amberSoft, RoundedCornerShape(12.dp)).padding(12.dp),
                                            verticalAlignment = Alignment.CenterVertically) {
                                            LiteIconView(LiteIcon.Bell, p.amber, size = 16.dp)
                                            Spacer(Modifier.width(8.dp))
                                            Text(blockReason, style = MaterialTheme.typography.bodyMedium, color = p.amber)
                                        }
                                    } else if (drafts.isNotEmpty()) {
                                        Text("有 ${drafts.size} 份草稿未提交", color = p.amber, style = MaterialTheme.typography.bodyMedium)
                                    } else {
                                        formal.firstOrNull()?.submittedAt?.let {
                                            Text("最近一次提交：${Fmt.fullDateTime(it)}", color = p.ink2, style = MaterialTheme.typography.bodyMedium)
                                        }
                                    }
                                }
                            }
                        }

                        if (drafts.isNotEmpty()) {
                            items(drafts, key = { "draft_${it.id}" }) { draft ->
                                SubmissionCard(
                                    app = app,
                                    sub = draft,
                                    activity = act,
                                    isDraft = true,
                                    onPreview = { previewTarget = it },
                                    onRetract = {},
                                )
                            }
                        }

                        if (formal.isNotEmpty()) {
                            item(key = "formal_title") {
                                Text("提交记录 (${formal.size})", style = MaterialTheme.typography.titleSmall, color = p.ink2)
                            }
                            items(formal, key = { "sub_${it.id}" }) { sub ->
                                SubmissionCard(
                                    app = app,
                                    sub = sub,
                                    activity = act,
                                    isDraft = false,
                                    onPreview = { previewTarget = it },
                                    onRetract = { retractTarget = sub },
                                )
                            }
                        }
                    }
                }
            }
            if (canSubmit) {
                val again = drafts.isEmpty() && act.userSubmitCount > 0
                Box(Modifier.fillMaxWidth().background(p.glass).navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Button(
                        onClick = { showSubmitSheet = true },
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        shape = RoundedCornerShape(LiteSize.button),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (again) p.cardAlt else p.primary,
                            contentColor = if (again) p.ink else p.onPrimary,
                        ),
                    ) {
                        LiteIconView(LiteIcon.Upload, if (again) p.ink else p.onPrimary, size = 18.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(when {
                            again -> "重新提交作业"
                            drafts.isNotEmpty() -> "继续编辑草稿 / 提交"
                            else -> "上传附件并提交作业"
                        }, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }

    previewTarget?.let { file ->
        AttachmentPreviewDialog(
            app = app,
            file = file,
            referId = activityId,
            referType = "learning_activity",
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

    if (showSubmitSheet && activity != null) {
        val draft = homework?.submissions?.firstOrNull { it.isDraft }
        ModalBottomSheet(
            onDismissRequest = { showSubmitSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = p.raised,
            scrimColor = p.scrim,
            shape = RoundedCornerShape(topStart = LiteSize.sheet, topEnd = LiteSize.sheet),
        ) {
            HomeworkSubmitSheet(
                app = app,
                activity = activity!!,
                existingDraft = draft,
                onDismiss = { showSubmitSheet = false },
                onDone = { msg ->
                    showSubmitSheet = false
                    app.showNotice(msg)
                    app.browsing.changed(courseId)
                    load()
                    app.refreshAll()
                },
            )
        }
    }

    retractTarget?.let { sub ->
        AlertDialog(
            onDismissRequest = { if (!retractBusy) retractTarget = null },
            containerColor = p.raised,
            title = { Text("撤回本次提交？", color = p.ink) },
            text = { Text("撤回后本次提交会退回草稿，附件与说明保留，需重新提交才算完成作业。", color = p.ink2) },
            confirmButton = {
                TextButton(
                    enabled = !retractBusy,
                    onClick = {
                        retractBusy = true
                        scope.launch {
                            runCatching { app.api.retractSubmission(sub.id) }
                                .onSuccess { msg ->
                                    retractTarget = null
                                    app.showNotice(msg)
                                    app.browsing.changed(courseId)
                                    load()
                                }
                                .onFailure { app.showNotice(it.message ?: "撤回失败") }
                            retractBusy = false
                        }
                    },
                ) { Text(if (retractBusy) "撤回中…" else "确认撤回", color = p.amber, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(enabled = !retractBusy, onClick = { retractTarget = null }) {
                    Text("取消", color = p.ink3)
                }
            },
        )
    }
}

@Composable
private fun SubmissionCard(
    app: AppState,
    sub: SubmissionItem,
    activity: ActivityItem,
    isDraft: Boolean,
    onPreview: (UploadFile) -> Unit,
    onRetract: () -> Unit,
) {
    val p = LocalLiteColors.current
    val visibleUploads = sub.uploads.filter { it.source != "auto-generated-pdf" }
    val canRetract = !isDraft && sub.canRetract && !sub.isRedo && activity.allowRetract && !activity.isClosed

    GlassCard {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GlassBadge(
                    text = if (isDraft) "草稿" else "已正式提交",
                    fg = if (isDraft) p.amber else p.ok,
                    bg = if (isDraft) p.amberSoft else p.okSoft,
                )
                sub.score?.let { sc ->
                    Text("成绩 $sc", style = MaterialTheme.typography.labelMedium, color = p.ok)
                }
            }

            if (!sub.submittedAt.isNullOrBlank()) {
                Text("时间：${Fmt.fullDateTime(sub.submittedAt)}", style = MaterialTheme.typography.bodySmall, color = p.ink3)
            }

            val commentText = Fmt.stripHtml(sub.comment)
            if (commentText.isNotBlank()) {
                Text(commentText, style = MaterialTheme.typography.bodyLarge, color = p.ink2)
            }

            if (!sub.instructorComment.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = p.cardAlt,
                ) {
                    Text(
                        text = "老师评语：${Fmt.stripHtml(sub.instructorComment)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = p.ink2,
                        modifier = Modifier.fillMaxWidth().padding(10.dp),
                    )
                }
            }

            visibleUploads.forEach { file ->
                AttachmentRow(
                    app = app,
                    file = file,
                    referId = activity.id,
                    referType = "learning_activity",
                    onPreview = { onPreview(file) },
                )
            }

            if (canRetract) {
                OutlinedButton(
                    onClick = onRetract,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("撤回这次提交", color = p.amber)
                }
            }
        }
    }
}

@Composable
private fun HomeworkSubmitSheet(
    app: AppState,
    activity: ActivityItem,
    existingDraft: SubmissionItem?,
    onDismiss: () -> Unit,
    onDone: (String) -> Unit,
) {
    val p = LocalLiteColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var comment by remember { mutableStateOf(Fmt.stripHtml(existingDraft?.comment)) }
    val files = remember {
        mutableStateListOf<UploadFile>().apply {
            existingDraft?.uploads?.filter { it.source != "auto-generated-pdf" }?.let { addAll(it) }
        }
    }
    var uploadingName by remember { mutableStateOf<String?>(null) }
    var uploadProgress by remember { mutableFloatStateOf(0f) }
    var busy by remember { mutableStateOf(false) }
    var confirmSubmit by remember { mutableStateOf(false) }
    var errMsg by remember { mutableStateOf<String?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            errMsg = null
            for (uri in uris) {
                val (name, size, mime) = queryFileMeta(context, uri)
                uploadingName = name
                uploadProgress = 0f
                runCatching {
                    val uploaded = app.api.uploadFile(
                        fileName = name,
                        contentType = mime,
                        size = size,
                        openStream = {
                            context.contentResolver.openInputStream(uri)
                                ?: throw IllegalStateException("无法读取所选文件")
                        },
                        onProgress = { uploadProgress = it },
                    )
                    files.add(uploaded)
                }.onFailure {
                    errMsg = "$name 上传失败：${it.message ?: "未知错误"}"
                }
            }
            uploadingName = null
        }
    }

    fun send(isDraft: Boolean) {
        busy = true
        errMsg = null
        scope.launch {
            runCatching {
                app.api.submitHomework(
                    activityId = activity.id,
                    commentText = comment,
                    uploadIds = files.map { it.id },
                    isDraft = isDraft,
                    existingDraftId = existingDraft?.id,
                    mode = activity.mode,
                )
            }.onSuccess { msg ->
                onDone(msg)
            }.onFailure {
                errMsg = it.message ?: "提交失败"
            }
            busy = false
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(activity.title, style = MaterialTheme.typography.titleLarge, color = p.ink)

        OutlinedTextField(
            value = comment,
            onValueChange = { comment = it },
            label = { Text("作业说明 / 文字回答（选填）") },
            minLines = 3,
            maxLines = 6,
            modifier = Modifier.fillMaxWidth(),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("已选附件 (${files.size})", style = MaterialTheme.typography.titleSmall, color = p.ink)
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(p.primarySoft)
                    .springClickable(enabled = uploadingName == null && !busy) {
                        picker.launch(arrayOf("*/*"))
                    }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LiteIconView(LiteIcon.Upload, tint = p.primary, size = 14.dp)
                    Spacer(Modifier.width(5.dp))
                    Text("选择文件", color = p.primary, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        uploadingName?.let { name ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("正在上传 $name (${(uploadProgress * 100).toInt()}%)", style = MaterialTheme.typography.bodySmall, color = p.primary)
                LinearProgressIndicator(
                    progress = { uploadProgress },
                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(999.dp)),
                    color = p.primary,
                )
            }
        }

        files.forEachIndexed { idx, file ->
            Surface(shape = RoundedCornerShape(12.dp), color = p.cardAlt) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LiteIconView(LiteIcon.Clip, tint = p.primary, size = 16.dp)
                    Spacer(Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(file.name, style = MaterialTheme.typography.bodySmall, color = p.ink, maxLines = 1)
                        Text(Fmt.fileSize(file.size), style = MaterialTheme.typography.labelSmall, color = p.ink3)
                    }
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .springClickable { files.removeAt(idx) },
                        contentAlignment = Alignment.Center,
                    ) {
                        LiteIconView(LiteIcon.Close, tint = p.ink3, size = 14.dp)
                    }
                }
            }
        }

        errMsg?.let { msg ->
            Text(msg, style = MaterialTheme.typography.bodySmall, color = p.amber)
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedButton(
                onClick = { send(isDraft = true) },
                enabled = !busy && uploadingName == null && (comment.isNotBlank() || files.isNotEmpty()),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, p.lineStrong),
                modifier = Modifier.weight(1f).height(48.dp),
            ) {
                Text("存草稿", color = p.ink)
            }
            Button(
                onClick = { confirmSubmit = true },
                enabled = !busy && uploadingName == null && (comment.isNotBlank() || files.isNotEmpty()),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = p.primary,
                    contentColor = p.onPrimary,
                ),
                modifier = Modifier.weight(1.4f).height(48.dp),
            ) {
                Text(if (busy) "提交中…" else "正式提交", fontWeight = FontWeight.SemiBold)
            }
        }
        Spacer(Modifier.height(6.dp))
    }

    if (confirmSubmit) {
        AlertDialog(
            onDismissRequest = { confirmSubmit = false },
            containerColor = p.raised,
            title = { Text("确认正式提交作业？", color = p.ink) },
            text = {
                Text(
                    "将提交 ${files.size} 个附件${if (comment.isNotBlank()) "和文字说明" else ""}到「${activity.title}」。",
                    color = p.ink2,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmSubmit = false
                        send(isDraft = false)
                    },
                ) { Text("确认提交", color = p.primary, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { confirmSubmit = false }) { Text("再检查一下", color = p.ink3) }
            },
        )
    }
}

private fun queryFileMeta(context: Context, uri: Uri): Triple<String, Long, String> {
    var name = "upload_file"
    var size = 0L
    context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
            val nIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val sIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (nIdx >= 0) name = cursor.getString(nIdx) ?: name
            if (sIdx >= 0 && !cursor.isNull(sIdx)) size = cursor.getLong(sIdx)
        }
    }
    val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
    return Triple(name, size, mime)
}
