package top.nyqking.kb

import android.app.PendingIntent
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Bundle

/**
 * vivo OriginOS「原子通知 / 原子岛」：在普通通知的 extras 里带上 notification.superx.* 字段，
 * 支持的系统会把它显示到原子岛、状态栏胶囊、锁屏和通知卡片上。
 * 字段定义见 vivo 开放平台《原子通知技术规范》https://dev.vivo.com.cn/documentCenter/doc/896
 *
 * 官方要求应用经 vivo 审核准入才会生效。没准入、或不是 vivo 手机时，系统按普通通知显示
 * （showNotify=true），这些字段不会带来任何副作用。
 */
object VivoIsland {
    /** 用这个 tag 发的通知，cancel(tag, id) 时 vivo 会一并结束原子通知 */
    const val TAG = "VIVO_SUPERX_TAG"

    const val OP_CREATE = 0
    const val OP_UPDATE = 1
    const val OP_END = 2

    /** 规范里没有“课程”场景，最接近的是会议日程（官方拼写就是 METTING） */
    private const val SCENE = "METTING"

    private const val TEMPLATE_EMPHASIS = 1
    private const val SUB_INFO_CAPSULE_TEXT = 2
    private const val SUB_INFO_PROGRESS = 5
    private const val RIGHT_PROGRESS = 2
    private const val RIGHT_CAPSULE_TEXT = 6

    /** 原子岛右侧：进度环，或一小段胶囊文字 */
    sealed interface Right {
        data class Progress(val percent: Int, val color: Int) : Right
        data class Text(val text: String, val bgColor: Int) : Right
    }

    data class Spec(
        val op: Int,
        /** 卡片标题与说明 */
        val title: String,
        val content: String,
        /** 强调区：一句说明 + 一个最重要的信息（教室） */
        val describe: String,
        val coreInfo: String,
        /** 左岛文字（教室） */
        val islandText: String,
        val right: Right,
        /** 状态栏胶囊文字 */
        val capsuleText: String,
        val accent: Int,
        val click: PendingIntent,
        /** 递增序号，系统丢弃比当前更旧的更新 */
        val record: Int,
        val sound: Boolean = false,
    )

    fun extras(ctx: Context, s: Spec): Bundle {
        val glyph = Icon.createWithResource(ctx, R.drawable.kb_ic_notif_class)
        val appIcon = Icon.createWithResource(ctx, ctx.applicationInfo.icon)

        val base = Bundle().apply {
            putParcelable("notification.superx.baseInfos.icon", appIcon)
            putCharSequence("notification.superx.baseInfos.title", s.title)
            putCharSequence("notification.superx.baseInfos.content", s.content)
            when (val r = s.right) {
                is Right.Progress -> {
                    putInt("notification.superx.baseInfos.subInfo", SUB_INFO_PROGRESS)
                    putInt("notification.superx.baseInfos.subProgress", r.percent.coerceIn(0, 100))
                    putInt("notification.superx.baseInfos.subProgressColor", r.color)
                    putInt("notification.superx.baseInfos.progressState", 0)
                    putCharSequence("notification.superx.baseInfos.progressContent", s.capsuleText)
                }
                is Right.Text -> {
                    putInt("notification.superx.baseInfos.subInfo", SUB_INFO_CAPSULE_TEXT)
                    putString("notification.superx.baseInfos.subText", r.text)
                    putInt("notification.superx.baseInfos.subTextColor", 0xFFFFFFFF.toInt())
                    putInt("notification.superx.baseInfos.subCapsuleBgColor", r.bgColor)
                }
            }
        }
        val infos = Bundle().apply {
            putString("notification.superx.infos.describe", s.describe)
            putString("notification.superx.infos.coreInfo", s.coreInfo)
            putParcelable("notification.superx.infos.image", appIcon)
            putCharSequence("notification.vcard.infos.mainText", s.coreInfo)
            putCharSequence("notification.vcard.infos.subText", s.describe)
        }
        val short = Bundle().apply {
            putParcelable("notification.superx.shortInfos.icon", appIcon)
            putParcelable("notification.superx.shortInfos.image", appIcon)
            putParcelable("notification.superx.shortInfos.imageClickResp", s.click)
            putString("notification.superx.shortInfos.describeShort", s.describe)
            putString("notification.superx.shortInfos.coreInfoShort", s.coreInfo)
        }
        val capsule = Bundle().apply {
            putInt("notification.superx.capsule.state", 1)
            putParcelable("notification.superx.capsule.icon", glyph)
            putString("notification.superx.capsule.content", s.capsuleText)
            putInt("notification.superx.capsule.contentColor", 0xFFFFFFFF.toInt())
            putInt("notification.superx.capsule.bgColor", s.accent)
            putParcelable("notification.superx.capsule.clickResp", s.click)
        }
        val island = Bundle().apply {
            putInt("island.superx.leftTemplate", 1)
            putBundle("island.superx.leftInfo", Bundle().apply {
                putParcelable("island.superx.leftInfo.icon", glyph)
                putCharSequence("island.superx.leftInfo.content", s.islandText)
            })
            when (val r = s.right) {
                is Right.Progress -> {
                    putInt("island.superx.rightTemplate", RIGHT_PROGRESS)
                    putBundle("island.superx.rightInfo", Bundle().apply {
                        putInt("island.superx.rightInfo.progressValue", r.percent.coerceIn(0, 100))
                        putInt("island.superx.rightInfo.progressColor", r.color)
                        putInt("island.superx.rightInfo.progressBgColor", 0x33FFFFFF)
                        putInt("island.superx.rightInfo.progressState", 0)
                    })
                }
                is Right.Text -> {
                    putInt("island.superx.rightTemplate", RIGHT_CAPSULE_TEXT)
                    putBundle("island.superx.rightInfo", Bundle().apply {
                        putCharSequence("island.superx.rightInfo.capsuleContent", r.text)
                        putInt("island.superx.rightInfo.capsuleBgColor", r.bgColor)
                        putParcelable("island.superx.rightInfo.clickResp", s.click)
                    })
                }
            }
            putInt("island.superx.islandClick", 0)
            putParcelable("island.superx.clickResp", s.click)
            putInt("island.superx.template", TEMPLATE_EMPHASIS)
        }
        return Bundle().apply {
            putInt("notification.superx.operation", s.op)
            putBoolean("notification.superx.showNotify", true)
            putInt("notification.superx.template", TEMPLATE_EMPHASIS)
            putBundle("notification.superx.baseInfos", base)
            putBundle("notification.superx.infos", infos)
            putBundle("notification.superx.shortInfos", short)
            putBundle("notification.superx.capsule", capsule)
            putBundle("notification.superx.island", island)
            putParcelable("notification.superx.clickResp", s.click)
            putString("notification.superx.scene", SCENE)
            putInt("notification.superx.changedRecord", s.record)
            putBoolean("notification.superx.sound", s.sound)
            putBoolean("notification.superx.dismissWhenKill", false)
        }
    }
}
