package top.nyqking.tronclasslite.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import kotlinx.coroutines.launch
import top.nyqking.tronclasslite.data.Fmt
import top.nyqking.tronclasslite.data.ForumCategoryItem
import top.nyqking.tronclasslite.data.ForumReplyItem
import top.nyqking.tronclasslite.data.ForumTopicItem
import top.nyqking.tronclasslite.data.UploadFile

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ForumCategoryScreen(
    app: AppState,
    courseId: Long,
    courseName: String,
    category: ForumCategoryItem,
    onBack: () -> Unit,
) {
    val p = LocalLiteColors.current
    val scope = rememberCoroutineScope()
    var topics by remember { mutableStateOf<List<ForumTopicItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var errMsg by remember { mutableStateOf<String?>(null) }

    var showCreateSheet by remember { mutableStateOf(false) }
    var newTitle by remember { mutableStateOf("") }
    var newContent by remember { mutableStateOf("") }
    var posting by remember { mutableStateOf(false) }

    fun load() {
        loading = true
        errMsg = null
        scope.launch {
            runCatching { app.api.forumCategoryTopics(category.id) }
                .onSuccess { topics = it }
                .onFailure { errMsg = it.message ?: "读取讨论主题失败" }
            loading = false
        }
    }

    LaunchedEffect(category.id) { load() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(p.canvas),
    ) {
        GlassTopBar(
            title = category.title,
            subtitle = courseName,
            onBack = onBack,
            actions = {
                if (!category.isClosed) {
                    GlassIconButton(
                        icon = LiteIcon.Plus,
                        tint = p.primary,
                        bg = p.primarySoft,
                        onClick = { showCreateSheet = true },
                    )
                }
                GlassIconButton(
                    icon = LiteIcon.Refresh,
                    spinning = loading,
                    onClick = { load() },
                )
            },
        )

        when {
            loading && topics.isEmpty() -> {
                LoadingPaper()
            }

            errMsg != null && topics.isEmpty() -> {
                EmptyPlaceholder(
                    icon = LiteIcon.Forum,
                    title = "加载讨论区失败",
                    subtitle = errMsg ?: "",
                    actionLabel = "重试",
                    onAction = { load() },
                )
            }

            topics.isEmpty() -> {
                EmptyPlaceholder(
                    icon = LiteIcon.Forum,
                    title = "暂无讨论主题",
                    subtitle = if (category.isClosed) "该讨论区已结束" else "点击右上角 ＋ 发布第一个话题",
                    actionLabel = if (category.isClosed) null else "发布话题",
                    onAction = if (category.isClosed) null else ({ showCreateSheet = true }),
                )
            }

            else -> {
                LiteElasticOverscrollBox(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                ) {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 36.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(topics.size, key = { idx -> topics[idx].id }) { idx ->
                            val topic = topics[idx]
                            LiteElasticCard(index = idx, totalCount = topics.size) {
                                ForumTopicCard(topic = topic) {
                                    app.openTopic(courseId, courseName, topic)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateSheet) {
        ModalBottomSheet(
            onDismissRequest = { if (!posting) showCreateSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = p.raised,
            scrimColor = p.scrim,
            shape = RoundedCornerShape(topStart = LiteSize.sheet, topEnd = LiteSize.sheet),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .imePadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("发布新话题", style = MaterialTheme.typography.titleLarge, color = p.ink)
                OutlinedTextField(
                    value = newTitle,
                    onValueChange = { newTitle = it },
                    label = { Text("标题") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = newContent,
                    onValueChange = { newContent = it },
                    label = { Text("讨论内容") },
                    minLines = 4,
                    maxLines = 8,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    enabled = !posting && newTitle.isNotBlank() && newContent.isNotBlank(),
                    onClick = {
                        posting = true
                        scope.launch {
                            runCatching {
                                app.api.createTopic(category.id, newTitle, newContent)
                            }.onSuccess {
                                newTitle = ""
                                newContent = ""
                                showCreateSheet = false
                                app.showNotice("话题发布成功")
                                app.browsing.changed(courseId)
                                load()
                            }.onFailure {
                                app.showNotice(it.message ?: "发布失败")
                            }
                            posting = false
                        }
                    },
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = p.primary,
                        contentColor = p.onPrimary,
                    ),
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) {
                    Text(if (posting) "发布中…" else "发布话题", fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.height(4.dp))
            }
        }
    }
}

@Composable
private fun ForumTopicCard(topic: ForumTopicItem, onClick: () -> Unit) {
    val p = LocalLiteColors.current
    val excerpt = remember(topic.content) { Fmt.stripHtmlExcerpt(topic.content) }
    GlassCard(onClick = onClick) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (topic.topped) {
                    GlassBadge("置顶", p.amber, p.amberSoft)
                }
                if (topic.authorName.isNotBlank()) {
                    Text(topic.authorName, style = MaterialTheme.typography.labelMedium, color = p.ink2)
                }
                val time = Fmt.shortDateTime(topic.createdAt)
                if (time.isNotBlank()) {
                    Text(time, style = MaterialTheme.typography.labelSmall, color = p.ink3)
                }
            }
            Spacer(Modifier.height(7.dp))
            Text(topic.title, style = MaterialTheme.typography.titleMedium, color = p.ink)
            if (excerpt.isNotBlank()) {
                Spacer(Modifier.height(5.dp))
                Text(
                    text = excerpt,
                    style = MaterialTheme.typography.bodyMedium,
                    color = p.ink2,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                LiteIconView(LiteIcon.Forum, p.ink3, size = 16.dp)
                Spacer(Modifier.width(4.dp))
                Text("${topic.replyCount} 回复", style = MaterialTheme.typography.bodySmall, color = p.ink3)
                Spacer(Modifier.width(16.dp))
                val tint = if (topic.liked) p.primary else p.ink3
                LiteIconView(LiteIcon.Heart, tint, size = 16.dp)
                Spacer(Modifier.width(4.dp))
                Text("赞 ${topic.likeCount}", style = MaterialTheme.typography.bodySmall, color = tint)
            }
        }
    }
}

@Composable
fun TopicDetailScreen(
    app: AppState,
    courseId: Long,
    courseName: String,
    initialTopic: ForumTopicItem,
    onBack: () -> Unit,
) {
    val p = LocalLiteColors.current
    val scope = rememberCoroutineScope()

    var topic by remember { mutableStateOf(initialTopic) }
    var replies by remember { mutableStateOf<List<ForumReplyItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var replyText by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }

    var previewTarget by remember { mutableStateOf<UploadFile?>(null) }
    var inlineImageTarget by remember { mutableStateOf<Pair<String, Bitmap?>?>(null) }

    fun load() {
        loading = true
        scope.launch {
            runCatching { app.api.topicDetail(initialTopic.id) }
                .onSuccess { detail ->
                    topic = detail.topic
                    replies = detail.replies
                }
                .onFailure {
                    app.showNotice(it.message ?: "读取帖子详情失败")
                }
            loading = false
        }
    }

    LaunchedEffect(initialTopic.id) { load() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(p.canvas)
            .imePadding(),
    ) {
        GlassTopBar(
            title = "讨论详情",
            subtitle = courseName,
            onBack = onBack,
            actions = {
                GlassIconButton(
                    icon = LiteIcon.Refresh,
                    spinning = loading,
                    onClick = { load() },
                )
            },
        )

        LiteElasticOverscrollBox(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(key = "topic_body") {
                    GlassCard(radius = LiteSize.hero) {
                        Column(modifier = Modifier.padding(18.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CourseGlyph(courseId, courseName, 28.dp)
                                Spacer(Modifier.width(10.dp))
                                Text(courseName, color = p.ink2, style = MaterialTheme.typography.bodySmall)
                            }
                            Spacer(Modifier.height(12.dp))
                            Text(topic.title, style = MaterialTheme.typography.titleLarge, color = p.ink)
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                if (topic.authorName.isNotBlank()) {
                                    Text(topic.authorName, style = MaterialTheme.typography.bodySmall, color = p.ink2)
                                }
                                val time = Fmt.fullDateTime(topic.createdAt)
                                if (time.isNotBlank()) {
                                    Text(time, style = MaterialTheme.typography.bodySmall, color = p.ink3)
                                }
                            }
                            Spacer(Modifier.height(14.dp))
                            Box(Modifier.fillMaxWidth().height(0.6.dp).background(p.line))
                            Spacer(Modifier.height(14.dp))
                            RichContentView(
                                app = app,
                                html = topic.content,
                                emptyHint = "暂无正文内容",
                                onImageClick = { url, bmp -> inlineImageTarget = url to bmp },
                            )

                            if (topic.uploads.isNotEmpty()) {
                                Spacer(Modifier.height(14.dp))
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    topic.uploads.forEach { file ->
                                        AttachmentRow(
                                            app = app,
                                            file = file,
                                            referId = topic.id,
                                            referType = "topic",
                                            onPreview = { previewTarget = file },
                                        )
                                    }
                                }
                            }

                            Spacer(Modifier.height(14.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(if (topic.liked) p.primarySoft else p.cardAlt)
                                        .springClickable {
                                            val oldLiked = topic.liked
                                            val oldCount = topic.likeCount
                                            topic = topic.copy(
                                                liked = !oldLiked,
                                                likeCount = (oldCount + if (oldLiked) -1 else 1).coerceAtLeast(0),
                                            )
                                            scope.launch {
                                                runCatching { app.api.toggleTopicLike(topic.id, oldLiked) }
                                                    .onFailure {
                                                        topic = topic.copy(liked = oldLiked, likeCount = oldCount)
                                                        app.showNotice("点赞失败")
                                                    }
                                            }
                                        }
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        LiteIconView(
                                            icon = LiteIcon.Heart,
                                            tint = if (topic.liked) p.primary else p.ink2,
                                            size = 15.dp,
                                        )
                                        Spacer(Modifier.width(5.dp))
                                        Text(
                                            text = if (topic.likeCount > 0) "赞 ${topic.likeCount}" else "点赞",
                                            color = if (topic.liked) p.primary else p.ink2,
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                                GlassBadge("共 ${replies.size} 条回复", p.ink2, p.cardAlt)
                            }
                        }
                    }
                }

                if (replies.isEmpty() && !loading) {
                    item(key = "no_replies") {
                        GlassCard {
                            Text(
                                text = "还没有回复，在下方发表你的看法吧",
                                style = MaterialTheme.typography.bodySmall,
                                color = p.ink3,
                                modifier = Modifier.padding(18.dp),
                            )
                        }
                    }
                } else {
                    items(replies, key = { "rep_${it.id}" }) { rep ->
                        GlassCard {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = rep.authorName.ifBlank { "同学" },
                                        style = MaterialTheme.typography.titleSmall,
                                        color = p.ink,
                                    )
                                    Text(
                                        text = Fmt.shortDateTime(rep.createdAt),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = p.ink3,
                                    )
                                }
                                Spacer(Modifier.height(8.dp))
                                RichContentView(
                                    app = app,
                                    html = rep.content,
                                    emptyHint = "",
                                    onImageClick = { url, bmp -> inlineImageTarget = url to bmp },
                                )
                                if (rep.uploads.isNotEmpty()) {
                                    Spacer(Modifier.height(10.dp))
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        rep.uploads.forEach { file ->
                                            AttachmentRow(
                                                app = app,
                                                file = file,
                                                referId = rep.id,
                                                referType = "reply",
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
        }

        Surface(
            color = p.glass,
            shadowElevation = 0.dp,
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding().imePadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = replyText,
                    onValueChange = { replyText = it },
                    placeholder = { Text("写下你的回复…") },
                    maxLines = 4,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.weight(1f),
                )
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(if (!sending && replyText.isNotBlank()) p.primary else p.cardAlt)
                        .springClickable(enabled = !sending && replyText.isNotBlank()) {
                            sending = true
                            scope.launch {
                                runCatching { app.api.replyTopic(topic.id, replyText) }
                                    .onSuccess {
                                        replyText = ""
                                        app.showNotice("回复已发送")
                                        app.browsing.changed(courseId)
                                        load()
                                    }
                                    .onFailure {
                                        app.showNotice(it.message ?: "回复失败")
                                    }
                                sending = false
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    LiteIconView(
                        icon = LiteIcon.Send,
                        tint = if (!sending && replyText.isNotBlank()) p.onPrimary else p.ink3,
                        size = 18.dp,
                    )
                }
            }
        }
    }

    previewTarget?.let { file ->
        AttachmentPreviewDialog(
            app = app,
            file = file,
            referId = topic.id,
            referType = "topic",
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

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebPortalScreen(
    app: AppState,
    title: String,
    subtitle: String,
    url: String,
    onBack: () -> Unit,
) {
    val p = LocalLiteColors.current
    val context = LocalContext.current
    var progress by remember { mutableIntStateOf(0) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    BackHandler {
        val wv = webViewRef
        if (wv != null && wv.canGoBack()) {
            wv.goBack()
        } else {
            onBack()
        }
    }

    DisposableEffect(Unit) {
        onDispose { webViewRef?.destroy() }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(p.canvas)
            .navigationBarsPadding(),
    ) {
        GlassTopBar(
            title = title,
            subtitle = subtitle,
            onBack = {
                val wv = webViewRef
                if (wv != null && wv.canGoBack()) wv.goBack() else onBack()
            },
            actions = {
                GlassIconButton(
                    icon = LiteIcon.External,
                    onClick = {
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
                        }
                    },
                )
                GlassIconButton(
                    icon = LiteIcon.Refresh,
                    spinning = progress in 1..99,
                    onClick = { webViewRef?.reload() },
                )
            },
        )

        if (progress in 1..99) {
            LinearProgressIndicator(
                progress = { progress / 100f },
                modifier = Modifier.fillMaxWidth().height(2.5.dp),
                color = p.primary,
                trackColor = p.line,
            )
        }

        AndroidView(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            factory = { ctx ->
                WebView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.useWideViewPort = true
                    settings.loadWithOverviewMode = true
                    settings.builtInZoomControls = true
                    settings.displayZoomControls = false
                    webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                            progress = newProgress
                        }
                    }
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                            return false
                        }
                    }
                    loadUrl(url)
                    webViewRef = this
                }
            },
        )
    }
}
