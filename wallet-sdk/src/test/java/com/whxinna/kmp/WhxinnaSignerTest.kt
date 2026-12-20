package com.whxinna.kmp

import com.whxinna.kmp.crypto.WhxinnaSigner
import com.whxinna.kmp.model.DeviceInfo
import com.whxinna.kmp.model.ProjectInfo
import com.whxinna.kmp.model.WhxinnaSession
import com.whxinna.kmp.network.WhxinnaApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WhxinnaSignerTest {

    @Test
    fun testExactMd5VectorFromProtocolDoc() {
        val params = mapOf(
            "noncestr" to "A1b2C3d4E5f6G7h8",
            "timestamp" to "1700000000",
            "phone" to "13800138000"
        )
        val sign = WhxinnaSigner.getSign(params, WhxinnaSigner.PLATFORM_SECRET)
        assertEquals("1206758F972128E98156CE44E69FD9F3", sign)
    }

    @Test
    fun testCheckSignValidAndInvalid() {
        val secret = "test_project_secret_123"
        val payloadWithoutSign = buildJsonObject {
            put("result", true)
            put("timestamp", 1700000123)
            put("data", "eyJvayI6dHJ1ZX0=")
        }
        val expectedSign = WhxinnaSigner.getSignFromJson(payloadWithoutSign, secret)
        val validResp = JsonObject(payloadWithoutSign + ("sign" to JsonPrimitive(expectedSign)))
        assertTrue(WhxinnaSigner.checkSign(validResp, secret))

        val tamperedResp = JsonObject(payloadWithoutSign + ("sign" to JsonPrimitive("00000000000000000000000000000000")))
        assertFalse(WhxinnaSigner.checkSign(tamperedResp, secret))
    }

    @Test
    fun testSessionSecretOverridesAppSecret() {
        val both = ProjectInfo(
            serverAddr = "https://school.whxinna.com///",
            appSecret = "legacy_app_secret",
            sessionSecret = "active_session_secret"
        )
        assertEquals("active_session_secret", both.effectiveSecretKey)
        assertEquals("https://school.whxinna.com", both.effectiveServerAddr)

        val appOnly = ProjectInfo(
            address = " https://school2.whxinna.com/ ",
            appSecret = "legacy_app_secret",
            sessionSecret = ""
        )
        assertEquals("legacy_app_secret", appOnly.effectiveSecretKey)
        assertEquals("https://school2.whxinna.com", appOnly.effectiveServerAddr)
    }

    @Test
    fun testLegacySessionJsonIgnoresRemovedFields() {
        val legacyJson = """{"platform_token":"tok_123","is_demo_mode":false,"user_info":{"id":"u1","phone":"13800138000"},"project_info":{"server_addr":"https://s.whxinna.com"}}"""
        val session = WhxinnaApi.sharedJson.decodeFromString<WhxinnaSession>(legacyJson)
        assertTrue(session.isLoggedIn)
        assertTrue(session.hasProject)
        assertEquals("tok_123", session.platformToken)
    }

    @Test
    fun testCheckSignWithFullRealEnvelopeFields() {
        val secret = "session_secret_987654"
        val envelopeWithoutSign = buildJsonObject {
            put("result", true)
            put("msg", "")
            put("err_msg", JsonNull)
            put("data", "eyJyb3dzIjpbXX0=")
            put("noncestr", "AbCdEf1234567890")
            put("timestamp", 1700000999)
        }
        val qs = WhxinnaSigner.toQueryStringFromJson(envelopeWithoutSign)
        assertEquals("data=eyJyb3dzIjpbXX0=&noncestr=AbCdEf1234567890&result=true&timestamp=1700000999", qs)

        val expectedSign = WhxinnaSigner.getSignFromJson(envelopeWithoutSign, secret)
        val fullEnvelope = JsonObject(envelopeWithoutSign + ("sign" to JsonPrimitive(expectedSign)))
        assertTrue(WhxinnaSigner.checkSign(fullEnvelope, secret))
    }

    @Test
    fun testDeviceNetTypeAndBleModeDetection() {
        val dualModeNetPrimary = DeviceInfo(
            deviceId = "d1",
            netType = 1,
            netModule = "1,4",
            bleMac = "AA:BB:CC:DD:EE:FF"
        )
        assertFalse(dualModeNetPrimary.isBleDevice)
        assertEquals(1, dualModeNetPrimary.preferredConsumeNetType)

        val pureBle = DeviceInfo(
            deviceId = "d2",
            netType = 4,
            netModule = "4",
            bleMac = "AA:BB:CC:DD:EE:FF"
        )
        assertTrue(pureBle.isBleDevice)
        assertEquals(4, pureBle.preferredConsumeNetType)

        val dualModeBlePrimaryPrefersNetwork = DeviceInfo(
            deviceId = "d3",
            netType = 4,
            netModule = "1,4",
            bleMac = "AA:BB:CC:DD:EE:FF"
        )
        assertFalse(dualModeBlePrimaryPrefersNetwork.isBleDevice)
        assertEquals(1, dualModeBlePrimaryPrefersNetwork.preferredConsumeNetType)
    }

    @Test
    fun testBase64UrlUtf8RoundTripChineseAndJson() {
        val original = buildJsonObject {
            put("school", "武汉新纳高校·东区公寓")
            put("isAlipayAppExist", false)
            put("room", "101 淋浴间 #1")
        }
        val encoded = WhxinnaSigner.encodeObjectParam(original)
        assertFalse(encoded.contains('+'), "URL-safe base64 must not contain '+'")
        assertFalse(encoded.contains('/'), "URL-safe base64 must not contain '/'")

        val decodedElement = WhxinnaSigner.decodeData(encoded)
        val decodedObj = decodedElement.jsonObject
        assertEquals("武汉新纳高校·东区公寓", decodedObj["school"]?.jsonPrimitive?.content)
        assertEquals("false", decodedObj["isAlipayAppExist"]?.jsonPrimitive?.content)
        assertEquals("101 淋浴间 #1", decodedObj["room"]?.jsonPrimitive?.content)

        val unpadded = encoded.trimEnd('=')
        val decodedUnpadded = Json.parseToJsonElement(WhxinnaSigner.decodeBase64UrlUtf8(unpadded)).jsonObject
        assertEquals(original, decodedUnpadded)
    }

    @Test
    fun testConsumeOrderLifecycleFixturesCreatePollEndFinish() {
        val api = WhxinnaApi()

        // 1. Minimal create_order response (only order_id + prepare_id)
        val createJson = buildJsonObject {
            put("order_id", "ORD202612060001")
            put("prepare_id", "PREP001")
        }
        val created = api.parseConsumeOrder(
            obj = createJson,
            fallbackDeviceId = "DEV8801",
            fallbackNetType = 1
        )
        assertEquals("ORD202612060001", created.orderId)
        assertEquals("DEV8801", created.deviceId)
        assertEquals(1, created.netType)
        assertFalse(created.isConsuming) // status is empty until server confirms "consuming"

        // 2. Poll record (consuming) from /webapi/v1/staff/get_bill_detail_by_id
        val consumingJson = buildJsonObject {
            put("order_id", "ORD202612060001")
            put("device_id", "DEV8801")
            put("device_name", "东一舍101-1号花洒")
            put("consume_type", "bath")
            put("status", "consuming")
            put("net_type", 1)
            put("pay_channel", 2)
            put("pay_money", "0.00")
            put("create_at", "2026-12-06 10:00:00")
            put("process_log", "10:00:00 设备已开启")
        }
        val consuming = api.parseConsumeOrder(consumingJson)
        assertTrue(consuming.isConsuming)
        assertFalse(consuming.isTerminal)
        assertEquals("DEV8801", consuming.deviceId)
        assertEquals(1, consuming.netType)
        assertEquals(2, consuming.payChannel)
        assertEquals("2026-12-06 10:00:00", consuming.effectiveCreateAt)
        assertEquals("10:00:00 设备已开启", consuming.processLog)

        // 3. Remote end response + finished record
        val finishedJson = buildJsonObject {
            put("order_id", "ORD202612060001")
            put("device_id", "DEV8801")
            put("status", "finished")
            put("net_type", 1)
            put("pay_money", "2.45")
            put("create_at", "2026-12-06 10:00:00")
            put("end_time", "2026-12-06 10:12:15")
            put("process_log", "10:00:00 设备已开启;10:12:15 远程结束成功")
        }
        val finished = api.parseConsumeOrder(finishedJson)
        assertFalse(finished.isConsuming)
        assertTrue(finished.isTerminal)
        assertEquals(245, finished.payMoneyFen)
        assertEquals(245, finished.effectivePayMoneyFen)
        assertEquals("2026-12-06 10:12:15", finished.endTime)
    }

    @Test
    fun testWithholdStatusParsing() {
        val api = WhxinnaApi()
        val raw = buildJsonObject {
            put("alipay", buildJsonObject { put("status", 1) })
            put("wechat", buildJsonObject { put("status", 0) })
            put("wx_payscore", buildJsonObject { put("status", 1) })
            put("branch_card", buildJsonObject {
                put("status", 1)
                put("agreement_no", "AGR2026120699")
            })
        }
        val info = api.parseWithholdStatus(raw)
        assertTrue(info.isAlipaySigned)
        assertFalse(info.isWechatSigned)
        assertTrue(info.isBranchCardSigned)
        assertTrue(info.isWxPayScoreSigned)
        assertEquals("AGR2026120699", info.agreementNo)
    }

    @Test
    fun testOauthObjectParamEncodingAndRechargeParsing() {
        val signed = WhxinnaSigner.signRequestParams(
            rawParams = mapOf(
                "systemInfo" to buildJsonObject {
                    put("appVersion", "3.11.46")
                    put("systemType", "android")
                },
                "authInfo" to buildJsonObject {
                    put("auth_code", "AUTH_CODE_123")
                    put("oauth_type", "alipay_app")
                    put("sign_type", "RSA")
                },
                "app_version" to "3.11.46"
            ),
            secretKey = WhxinnaSigner.PLATFORM_SECRET,
            timestamp = "1700000000",
            nonceStr = "A1b2C3d4E5f6G7h8"
        )
        assertTrue(signed.containsKey("base64_systemInfo"))
        assertTrue(signed.containsKey("base64_authInfo"))
        assertFalse(signed.containsKey("systemInfo"))
        assertFalse(signed.containsKey("authInfo"))
        assertEquals("3.11.46", signed["app_version"])
        assertTrue(signed["sign"].orEmpty().length == 32)

        val api = WhxinnaApi()
        val quota = api.parseRechargeQuotaItem(buildJsonObject {
            put("id", "q-50")
            put("quota", 50.0)
            put("gift", 2.0)
        })
        assertEquals(50.0, quota.quotaYuan)
        assertEquals(2.0, quota.giftYuan)
        assertFalse(quota.isCustom)

        val customQuota = api.parseRechargeQuotaItem(buildJsonObject {
            put("id", "00000000-0000-0000-0000-000000000000")
            put("quota", 10.0)
        })
        assertTrue(customQuota.isCustom)

        val order = api.parseRechargeOrderResult(buildJsonObject {
            put("order_id", "RCH2026120601")
            put("out_trade_no", "OUT2026120601")
            put("order_content", "alipay_sdk=alipay-sdk-java&app_id=2021001155694496")
        })
        assertEquals("RCH2026120601", order.orderId)
        assertEquals("OUT2026120601", order.outTradeNo)
        assertTrue(order.orderContent.contains("alipay_sdk="))

        val status = api.parseRechargeOrderStatus(buildJsonObject {
            put("out_trade_no", "OUT2026120601")
            put("trade_status", "TRADE_SUCCESS")
            put("recharge_value", "50.00")
        })
        assertTrue(status.isPaid)
        assertEquals(5000, status.rechargeValueFen)

        // Verify H5 string-keyed pay_methods parsing (`index.CHVdo9gn.js`) including extensions.balance
        val balanceMethods = api.parsePayMethodItems(buildJsonObject {
            put("name", "balance")
            put("desc", "余额支付")
            put("consume_mode", 0)
            put("extensions", buildJsonObject {
                put("balance", 2.31)
                put("is_hidden", false)
            })
        })
        assertEquals(1, balanceMethods.size)
        assertEquals("balance", balanceMethods.first().channelCode)
        assertEquals("balance", balanceMethods.first().effectivePayChannel)
        assertEquals("余额支付", balanceMethods.first().name)
        assertEquals(231, balanceMethods.first().balanceFen)

        val alipayWithhold = api.parsePayMethodItems(buildJsonObject {
            put("name", "alipay_withhold")
            put("consume_mode", 5)
        })
        assertEquals("alipay_withhold", alipayWithhold.first().effectivePayChannel)
        assertEquals("支付宝免密支付", alipayWithhold.first().name)
        assertEquals("[1,5,6,16,32,64,80]", WhxinnaApi.DEFAULT_CONSUMING_NET_TYPES)
    }

    @Test
    fun testWaterSupplyTimeStatusTextAndProcessLogs() {
        val devMulti = DeviceInfo(
            deviceId = "DEV10001",
            status = 1,
            consumeStatus = 1,
            waterSupplyTime = """[{"start_time":"2025-10-12T06:00:00","end_time":"2025-10-12T09:30:00"},{"start_time":"17:00","end_time":"23:30"}]"""
        )
        assertEquals("06:00 - 09:30 / 17:00 - 23:30", devMulti.formattedWaterSupplyTime)
        assertEquals("正常", devMulti.statusText)

        val alipaySignUrl = WhxinnaSigner.buildAlipayWithholdSignUrl(
            userId = "u-123",
            pid = "10001",
            phone = "13800138000",
            type = "alipayWithhold"
        )
        assertTrue(alipaySignUrl.startsWith("alipays://platformapi/startapp?appId=2021001155694496&page=/pages/AppPaySign/AppPaySign&query="))
        assertTrue(alipaySignUrl.contains("LaunchType%3DApp"))
        assertTrue(alipaySignUrl.contains("type%3DalipayWithhold"))

        assertEquals("维护", DeviceInfo(status = 6).statusText)
        assertEquals("维修", DeviceInfo(repairStatus = 1).statusText)
        assertEquals("离线", DeviceInfo(status = 3, netType = 1).statusText)
        assertEquals("正常", DeviceInfo(status = 3, netType = 4).statusText)
        assertEquals("占用", DeviceInfo(appointmentStatus = 2).statusText)
        assertEquals("繁忙", DeviceInfo(consumeStatus = 2).statusText)

        val api = WhxinnaApi()
        val order = api.parseConsumeOrder(buildJsonObject {
            put("order_id", "ORD_LOG_1")
            put("status", "consuming")
            put("process_log", "时间:10:01:02,启动状态:启动成功;时间:10:05:10,运行状态:正在运行,剩余时间:15分钟;时间:10:08:00,设备告警:水压偏低")
        })
        val logs = order.parsedProcessLogs
        assertEquals(3, logs.size)
        assertEquals("10:01:02", logs[0].time)
        assertEquals("启动成功", logs[0].status)
        assertFalse(logs[0].isWarning)
        assertEquals("正在运行", logs[1].status)
        assertTrue(logs[1].detail.contains("剩余时间"))
        assertTrue(logs[2].isWarning)
    }
}
