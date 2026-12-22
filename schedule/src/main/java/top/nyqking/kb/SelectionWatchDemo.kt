package top.nyqking.kb

import android.content.Context
import androidx.compose.runtime.Composable

/** 仅由调试变体提供。正式构建不包含合成选课目录、演示服务或通知入口。 */
internal interface SelectionWatchDemo {
    val hasRun: Boolean
    fun clear(ctx: Context)
    @Composable fun Panel(resumeCount: Int)
}
