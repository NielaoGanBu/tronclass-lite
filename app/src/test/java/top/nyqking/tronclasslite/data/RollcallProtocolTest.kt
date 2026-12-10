package top.nyqking.tronclasslite.data

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RollcallProtocolTest {
    private fun obj(json: String): JsonObject = JsonParser.parseString(json).asJsonObject

    // ---------- 类型兜底 ----------

    @Test
    fun ongoingKindFollowsOriginalOrder() {
        assertEquals(RollcallKind.RADAR, RollcallProtocol.ongoingKind(obj("""{"is_radar":true,"is_number":true}""")))
        assertEquals(RollcallKind.NUMBER, RollcallProtocol.ongoingKind(obj("""{"is_radar":false,"is_number":true}""")))
        assertEquals(RollcallKind.SELF_REGISTRATION, RollcallProtocol.ongoingKind(obj("""{"type":"self_registration"}""")))
        // 缺少 type 的点名一律按二维码处理，不再落入 UNKNOWN
        assertEquals(RollcallKind.QR, RollcallProtocol.ongoingKind(obj("""{}""")))
        assertEquals(RollcallKind.QR, RollcallProtocol.ongoingKind(obj("""{"type":"another"}""")))
        assertEquals(RollcallKind.QR, RollcallProtocol.ongoingKind(obj("""{"source":"manual"}""")))
        assertEquals(RollcallKind.QR, RollcallProtocol.ongoingKind(obj("""{"is_radar":null,"type":null}""")))
    }

    @Test
    fun historyKindOnlyUsesManualForSourceManual() {
        assertEquals(RollcallKind.MANUAL, RollcallProtocol.historyKind(obj("""{"source":"manual","is_radar":true}""")))
        assertEquals(RollcallKind.QR, RollcallProtocol.historyKind(obj("""{"type":"another"}""")))
        assertEquals(RollcallKind.RADAR, RollcallProtocol.historyKind(obj("""{"source":"radar"}""")))
        assertEquals(RollcallKind.NUMBER, RollcallProtocol.historyKind(obj("""{"is_number":true}""")))
        assertEquals(RollcallKind.SELF_REGISTRATION, RollcallProtocol.historyKind(obj("""{"source":"self_registration"}""")))
        assertEquals(RollcallKind.QR, RollcallProtocol.historyKind(obj("""{}""")))
    }

    @Test
    fun globalListItemWithoutTypeIsQr() {
        val item = RollcallProtocol.parseOngoingRadar(obj("""{"rollcall_id":10,"course_id":3}"""), mapOf(3L to "高数"))
        assertEquals(RollcallKind.QR, item.kind)
        assertEquals("高数", item.courseName)
        assertEquals(Fmt.AttendanceBucket.IN_PROGRESS, Fmt.attendanceBucket(item))
    }

    @Test
    fun courseHistoryManualVsOngoing() {
        val raw = obj("""{"id":5,"source":"manual","rollcall_status":"finished","status":"on_call"}""")
        assertEquals(RollcallKind.MANUAL, RollcallProtocol.parseRollcall(raw, 1, "c").kind)
        assertEquals(RollcallKind.QR, RollcallProtocol.parseRollcall(raw, 1, "c", ongoing = true).kind)
    }

    // ---------- use_beacon 三态 ----------

    @Test
    fun useBeaconTriStateFromRawJson() {
        val base = """"rollcall_id":1,"course_id":2,"is_radar":true"""
        val names = emptyMap<Long, String>()
        assertEquals(true, RollcallProtocol.parseOngoingRadar(obj("{$base,\"use_beacon\":true}"), names).useBeacon)
        assertEquals(false, RollcallProtocol.parseOngoingRadar(obj("{$base,\"use_beacon\":false}"), names).useBeacon)
        assertNull(RollcallProtocol.parseOngoingRadar(obj("{$base}"), names).useBeacon)
        assertNull(RollcallProtocol.parseOngoingRadar(obj("{$base,\"use_beacon\":null}"), names).useBeacon)

        assertEquals(true, RollcallProtocol.parseRollcall(obj("{$base,\"use_beacon\":true}"), 2, "c").useBeacon)
        assertEquals(false, RollcallProtocol.parseRollcall(obj("{$base,\"use_beacon\":false}"), 2, "c").useBeacon)
        assertNull(RollcallProtocol.parseRollcall(obj("{$base}"), 2, "c").useBeacon)
    }

    @Test
    fun mergeUseBeaconPriority() {
        assertEquals(true, RollcallProtocol.mergeUseBeacon(true, false))
        assertEquals(true, RollcallProtocol.mergeUseBeacon(false, true))
        assertEquals(true, RollcallProtocol.mergeUseBeacon(null, true))
        assertEquals(false, RollcallProtocol.mergeUseBeacon(false, null))
        assertEquals(false, RollcallProtocol.mergeUseBeacon(null, false))
        assertNull(RollcallProtocol.mergeUseBeacon(null, null))
    }

    @Test
    fun mergeRollcallKeepsPrimaryAndFillsBlanks() {
        val primary = RollcallItem(id = 1, courseId = 0, courseName = "", kind = RollcallKind.RADAR, status = "in_progress", useBeacon = null)
        val secondary = RollcallItem(
            id = 1, courseId = 9, courseName = "物理", title = "t", kind = RollcallKind.QR,
            status = "absent", startAt = "s", endAt = "e", useBeacon = false, numberCode = "1234",
        )
        val m = RollcallProtocol.mergeRollcall(primary, secondary)
        assertEquals(9L, m.courseId)
        assertEquals("物理", m.courseName)
        assertEquals(RollcallKind.RADAR, m.kind)
        assertEquals("in_progress", m.status)
        assertEquals(false, m.useBeacon)
        assertEquals("1234", m.numberCode)
        assertEquals("s", m.startAt)
    }

    // ---------- /lite 回退与 effectiveUseBeacon ----------

    @Test
    fun resolveUseBeaconWhenLiteSucceeds() {
        assertEquals(true, RollcallProtocol.resolveUseBeacon(listValue = false, liteValue = true, liteFailed = false))
        assertEquals(false, RollcallProtocol.resolveUseBeacon(listValue = true, liteValue = false, liteFailed = false))
        assertEquals(true, RollcallProtocol.resolveUseBeacon(listValue = true, liteValue = null, liteFailed = false))
        assertEquals(false, RollcallProtocol.resolveUseBeacon(listValue = null, liteValue = null, liteFailed = false))
    }

    @Test
    fun resolveUseBeaconWhenLiteFailsKeepsListTriState() {
        // 列表显式 true：保留蓝牙要求，不降级
        assertEquals(true, RollcallProtocol.resolveUseBeacon(listValue = true, liteValue = null, liteFailed = true))
        // 列表显式 false：普通 GPS
        assertEquals(false, RollcallProtocol.resolveUseBeacon(listValue = false, liteValue = null, liteFailed = true))
        // 列表缺失：未知，交给用户选择
        assertNull(RollcallProtocol.resolveUseBeacon(listValue = null, liteValue = null, liteFailed = true))
    }

    @Test
    fun rawJsonThroughLiteTimeoutFallback() {
        // 从原始列表 JSON 开始：{"use_beacon":false} 与 {} 在 /lite 超时后表现不同
        val explicitFalse = RollcallProtocol.parseOngoingRadar(obj("""{"rollcall_id":1,"is_radar":true,"use_beacon":false}"""), emptyMap())
        val missing = RollcallProtocol.parseOngoingRadar(obj("""{"rollcall_id":1,"is_radar":true}"""), emptyMap())
        val r1 = RollcallProtocol.resolveUseBeacon(explicitFalse.useBeacon, null, liteFailed = true)
        val r2 = RollcallProtocol.resolveUseBeacon(missing.useBeacon, null, liteFailed = true)
        assertEquals(false, r1)
        assertFalse(RollcallProtocol.effectiveUseBeacon(r1, manualBluetoothEnabled = false))
        assertNull(r2)
    }

    @Test
    fun effectiveUseBeaconTable() {
        assertTrue(RollcallProtocol.effectiveUseBeacon(true, false))
        assertTrue(RollcallProtocol.effectiveUseBeacon(true, true))
        assertFalse(RollcallProtocol.effectiveUseBeacon(false, true))
        assertFalse(RollcallProtocol.effectiveUseBeacon(false, false))
        assertTrue(RollcallProtocol.effectiveUseBeacon(null, true))
        assertFalse(RollcallProtocol.effectiveUseBeacon(null, false))
    }

    @Test
    fun userIdGuardOnlyAppliesWhenBeaconIsEffective() {
        assertNotNull(RollcallProtocol.radarSubmitBlockReason(effectiveUseBeacon = true, userId = 0))
        assertNotNull(RollcallProtocol.radarSubmitBlockReason(effectiveUseBeacon = true, userId = -1))
        assertNull(RollcallProtocol.radarSubmitBlockReason(effectiveUseBeacon = true, userId = 42))
        assertNull(RollcallProtocol.radarSubmitBlockReason(effectiveUseBeacon = false, userId = 0))
        // useBeacon 未知 + 手动开启蓝牙 → 同样受 userId 守卫
        val eff = RollcallProtocol.effectiveUseBeacon(null, manualBluetoothEnabled = true)
        assertNotNull(RollcallProtocol.radarSubmitBlockReason(eff, userId = 0))
        // useBeacon 未知 + 按普通 GPS 提交 → 不受限制
        val gps = RollcallProtocol.effectiveUseBeacon(null, manualBluetoothEnabled = false)
        assertNull(RollcallProtocol.radarSubmitBlockReason(gps, userId = 0))
    }

    // ---------- 请求体 ----------

    @Test
    fun numberBodyContainsDeviceIdAndCode() {
        val b = RollcallProtocol.numberBody("dev-uuid", " 1234 ")
        assertEquals(obj("""{"deviceId":"dev-uuid","numberCode":"1234"}"""), b)
    }

    @Test
    fun selfBodyContainsDeviceId() {
        assertEquals(obj("""{"deviceId":"dev-uuid"}"""), RollcallProtocol.selfBody("dev-uuid"))
    }

    @Test
    fun qrBodyKeepsDataType() {
        val s = RollcallProtocol.qrBody(JsonParser.parseString("\"abc\""), "d")
        assertTrue(s.get("data").asJsonPrimitive.isString)
        assertEquals("""{"data":"abc","deviceId":"d"}""", s.toString())
        val o = RollcallProtocol.qrBody(JsonParser.parseString("""{"x":[1]}"""), "d")
        assertEquals("""{"data":{"x":[1]},"deviceId":"d"}""", o.toString())
        val num = RollcallProtocol.qrBody(JsonParser.parseString("12"), "d")
        assertEquals("""{"data":12,"deviceId":"d"}""", num.toString())
    }

    @Test
    fun radarBodySendsNullForMissingSensorValues() {
        val fix = RadarFix(latitude = 30.0, longitude = 120.0, accuracy = 12f)
        val b = RollcallProtocol.radarBody("dev", 30.1, 120.1, fix, radarSignal = null)
        val text = b.toString()
        assertTrue(text, text.contains("\"altitude\":null"))
        assertTrue(text, text.contains("\"altitudeAccuracy\":null"))
        assertTrue(text, text.contains("\"heading\":null"))
        assertTrue(text, text.contains("\"speed\":null"))
        assertFalse(b.has("radarSignal"))
        assertEquals("dev", b.get("deviceId").asString)
        assertEquals(12.0, b.get("accuracy").asDouble, 1e-6)
    }

    @Test
    fun radarBodySendsRealSensorValues() {
        val fix = RadarFix(30.0, 120.0, 5f, altitude = 12.5, altitudeAccuracy = 3f, heading = 90f, speed = 1.5f)
        val b = RollcallProtocol.radarBody("dev", 30.1, 120.1, fix, radarSignal = "md5,123")
        assertEquals(12.5, b.get("altitude").asDouble, 1e-9)
        assertEquals(3.0, b.get("altitudeAccuracy").asDouble, 1e-9)
        assertEquals(90.0, b.get("heading").asDouble, 1e-9)
        assertEquals(1.5, b.get("speed").asDouble, 1e-9)
        assertEquals("md5,123", b.get("radarSignal").asString)
        assertEquals(30.1, b.get("latitude").asDouble, 1e-9)
    }

    @Test
    fun radarSignalFormat() {
        val sig = GeoCrypto.radarSignalOf("msg", "dev", 7L, 1000L)
        assertEquals(GeoCrypto.md5Hex("msgdev71000") + ",1000", sig)
    }

    // ---------- error_code 映射 ----------

    private fun fail(status: Int, json: String?) =
        RollcallProtocol.interpretAnswer(status, json?.let { obj(it) }, "ok")

    @Test
    fun knownErrorCodesMapToSpecificMessages() {
        val cases = mapOf(
            "NUMBER_ROLLCALL_WRONG_NUMBER_CODE" to "口令",
            "ROLLCALL_DEVICE_ALREADY_IN_USE" to "设备",
            "ROLLCALL_RADAR_OUT_OF_SCOPE" to "范围",
            "RADAR_ROLLCALL_POSITION_INVALID" to "定位",
            "ROLLCALL_BEACON_NONCE_INVALID" to "蓝牙",
            "RADAR_SIGNAL_INVALID_NO_SIGNAL" to "蓝牙",
            "RADAR_SIGNAL_INVALID_TIMESTAMP" to "时间",
            "RADAR_DEVICE_ID_INVALID" to "设备标识",
        )
        for ((code, keyword) in cases) {
            val out = fail(400, """{"error_code":"$code"}""")
            assertFalse(out.ok)
            assertTrue("$code -> ${out.message}", out.message.contains(keyword))
            if (code != "NUMBER_ROLLCALL_WRONG_NUMBER_CODE") {
                assertFalse("$code -> ${out.message}", out.message.contains("口令"))
            }
        }
    }

    @Test
    fun unknown400IsNotReportedAsWrongCode() {
        val withMsg = fail(400, """{"error_code":"SOMETHING_NEW","message":"服务端提示"}""")
        assertFalse(withMsg.ok)
        assertEquals("服务端提示", withMsg.message)
        val bare = fail(400, null)
        assertFalse(bare.ok)
        assertFalse(bare.message.contains("口令"))
        assertEquals("签到失败（HTTP 400）", bare.message)
    }

    @Test
    fun successRulesUnchanged() {
        assertTrue(fail(200, """{"status":"on_call"}""").ok)
        assertTrue(fail(200, null).ok)
        assertEquals("已签到（迟到）", fail(200, """{"status":"late"}""").message)
    }

    // ---------- /lite 进行中禁止抢先提交 ----------

    private fun ready(resolved: Boolean?, loading: Boolean, manual: Boolean = false, hit: Boolean = false) =
        RollcallProtocol.radarReadyToSubmit(
            busy = false,
            hasLocation = true,
            detailLoading = loading,
            effectiveUseBeacon = RollcallProtocol.effectiveUseBeacon(resolved, manual),
            hasBeaconHit = hit,
        )

    @Test
    fun radarSubmitBlockedWhileLiteLoadingEvenIfListSaysFalse() {
        val listValue: Boolean? = false
        // 首次 /lite 请求中：列表显式 false 也禁止提交
        assertFalse(ready(listValue, loading = true))
        assertFalse(ready(null, loading = true))
        assertFalse(ready(true, loading = true, hit = true))
        // /lite 返回 true：要求蓝牙，未收到广播时不能提交
        val afterTrue = RollcallProtocol.resolveUseBeacon(listValue, liteValue = true, liteFailed = false)
        assertFalse(ready(afterTrue, loading = false))
        assertTrue(ready(afterTrue, loading = false, hit = true))
        // /lite 失败：回退为列表 false，开放普通 GPS 提交
        val afterFail = RollcallProtocol.resolveUseBeacon(listValue, liteValue = null, liteFailed = true)
        assertTrue(ready(afterFail, loading = false))
        // 重试期间再次进入 loading：同样禁止
        assertFalse(ready(afterFail, loading = true))
    }

    @Test
    fun radarSubmitOtherPreconditions() {
        assertFalse(
            RollcallProtocol.radarReadyToSubmit(busy = true, hasLocation = true, detailLoading = false, effectiveUseBeacon = false, hasBeaconHit = false),
        )
        assertFalse(
            RollcallProtocol.radarReadyToSubmit(busy = false, hasLocation = false, detailLoading = false, effectiveUseBeacon = false, hasBeaconHit = false),
        )
    }

    // ---------- 权限补申请 ----------

    @Test
    fun missingRadarPermissionsFollowsLatestBeaconRequirement() {
        // 定位未获批、尚不知道需要蓝牙：只申请定位
        assertEquals(
            listOf("android.permission.ACCESS_FINE_LOCATION", "android.permission.ACCESS_COARSE_LOCATION"),
            RollcallProtocol.missingRadarPermissions(33, hasLocation = false, needBeacon = false, hasBeaconPermission = false),
        )
        // 定位已获批、/lite 期间得知需要蓝牙：Android 12+ 补申请 BLUETOOTH_SCAN
        assertEquals(
            listOf("android.permission.BLUETOOTH_SCAN"),
            RollcallProtocol.missingRadarPermissions(33, hasLocation = true, needBeacon = true, hasBeaconPermission = false),
        )
        assertTrue(RollcallProtocol.missingRadarPermissions(33, hasLocation = true, needBeacon = true, hasBeaconPermission = true).isEmpty())
        // Android 11 及以下：蓝牙扫描依赖精确定位，去重
        assertEquals(
            listOf("android.permission.ACCESS_FINE_LOCATION", "android.permission.ACCESS_COARSE_LOCATION"),
            RollcallProtocol.missingRadarPermissions(30, hasLocation = false, needBeacon = true, hasBeaconPermission = false),
        )
    }

    // ---------- 雷达弹窗：列表补回 use_beacon 与 /lite 失败的时序 ----------

    @Test
    fun sheetPicksUpLateListUseBeaconTrueRegardlessOfOrder() {
        val opened: Boolean? = null
        // 顺序一：列表先补回 true（/lite 仍在请求），再 /lite 失败
        val step1 = RollcallProtocol.resolveSheetUseBeacon(opened, latestListValue = true, liteSucceeded = false, liteValue = null, liteFailed = false)
        assertEquals(true, step1)
        assertFalse(ready(step1, loading = true, hit = true))
        val final1 = RollcallProtocol.resolveSheetUseBeacon(opened, latestListValue = true, liteSucceeded = false, liteValue = null, liteFailed = true)
        // 顺序二：/lite 先失败（此时未知），列表随后补回 true
        val mid2 = RollcallProtocol.resolveSheetUseBeacon(opened, latestListValue = null, liteSucceeded = false, liteValue = null, liteFailed = true)
        assertNull(mid2)
        val final2 = RollcallProtocol.resolveSheetUseBeacon(opened, latestListValue = true, liteSucceeded = false, liteValue = null, liteFailed = true)
        for (final in listOf(final1, final2)) {
            assertEquals(true, final)
            assertTrue(RollcallProtocol.effectiveUseBeacon(final, manualBluetoothEnabled = false))
            // 未收到教室广播前禁止提交
            assertFalse(ready(final, loading = false, hit = false))
            assertTrue(ready(final, loading = false, hit = true))
        }
    }

    @Test
    fun sheetListValueMergeDoesNotLetMissingFieldOverrideExplicitValue() {
        // 打开时显式 true，之后列表临时缺字段：仍需蓝牙
        assertEquals(true, RollcallProtocol.resolveSheetUseBeacon(true, null, false, null, liteFailed = true))
        // 打开时 false，后续列表补回 true：true 优先
        assertEquals(true, RollcallProtocol.resolveSheetUseBeacon(false, true, false, null, liteFailed = true))
        // /lite 成功时以详情为准
        assertEquals(false, RollcallProtocol.resolveSheetUseBeacon(null, true, liteSucceeded = true, liteValue = false, liteFailed = false))
        assertEquals(true, RollcallProtocol.resolveSheetUseBeacon(null, true, liteSucceeded = true, liteValue = null, liteFailed = false))
    }

    // ---------- 弹窗已确认的 use_beacon 不会被后续缺字段的轮询退回 null ----------

    @Test
    fun sheetKeepsConfirmedBeaconRequirementAcrossLaterMissingField() {
        // 模拟弹窗：observed 为本次会话已观测到的列表显式值（与 RollcallScreen 相同的单调合并）
        var observed: Boolean? = null // 打开时列表缺字段
        var liteFailed = false
        var liteLoading = true
        fun step(latestList: Boolean?): Boolean? {
            observed = RollcallProtocol.mergeUseBeacon(observed, latestList)
            return RollcallProtocol.resolveSheetUseBeacon(observed, latestList, liteSucceeded = false, liteValue = null, liteFailed = liteFailed)
        }
        fun canSubmitWithoutBeacon(resolved: Boolean?) = ready(resolved, loading = liteLoading, hit = false)

        // 1) 列表缺字段，/lite 请求中
        var r = step(null)
        assertNull(r)
        assertFalse(canSubmitWithoutBeacon(r))
        // 2) /lite 超时失败：未知，尚无蓝牙要求
        liteLoading = false
        liteFailed = true
        r = step(null)
        assertNull(r)
        // 3) 逐课补回 use_beacon = true：需要蓝牙，无广播时禁止提交
        r = step(true)
        assertEquals(true, r)
        assertFalse(canSubmitWithoutBeacon(r))
        // 4) 下一轮主接口再次缺字段：仍保持需要蓝牙，绝不退回 null
        r = step(null)
        assertEquals(true, r)
        assertFalse(canSubmitWithoutBeacon(r))
        // 5) 再后续轮询依旧缺字段
        r = step(null)
        assertEquals(true, r)
        assertFalse(canSubmitWithoutBeacon(r))
        // /lite 成功返回显式值时以 /lite 为准
        assertEquals(false, RollcallProtocol.resolveSheetUseBeacon(observed, null, liteSucceeded = true, liteValue = false, liteFailed = false))
    }

    @Test
    fun qrBodyDistinguishesExplicitNullDataFromMissing() {
        val explicitNull = QrRollcallParser.parse("""{"rollcallId":5,"data":null}""")!!
        val missing = QrRollcallParser.parse("""{"rollcallId":5}""")!!
        assertEquals("""{"data":null,"deviceId":"d"}""", RollcallProtocol.qrBody(explicitNull.data, "d").toString())
        assertEquals("""{"deviceId":"d"}""", RollcallProtocol.qrBody(missing.data, "d").toString())
    }
}
