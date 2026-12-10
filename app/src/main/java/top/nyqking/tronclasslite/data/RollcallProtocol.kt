package top.nyqking.tronclasslite.data

import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive

/**
 * 签到协议中不依赖 Android / 网络的纯逻辑：列表条目解析、类型兜底、`use_beacon` 三态、
 * 列表合并、请求体构造、提交结果判定与蓝牙要求判定。全部可在 JVM 单元测试中直接验证。
 */
object RollcallProtocol {

    // ---------- 类型兜底 ----------

    /**
     * 全局进行中列表（`/api/radar/rollcalls`、`student-onprogress-rollcalls`）的类型判定，
     * 严格对齐原版 chunk `6053` 的 `rollcall-item`：雷达 → 数字 → 自主 → 其余一律二维码。
     */
    fun ongoingKind(r: JsonObject): RollcallKind = when {
        r.boolOrNull("is_radar") == true -> RollcallKind.RADAR
        r.boolOrNull("is_number") == true -> RollcallKind.NUMBER
        r.str("type")?.lowercase() == "self_registration" -> RollcallKind.SELF_REGISTRATION
        else -> RollcallKind.QR
    }

    /**
     * 课程历史 / 课表点名记录的类型判定：仅 `source == "manual"` 判为老师手动点名；
     * 其余先按原版标志位判断，再参考 `source` / `type` 文本，最后兜底为二维码。
     */
    fun historyKind(r: JsonObject): RollcallKind {
        val source = r.str("source")?.lowercase().orEmpty()
        val type = r.str("type")?.lowercase().orEmpty()
        return when {
            source == "manual" -> RollcallKind.MANUAL
            r.boolOrNull("is_radar") == true || source == "radar" || type == "radar" -> RollcallKind.RADAR
            r.boolOrNull("is_number") == true || source == "number" || type == "number" -> RollcallKind.NUMBER
            source == "self_registration" || type == "self_registration" -> RollcallKind.SELF_REGISTRATION
            else -> RollcallKind.QR
        }
    }

    // ---------- use_beacon 三态 ----------

    /** 读取 `use_beacon`：字段缺失或为 null 时返回 null，绝不默认成 false。 */
    fun readUseBeacon(r: JsonObject?): Boolean? = r?.boolOrNull("use_beacon")

    /** 合并优先级：显式 true > 显式 false > null。 */
    fun mergeUseBeacon(a: Boolean?, b: Boolean?): Boolean? = when {
        a == true || b == true -> true
        a == false || b == false -> false
        else -> null
    }

    // ---------- 列表条目解析 ----------

    private val ANSWERED = setOf(
        "on_call_fine", "on_call", "on_call_arrive_late",
        "on_call_leave_early", "on_call_arrive_late_leave_early", "attended",
    )

    /** `/api/radar/rollcalls` 返回的进行中条目。 */
    fun parseOngoingRadar(r: JsonObject, courseNameById: Map<Long, String>): RollcallItem {
        val rid = r.lng("rollcall_id").takeIf { it > 0L } ?: r.lng("id")
        val cid = r.lng("course_id").takeIf { it > 0L } ?: r.lng("courseId")
        val cTitle = Fmt.shortCourseName(r.str("course_title").orEmpty())
            .ifBlank { courseNameById[cid].orEmpty() }
        val rawStatus = r.str("status").orEmpty()
        val answered = rawStatus.lowercase() in ANSWERED
        return RollcallItem(
            id = rid,
            courseId = cid,
            courseName = cTitle,
            title = r.str("title") ?: "",
            kind = ongoingKind(r),
            status = if (answered) rawStatus else "in_progress",
            studentStatus = if (answered) "on_call" else "absent",
            sessionStatus = "in_progress",
            startAt = r.str("rollcall_time") ?: r.str("created_at"),
            endAt = r.str("end_time"),
            useBeacon = readUseBeacon(r),
            numberCode = r.str("number_code")?.takeIf { it.isNotBlank() },
        )
    }

    /**
     * 课程进行中 / 历史 / 课表条目。[ongoing] 为 true 时（`student-onprogress-rollcalls`）按全局进行中规则判类型，
     * 否则按课程历史规则判类型。
     */
    fun parseRollcall(
        r: JsonObject,
        courseId: Long,
        courseName: String,
        defaultSessionStatus: String = "",
        ongoing: Boolean = false,
    ): RollcallItem {
        val rid = r.lng("rollcall_id").takeIf { it > 0L } ?: r.lng("id")
        val sessionStatus = r.str("rollcall_status")?.takeIf { it.isNotBlank() } ?: defaultSessionStatus
        val studentStatus = r.str("student_status").orEmpty()
        val rawStatus = r.str("status").orEmpty()
        val statusDetail = r.str("student_status_detail").orEmpty()
        val effectiveStatus = when {
            sessionStatus == "in_progress" && studentStatus != "on_call" &&
                (rawStatus.isBlank() || rawStatus == "absent" || rawStatus == "in_progress") -> "in_progress"
            rawStatus.isNotBlank() && rawStatus != "finished" && rawStatus != "in_progress" -> rawStatus
            studentStatus.isNotBlank() -> studentStatus
            rawStatus.isNotBlank() -> rawStatus
            else -> "unknown"
        }
        return RollcallItem(
            id = rid,
            courseId = courseId,
            courseName = courseName,
            title = r.str("title") ?: "",
            kind = if (ongoing) ongoingKind(r) else historyKind(r),
            status = effectiveStatus,
            studentStatus = studentStatus,
            sessionStatus = sessionStatus,
            statusDetail = statusDetail,
            startAt = r.str("rollcall_time") ?: r.str("created_at"),
            endAt = r.str("end_time"),
            useBeacon = readUseBeacon(r),
            numberCode = r.str("number_code")?.takeIf { it.isNotBlank() },
        )
    }

    /** 把 [secondary] 中 [primary] 缺失的字段补齐；状态与类型以 [primary] 为准，`useBeacon` 按三态优先级合并。 */
    fun mergeRollcall(primary: RollcallItem, secondary: RollcallItem): RollcallItem = primary.copy(
        courseId = primary.courseId.takeIf { it > 0L } ?: secondary.courseId,
        courseName = primary.courseName.ifBlank { secondary.courseName },
        title = primary.title.ifBlank { secondary.title },
        kind = if (primary.kind != RollcallKind.UNKNOWN) primary.kind else secondary.kind,
        startAt = primary.startAt ?: secondary.startAt,
        endAt = primary.endAt ?: secondary.endAt,
        useBeacon = mergeUseBeacon(primary.useBeacon, secondary.useBeacon),
        numberCode = primary.numberCode ?: secondary.numberCode,
    )

    fun sortRollcalls(items: Collection<RollcallItem>): List<RollcallItem> = items.sortedWith(
        compareBy<RollcallItem> {
            if (Fmt.attendanceBucket(it) == Fmt.AttendanceBucket.IN_PROGRESS) 0 else 1
        }.thenByDescending { it.startAt.orEmpty() }
            .thenByDescending { it.id },
    )

    // ---------- 请求体 ----------

    fun numberBody(deviceId: String, code: String): JsonObject = JsonObject().apply {
        addProperty("deviceId", deviceId)
        addProperty("numberCode", code.trim())
    }

    fun selfBody(deviceId: String): JsonObject = JsonObject().apply {
        addProperty("deviceId", deviceId)
    }

    /** 二维码 `data` 原样回传：字符串用 addProperty，对象 / 数组 / 显式 JsonNull 等原样 add，字段缺失（null）时不写。 */
    fun qrBody(data: JsonElement?, deviceId: String): JsonObject = JsonObject().apply {
        when {
            data == null -> Unit
            data.isJsonNull -> add("data", JsonNull.INSTANCE)
            data.isJsonPrimitive && data.asJsonPrimitive.isString -> addProperty("data", data.asString)
            else -> add("data", data.deepCopy())
        }
        addProperty("deviceId", deviceId)
    }

    /** 雷达提交体：[gcjLat] / [gcjLng] 为已转换的 GCJ-02 坐标；无传感器值的字段传 JSON null。 */
    fun radarBody(
        deviceId: String,
        gcjLat: Double,
        gcjLng: Double,
        fix: RadarFix,
        radarSignal: String?,
    ): JsonObject = JsonObject().apply {
        addProperty("deviceId", deviceId)
        if (radarSignal != null) addProperty("radarSignal", radarSignal)
        addProperty("latitude", gcjLat)
        addProperty("longitude", gcjLng)
        addProperty("accuracy", fix.accuracy.takeIf { it > 0f } ?: 8f)
        add("altitude", fix.altitude.toJson())
        add("altitudeAccuracy", fix.altitudeAccuracy.toJson())
        add("heading", fix.heading.toJson())
        add("speed", fix.speed.toJson())
    }

    private fun Number?.toJson(): JsonElement = if (this == null) JsonNull.INSTANCE else JsonPrimitive(this)

    // ---------- 提交结果 ----------

    /** 成功判定保持现状（Wave 2 再按真机结果调整）；失败分支按 `error_code` 给出中文提示。 */
    fun interpretAnswer(status: Int, body: JsonObject?, okText: String): AnswerOutcome {
        if (status in 200..299) {
            val st = body?.str("status")
            if (st == null || st == "on_call" || st == "on_call_fine" || st == "late") {
                return AnswerOutcome(true, if (st == "late") "已签到（迟到）" else okText)
            }
        }
        val errCode = body?.str("error_code") ?: body?.str("errorCode")
        val msg = body?.str("message")
        return AnswerOutcome(false, Fmt.explainRollcallError(status, errCode, msg))
    }

    // ---------- 蓝牙要求 ----------

    /**
     * 结合列表值与 `/lite` 结果得到本场的蓝牙要求：
     * - `/lite` 读取成功：以其 `use_beacon` 为准（字段缺失时退回列表值，再退回 false）；
     * - `/lite` 因非会话错误失败（[liteFailed]）：严格保留列表三态，列表也未提供时返回 null（未知）。
     */
    fun resolveUseBeacon(listValue: Boolean?, liteValue: Boolean?, liteFailed: Boolean): Boolean? =
        if (liteFailed) listValue else liteValue ?: listValue ?: false

    /**
     * 雷达弹窗中的实时蓝牙要求：列表值取「打开时快照」与「列表最新条目」按 true > false > null 合并，
     * 再结合 `/lite` 状态（成功 → 以详情为准；失败 → 按列表三态回退；进行中 → 暂用列表值，提交另由 loading 守卫拦截）。
     * 结果只取决于当前输入，与列表补回和 `/lite` 返回的先后顺序无关。
     */
    fun resolveSheetUseBeacon(
        openedListValue: Boolean?,
        latestListValue: Boolean?,
        liteSucceeded: Boolean,
        liteValue: Boolean?,
        liteFailed: Boolean,
    ): Boolean? {
        val list = mergeUseBeacon(openedListValue, latestListValue)
        return when {
            liteSucceeded -> resolveUseBeacon(list, liteValue, liteFailed = false)
            liteFailed -> resolveUseBeacon(list, null, liteFailed = true)
            else -> list
        }
    }

    /** 提交前守卫与 `radarSignal` 签名生成共用的同一条件。 */
    fun effectiveUseBeacon(resolvedUseBeacon: Boolean?, manualBluetoothEnabled: Boolean): Boolean =
        resolvedUseBeacon == true || (resolvedUseBeacon == null && manualBluetoothEnabled)

    /** 需要蓝牙签名但 userId 无效时返回阻止原因；不需要蓝牙时不受 userId 限制。 */
    fun radarSubmitBlockReason(effectiveUseBeacon: Boolean, userId: Long): String? =
        if (effectiveUseBeacon && userId <= 0L) "本场需要蓝牙签名，但未读取到有效的用户 ID，请重新登录后再试" else null

    /**
     * 雷达提交按钮是否可用：`/lite` 详情请求进行中（首次或重试）时一律禁用，
     * 不论列表 `use_beacon` 是 null 还是 false，避免 `/lite` 晚到把 false 改成 true 时发出缺少 `radarSignal` 的请求。
     */
    fun radarReadyToSubmit(
        busy: Boolean,
        hasLocation: Boolean,
        detailLoading: Boolean,
        effectiveUseBeacon: Boolean,
        hasBeaconHit: Boolean,
    ): Boolean = !busy && hasLocation && !detailLoading && (!effectiveUseBeacon || hasBeaconHit)

    /**
     * Android 12+ 雷达签到当前还缺的权限；定位权限优先，蓝牙权限仅在 [needBeacon] 时才需要。
     * API 31 以下蓝牙扫描依赖精确定位权限。
     */
    fun missingRadarPermissions(
        sdkInt: Int,
        hasLocation: Boolean,
        needBeacon: Boolean,
        hasBeaconPermission: Boolean,
    ): List<String> = buildList {
        if (!hasLocation) {
            add("android.permission.ACCESS_FINE_LOCATION")
            add("android.permission.ACCESS_COARSE_LOCATION")
        }
        if (needBeacon && !hasBeaconPermission) {
            add(if (sdkInt >= 31) "android.permission.BLUETOOTH_SCAN" else "android.permission.ACCESS_FINE_LOCATION")
        }
    }.distinct()

    /**
     * 本轮刷新中需要提示「新点名」的条目：只针对不在本轮开始前基线 [baselineLiveIds]、
     * 且本轮尚未提示过（[notifiedInRound]）的进行中点名。分批回调多次调用也不会重复提示。
     */
    fun newLiveRollcalls(
        next: List<RollcallItem>,
        baselineLiveIds: Set<Long>,
        notifiedInRound: Set<Long>,
    ): List<RollcallItem> = next.filter {
        Fmt.attendanceBucket(it) == Fmt.AttendanceBucket.IN_PROGRESS &&
            it.id !in baselineLiveIds && it.id !in notifiedInRound
    }

    /**
     * 需要弹「新点名」提示的条目：[wasLoadedBeforeRound] 为 false（此前从未成功加载过列表）时不提示，
     * 首次成功加载无论空还是非空都只作为基线；此后每轮只对新出现且本轮未提示过的进行中点名提示一次。
     */
    fun rollcallNotices(
        next: List<RollcallItem>,
        wasLoadedBeforeRound: Boolean,
        baselineLiveIds: Set<Long>,
        notifiedInRound: Set<Long>,
    ): List<RollcallItem> =
        if (!wasLoadedBeforeRound) emptyList() else newLiveRollcalls(next, baselineLiveIds, notifiedInRound)

    fun liveIds(items: List<RollcallItem>): Set<Long> =
        items.filter { Fmt.attendanceBucket(it) == Fmt.AttendanceBucket.IN_PROGRESS }.map { it.id }.toSet()

    // ---------- JSON 小工具 ----------

    internal fun JsonObject.str(key: String): String? =
        get(key)?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString

    internal fun JsonObject.lng(key: String): Long =
        get(key)?.takeIf { !it.isJsonNull && it.isJsonPrimitive }
            ?.let { runCatching { it.asLong }.getOrNull() } ?: 0L

    /** 布尔字段：缺失 / null / 无法识别 → null；兼容 "true" / "false" 字符串与 0 / 1。 */
    internal fun JsonObject.boolOrNull(key: String): Boolean? {
        val el = get(key) ?: return null
        if (el.isJsonNull || !el.isJsonPrimitive) return null
        val p = el.asJsonPrimitive
        return when {
            p.isBoolean -> p.asBoolean
            p.isNumber -> p.asDouble != 0.0
            p.isString -> when (p.asString.trim().lowercase()) {
                "true", "1" -> true
                "false", "0" -> false
                else -> null
            }
            else -> null
        }
    }
}
