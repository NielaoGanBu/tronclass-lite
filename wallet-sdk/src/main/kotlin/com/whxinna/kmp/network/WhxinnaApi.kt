package com.whxinna.kmp.network

import com.whxinna.kmp.crypto.WhxinnaSigner
import com.whxinna.kmp.model.AgreementRequestResult
import com.whxinna.kmp.model.BleHandshakeResult
import com.whxinna.kmp.model.BleStartResult
import com.whxinna.kmp.model.BuildingItem
import com.whxinna.kmp.model.ChargeRuleInfo
import com.whxinna.kmp.model.ConsumeOrder
import com.whxinna.kmp.model.ContinuePayResult
import com.whxinna.kmp.model.DeviceInfo
import com.whxinna.kmp.model.FloorItem
import com.whxinna.kmp.model.OauthBindingItem
import com.whxinna.kmp.model.PayMethodItem
import com.whxinna.kmp.model.PendingOrderInfo
import com.whxinna.kmp.model.ProjectInfo
import com.whxinna.kmp.model.ProjectItem
import com.whxinna.kmp.model.RechargeOrderResult
import com.whxinna.kmp.model.RechargeOrderStatus
import com.whxinna.kmp.model.RechargeQuotaItem
import com.whxinna.kmp.model.RoomItem
import com.whxinna.kmp.model.StaffCardItem
import com.whxinna.kmp.model.UserInfo
import com.whxinna.kmp.model.UserRelatedDetails
import com.whxinna.kmp.model.WalletInfo
import com.whxinna.kmp.model.WhxinnaApiException
import com.whxinna.kmp.model.WhxinnaSession
import com.whxinna.kmp.model.WithholdStatusInfo
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.math.roundToInt
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import okhttp3.ConnectionPool

class WhxinnaApi(
    private val httpClient: HttpClient = defaultHttpClient(),
    private val platformBaseUrl: String = WhxinnaSigner.PLATFORM_BASE_URL
) {
    private var session: WhxinnaSession? = null

    /** Optional debug logger for live ADB diagnostics (e.g. `Log.i("WhxinnaBath", it)`). */
    var debugLogger: ((String) -> Unit)? = null

    fun currentSession(): WhxinnaSession? = session

    fun updateSession(newSession: WhxinnaSession?) {
        session = newSession
    }

    /** Releases the Ktor client's dispatcher and connection pool when the owning screen is gone. */
    fun close() {
        httpClient.close()
    }

    // =========================================================================
    // Platform APIs (https://pm.whxinna.com, Authorization: <platformToken>)
    // =========================================================================

    suspend fun login(
        phone: String,
        pwd: String,
        code: String = "",
        deviceModel: String = "Android",
        systemVersion: String = "14",
        deviceToken: String = ""
    ): WhxinnaSession {
        val params = linkedMapOf<String, Any?>(
            "phone" to phone,
            "pwd" to pwd,
            "code" to code,
            "appVersion" to "3.11.46",
            "systemType" to "android",
            "deviceModel" to deviceModel,
            "systemVersion" to systemVersion,
            "deviceToken" to deviceToken,
            "user_extends" to buildJsonObject {
                put("isAlipayAppExist", false)
            }
        )
        val data = requestPlatform("/webapi/users/login", params)
        val obj = data as? JsonObject ?: JsonObject(emptyMap())
        val token = obj.str("platform_token", "token")
        val userObj = obj["user_info"] as? JsonObject ?: obj
        val userInfo = parseUserInfo(userObj, fallbackPhone = phone)
        val serverObj = (obj["server_info"] ?: obj["project_info"]) as? JsonObject
        val projectInfo = if (serverObj != null) parseProjectInfo(serverObj) else ProjectInfo()
        val newSession = WhxinnaSession(
            platformToken = token,
            userInfo = userInfo,
            projectInfo = projectInfo
        )
        session = newSession
        return newSession
    }

    suspend fun getLoginCode(phone: String): String {
        val data = requestPlatform(
            path = "/webapi/users/get_login_code",
            params = mapOf("phone" to phone)
        )
        return when (data) {
            is JsonPrimitive -> data.content
            is JsonObject -> data.str("codeImg", "code_img", "svg", "img", "image", "html", "code", "data")
                .ifBlank { data.toString() }
            else -> data.toString()
        }
    }

    suspend fun listProjects(name: String = "", isHide: Int? = null): List<ProjectItem> {
        val params = linkedMapOf<String, Any?>()
        if (name.isNotBlank()) params["name"] = name
        if (isHide != null) params["is_hide"] = isHide
        val data = requestPlatform("/webapi/projects/list", params)
        val arr = extractArray(data, "projects", "rows", "list")
        return arr.mapNotNull { (it as? JsonObject)?.let(::parseProjectItem) }
    }

    suspend fun bindProject(
        phone: String,
        projectId: String,
        referralCode: String = ""
    ): WhxinnaSession {
        val params = linkedMapOf<String, Any?>(
            "phone" to phone,
            "project_id" to projectId
        )
        if (referralCode.isNotBlank()) {
            params["referral_code"] = referralCode
        }
        val data = requestPlatform("/webapi/v2/user/bind_project", params)
        val obj = data as? JsonObject ?: JsonObject(emptyMap())
        val existing = session ?: WhxinnaSession()
        val userObj = obj["user_info"] as? JsonObject
        val mergedUser = if (userObj != null) {
            val parsed = parseUserInfo(userObj, fallbackPhone = phone.ifBlank { existing.userInfo.phone })
            existing.userInfo.copy(
                id = parsed.id.ifBlank { existing.userInfo.id },
                phone = parsed.phone.ifBlank { existing.userInfo.phone },
                name = parsed.name.ifBlank { existing.userInfo.name },
                nickname = parsed.nickname.ifBlank { existing.userInfo.nickname },
                identityCode = parsed.identityCode.ifBlank { existing.userInfo.identityCode },
                staffId = parsed.staffId.ifBlank { existing.userInfo.staffId },
                staffGroupId = parsed.staffGroupId.ifBlank { existing.userInfo.staffGroupId },
                avatar = parsed.avatar.ifBlank { existing.userInfo.avatar },
                gender = if (parsed.gender != 0) parsed.gender else existing.userInfo.gender,
                cardNo = parsed.cardNo.ifBlank { existing.userInfo.cardNo },
                alipayAccount = parsed.alipayAccount.ifBlank { existing.userInfo.alipayAccount },
                alipayAccountRealName = parsed.alipayAccountRealName.ifBlank { existing.userInfo.alipayAccountRealName }
            )
        } else {
            existing.userInfo
        }
        val serverObj = (obj["server_info"] ?: obj["project_info"]) as? JsonObject ?: obj
        val projectInfo = parseProjectInfo(serverObj, fallbackProjectId = projectId)
        val updated = existing.copy(
            userInfo = mergedUser,
            projectInfo = projectInfo
        )
        session = updated
        return updated
    }

    suspend fun historyProjects(
        phone: String,
        pageIndex: Int = 1,
        pageSize: Int = 20
    ): List<ProjectItem> {
        val data = requestPlatform(
            path = "/webapi/users/history_projects",
            params = mapOf(
                "phone" to phone,
                "page_index" to pageIndex,
                "page_size" to pageSize
            )
        )
        val arr = extractArray(data, "projects", "rows", "list")
        return arr.mapNotNull { (it as? JsonObject)?.let(::parseProjectItem) }
    }

    /** Platform OAuth: `GET /webapi/oauth/alipay/auth_info` (`be.alipayAuthInfo`) */
    suspend fun getAlipayAuthInfo(): String {
        val data = requestPlatform("/webapi/oauth/alipay/auth_info", emptyMap())
        return when (data) {
            is JsonPrimitive -> data.content
            is JsonObject -> data.str("auth_info", "info", "data").ifBlank { data.toString() }
            else -> data.toString()
        }
    }

    /** Platform OAuth: `GET /webapi/oauth/remove_auth` (`be.removeAuth`, params: `phone`, `password`, `oauth_type`) */
    suspend fun removeOauth(phone: String, password: String, oauthType: String) {
        requestPlatform(
            path = "/webapi/oauth/remove_auth",
            params = mapOf(
                "phone" to phone,
                "password" to password,
                "oauth_type" to oauthType
            )
        )
    }

    /**
     * Platform OAuth Login (`phone.BndKWr7r.js`): `GET /webapi/oauth/login` (`be.authLogin`).
     * Encodes `systemInfo` & `authInfo` as `base64_systemInfo` & `base64_authInfo`.
     */
    suspend fun oauthLogin(
        authCode: String,
        oauthType: String = "alipay_app",
        deviceModel: String = "Android",
        systemVersion: String = "14",
        deviceToken: String = "",
        appVersion: String = "3.11.46"
    ): WhxinnaSession {
        val params = linkedMapOf<String, Any?>(
            "systemInfo" to buildJsonObject {
                put("appVersion", appVersion)
                put("systemType", "android")
                put("systemVersion", systemVersion)
                put("deviceModel", deviceModel)
                put("deviceToken", deviceToken)
            },
            "authInfo" to buildJsonObject {
                put("auth_code", authCode)
                put("oauth_type", oauthType)
                put("sign_type", "RSA")
            },
            "app_version" to appVersion
        )
        val data = requestPlatform("/webapi/oauth/login", params)
        val obj = data as? JsonObject ?: JsonObject(emptyMap())
        val token = obj.str("platform_token", "token")
        val userObj = obj["user_info"] as? JsonObject ?: obj
        val userInfo = parseUserInfo(userObj)
        val serverObj = (obj["server_info"] ?: obj["project_info"]) as? JsonObject
        val projectInfo = if (serverObj != null) parseProjectInfo(serverObj) else ProjectInfo()
        val newSession = WhxinnaSession(
            platformToken = token,
            userInfo = userInfo,
            projectInfo = projectInfo
        )
        session = newSession
        return newSession
    }

    /** First-time OAuth phone bind SMS code (`authBind.C8PeNJtu.js`): `GET /webapi/oauth/get_auth_code` */
    suspend fun getOauthBindCode(
        phone: String,
        authCode: String,
        oauthType: String = "alipay_app"
    ) {
        val params = linkedMapOf<String, Any?>(
            "phone" to phone,
            "oauth_type" to oauthType
        )
        if (oauthType == "wechat_app") {
            params["openid"] = authCode
        } else {
            params["auth_code"] = authCode
        }
        requestPlatform("/webapi/oauth/get_auth_code", params)
    }

    /** First-time OAuth phone bind by SMS code (`authBind.C8PeNJtu.js`): `GET /webapi/oauth/auth_by_code` */
    suspend fun authBindPhoneByCode(
        phone: String,
        smsCode: String,
        authCode: String,
        password: String = "",
        oauthType: String = "alipay_app",
        deviceModel: String = "Android",
        systemVersion: String = "14",
        deviceToken: String = "",
        appVersion: String = "3.11.46"
    ) {
        val params = linkedMapOf<String, Any?>(
            "systemInfo" to buildJsonObject {
                put("appVersion", appVersion)
                put("systemType", "android")
                put("systemVersion", systemVersion)
                put("deviceModel", deviceModel)
                put("deviceToken", deviceToken)
            },
            "userInfo" to buildJsonObject {
                put("phone", phone)
                if (password.isNotBlank()) put("password", password)
            },
            "authInfo" to buildJsonObject {
                put("auth_code", authCode)
                put("oauth_type", oauthType)
                put("sign_type", "RSA")
            },
            "code" to smsCode
        )
        requestPlatform("/webapi/oauth/auth_by_code", params)
    }

    /** First-time OAuth phone bind by password (`authBind.C8PeNJtu.js`): `GET /webapi/oauth/auth_by_password` */
    suspend fun authBindPhoneByPassword(
        phone: String,
        password: String,
        authCode: String,
        oauthType: String = "alipay_app",
        deviceModel: String = "Android",
        systemVersion: String = "14",
        deviceToken: String = "",
        appVersion: String = "3.11.46"
    ) {
        val params = linkedMapOf<String, Any?>(
            "systemInfo" to buildJsonObject {
                put("appVersion", appVersion)
                put("systemType", "android")
                put("systemVersion", systemVersion)
                put("deviceModel", deviceModel)
                put("deviceToken", deviceToken)
            },
            "userInfo" to buildJsonObject {
                put("phone", phone)
                put("password", password)
            },
            "authInfo" to buildJsonObject {
                put("auth_code", authCode)
                put("oauth_type", oauthType)
                put("sign_type", "RSA")
            }
        )
        requestPlatform("/webapi/oauth/auth_by_password", params)
    }

    /** Platform: `GET /webapi/users/changepwd` (`changePassword.DGtjLAza.js`: `{oldpwd, newpwd, phone}`) */
    suspend fun changePassword(phone: String, oldPwd: String, newPwd: String) {
        requestPlatform(
            path = "/webapi/users/changepwd",
            params = mapOf(
                "phone" to phone,
                "oldpwd" to oldPwd,
                "newpwd" to newPwd
            )
        )
    }

    /** Platform: `GET /webapi/users/edituserinfo` (`info.CREYhnWo.js`) */
    suspend fun editUserInfo(params: Map<String, Any?>) {
        requestPlatform("/webapi/users/edituserinfo", params)
    }

    // =========================================================================
    // Project APIs (serverAddr, auto-inject user_id/identitycode/pid/appid)
    // =========================================================================

    suspend fun listBuildings(): List<BuildingItem> {
        val data = requestProject("/webapi/v1/building/list_onlybuilding", emptyMap())
        val arr = extractArray(data, "rows", "list", "buildings")
        return arr.mapNotNull { (it as? JsonObject)?.let(::parseBuildingItem) }
    }

    suspend fun listFloors(buildingId: String): List<FloorItem> {
        val data = requestProject(
            path = "/webapi/v1/building/list_floors",
            params = mapOf("buildingid" to buildingId)
        )
        val arr = extractArray(data, "rows", "list", "floors")
        return arr.mapNotNull { (it as? JsonObject)?.let { o -> parseFloorItem(o, buildingId) } }
    }

    suspend fun listRooms(floorId: String): List<RoomItem> {
        val data = requestProject(
            path = "/webapi/v1/building/list_rooms",
            params = mapOf("floorid" to floorId)
        )
        val arr = extractArray(data, "rows", "list", "rooms")
        return arr.mapNotNull { (it as? JsonObject)?.let { o -> parseRoomItem(o, floorId) } }
    }

    suspend fun listRoomDevices(
        buildingId: String,
        floorId: String,
        roomId: String,
        type: String = "bath",
        pageIndex: Int = 1,
        pageSize: Int = 20
    ): List<DeviceInfo> {
        val params = linkedMapOf<String, Any?>(
            "building_id" to buildingId,
            "floor_id" to floorId,
            "room_id" to roomId,
            "type" to type,
            "page_index" to pageIndex,
            "page_size" to pageSize
        )
        val data = requestProject("/webapi/v1/device/list_room_device_by_consume_type", params, water = true)
        val arr = extractArray(data, "rows", "list", "devices")
        return arr.mapNotNull { (it as? JsonObject)?.let(::parseDeviceInfo) }
    }

    suspend fun getDeviceById(deviceId: String): DeviceInfo {
        return scopedDevice("/webapi/v1/device/get_by_id", mapOf("id" to deviceId))
    }

    suspend fun getDeviceByMac(mac: String): DeviceInfo {
        return scopedDevice("/webapi/v1/device/get_by_mac", mapOf("mac" to mac))
    }

    /** Only for successful, strict project lookups. Never promote list/cache entries. */
    private suspend fun scopedDevice(path: String, params: Map<String, String>): DeviceInfo {
        val active = session
        // A successful reply without a record means the project does not know this device.
        val obj = requireNotNull(requestProject(path, params, water = true) as? JsonObject)
        check(active != null && active === session)
        val project = active.projectInfo
        // requestProject sends pid/appid even when the device DTO omits them.
        // checkBathScope has already compared every returned identifier.
        val routed = project.serverAppid.isNotBlank() || project.serverId.isNotBlank()
        val echoed = obj.str("project_id", "pid", "appid", "server_appid", "server_id").isNotBlank()
        return parseDeviceInfo(obj).copy(projectConfirmed = routed || echoed)
    }

    /** A cached get_by_id record is not a live acknowledgement. */
    suspend fun refreshDeviceStatus(deviceId: String): DeviceInfo {
        val data = requestProject(
            path = "/webapi/v1/device/refresh_device_status",
            params = mapOf("device_id" to deviceId),
            water = true,
        )
        return parseDeviceInfo(data as? JsonObject ?: JsonObject(emptyMap()))
    }

    suspend fun getDeviceChargeRule(deviceId: String, staffGroupId: String = ""): ChargeRuleInfo {
        val params = linkedMapOf<String, Any?>("device_id" to deviceId)
        if (staffGroupId.isNotBlank()) params["staff_groupid"] = staffGroupId
        val data = requestProject("/webapi/v1/device_chargerule/get", params, water = true)
        val obj = when (data) {
            is JsonObject -> data
            is JsonArray -> data.singleOrNull() as? JsonObject ?: JsonObject(emptyMap())
            else -> JsonObject(emptyMap())
        }
        return parseChargeRule(obj, deviceId)
    }

    /** `GET /webapi/v1/staff/wallet` (`ht.queryStaffWallet`, `oneCard.DD5-rKuo.js` passes `{id: userInfo.id}`) */
    suspend fun queryStaffWallet(staffId: String = ""): WalletInfo {
        val effectiveId = staffId.ifBlank { session?.userInfo?.effectiveStaffId.orEmpty() }
        val params = linkedMapOf<String, Any?>()
        if (effectiveId.isNotBlank()) params["id"] = effectiveId
        val data = requestProject("/webapi/v1/staff/wallet", params)
        val obj = data as? JsonObject ?: JsonObject(emptyMap())
        return parseWalletInfo(obj)
    }

    /**
     * `GET /webapi/v1/consume/get_staff_consumeing` (`ht.getStaffConsuming`).
     * Official H5 (`index.B8zC7RFC.js` + `index.C7GcmV4d.js` `Jr()`) passes `net_type=[1,5,6,16,32,64,80]`.
     */
    suspend fun getStaffConsuming(
        netTypeJson: String = DEFAULT_CONSUMING_NET_TYPES
    ): List<ConsumeOrder> {
        val params = linkedMapOf<String, Any?>()
        if (netTypeJson.isNotBlank()) params["net_type"] = netTypeJson
        val data = requestProject("/webapi/v1/consume/get_staff_consumeing", params, water = true)
        return orderRows(data).map { parseConsumeOrder(it) }
    }

    /**
     * `GET /webapi/v1/device/collect_gprs_device_status` (`ht.collectGprsDeviceStatus`).
     * Supports passing full H5 `dn()` payload (`device_id`, `send_to_device=1`, `staff_id`, `act="consume"`, `net_type`, `port_name=0`).
     */
    suspend fun collectGprsDeviceStatus(
        deviceId: String,
        staffId: String = "",
        netType: Int = 1,
        extraParams: Map<String, Any?> = emptyMap()
    ): DeviceInfo {
        val params = linkedMapOf<String, Any?>(
            "device_id" to deviceId,
            "send_to_device" to 1,
            "act" to "consume",
            "net_type" to netType,
            "port_name" to 0
        )
        val effectiveStaffId = staffId.ifBlank { session?.userInfo?.effectiveStaffId.orEmpty() }
        if (effectiveStaffId.isNotBlank()) params["staff_id"] = effectiveStaffId
        params.putAll(extraParams)
        val data = requestProject("/webapi/v1/device/collect_gprs_device_status", params, water = true)
        val obj = data as? JsonObject ?: JsonObject(emptyMap())
        return parseDeviceInfo(obj)
    }

    /**
     * `GET /webapi/v1/consume/create_order` (`ht.createConsumeOrder`).
     * Ensures returned [ConsumeOrder] has usable `orderId`, `deviceId`, and `netType` even if
     * the server returns a minimal payload before the full record is polled.
     */
    suspend fun createConsumeOrder(params: Map<String, Any?>): ConsumeOrder {
        val data = requestProject("/webapi/v1/consume/create_order", params, water = true)
        val obj = data as? JsonObject ?: JsonObject(emptyMap())
        val fallbackDeviceId = params["device_id"]?.toString().orEmpty()
        val fallbackNetType = params["net_type"]?.toString()?.toIntOrNull() ?: 0
        return parseConsumeOrder(
            obj = obj,
            fallbackDeviceId = fallbackDeviceId,
            fallbackNetType = fallbackNetType
        )
    }

    /**
     * Official H5 order polling endpoint (`index.Dsr0DzCE.js` `L(order_id)` & `index.B8zC7RFC.js` `$(order_id)`):
     * `GET /webapi/v1/staff/get_bill_detail_by_id?bill_id=<orderId>&use_type=consume` (`ht.getBillDetails`).
     */
    suspend fun getBillDetailById(
        billId: String,
        useType: String = "consume"
    ): ConsumeOrder {
        val data = requestProject(
            path = "/webapi/v1/staff/get_bill_detail_by_id",
            water = true,
            params = mapOf(
                "bill_id" to billId,
                "use_type" to useType
            )
        )
        val obj = data as? JsonObject ?: JsonObject(emptyMap())
        return parseConsumeOrder(obj)
    }

    /**
     * Polls order status using the official H5 endpoint (`/webapi/v1/staff/get_bill_detail_by_id`).
     */
    suspend fun getConsumeRecordById(orderId: String): ConsumeOrder =
        getBillDetailById(billId = orderId, useType = "consume")

    /**
     * `GET /webapi/v1/consume/remote_end_order` (`ht.remoteEndConsumeOrder`, params: `order_id`, `device_id`).
     * Never swallows server errors — throws [WhxinnaApiException] with `msg` & `errMsg`.
     * Does NOT synthesize `"finished"` status if server did not return one.
     */
    suspend fun remoteEndConsumeOrder(orderId: String, deviceId: String): ConsumeOrder {
        val data = requestProject(
            path = "/webapi/v1/consume/remote_end_order",
            water = true,
            params = mapOf(
                "order_id" to orderId,
                "device_id" to deviceId
            )
        )
        val obj = data as? JsonObject ?: JsonObject(emptyMap())
        return parseConsumeOrder(obj, fallbackOrderId = orderId, fallbackDeviceId = deviceId)
    }

    /**
     * `GET /webapi/v1/consume/force_end_order` (`ht.forceEndConsumeOrder`, param: `order_id`).
     * Never swallows server errors; does NOT fabricate `"finished"` status.
     */
    suspend fun forceEndConsumeOrder(orderId: String): ConsumeOrder {
        val data = requestProject(
            path = "/webapi/v1/consume/force_end_order",
            params = mapOf("order_id" to orderId)
        )
        val obj = data as? JsonObject ?: JsonObject(emptyMap())
        return parseConsumeOrder(obj, fallbackOrderId = orderId)
    }

    // =========================================================================
    // Alipay, Payment Methods, Withhold, Pending Orders, OAuth & Cloud Cards
    // =========================================================================

    /** `GET /webapi/v1/staff/set_alipay_account` (`ht.setStaffAliPayAccount`, `bindAlipayAccounts.BdJRZ-YK.js`) */
    suspend fun setAlipayAccount(
        alipayAccount: String,
        alipayAccountRealName: String,
        alipayUserId: String = ""
    ) {
        val params = linkedMapOf<String, Any?>(
            "alipay_account" to alipayAccount,
            "alipay_account_real_name" to alipayAccountRealName
        )
        if (alipayUserId.isNotBlank()) params["alipay_user_id"] = alipayUserId
        requestProject("/webapi/v1/staff/set_alipay_account", params)
    }

    /** `GET /webapi/v1/staff/set_pay_account` (`ht.setPayAccount`) */
    suspend fun setPayAccount(params: Map<String, Any?>) {
        requestProject("/webapi/v1/staff/set_pay_account", params)
    }

    /** `GET /webapi/v1/staff/get_user_related_details` (`ht.checkStudentBalance`, `more.DWdLo2Uz.js` passes `{id: staffId}`) */
    suspend fun getUserRelatedDetails(staffId: String = ""): UserRelatedDetails {
        val effectiveId = staffId.ifBlank { session?.userInfo?.effectiveStaffId.orEmpty() }
        val params = linkedMapOf<String, Any?>()
        if (effectiveId.isNotBlank()) params["id"] = effectiveId
        val data = requestProject("/webapi/v1/staff/get_user_related_details", params)
        val obj = data as? JsonObject ?: JsonObject(emptyMap())
        return parseUserRelatedDetails(obj)
    }

    /**
     * `GET /webapi/v1/staff/query_pay_method` (`ht.queryStaffPayMethod`, `index.CHVdo9gn.js`).
     * Official H5 sends `{staff_id, device_id, source: 1}` and receives `pay_methods` with string `name` keys.
     */
    suspend fun queryPayMethods(
        deviceId: String = "",
        consumeType: String = "bath",
        staffId: String = ""
    ): List<PayMethodItem> {
        val params = linkedMapOf<String, Any?>("source" to 1)
        val effectiveStaffId = staffId.ifBlank { session?.userInfo?.effectiveStaffId.orEmpty() }
        if (effectiveStaffId.isNotBlank()) params["staff_id"] = effectiveStaffId
        if (deviceId.isNotBlank()) params["device_id"] = deviceId
        if (consumeType.isNotBlank()) params["consume_type"] = consumeType
        val data = requestProject("/webapi/v1/staff/query_pay_method", params, water = deviceId.isNotEmpty())
        val arr = extractArray(data, "pay_methods", "rows", "list", "methods")
        if (deviceId.isNotEmpty() && arr.count {
                (it as? JsonObject)?.str("name", "pay_channel_name") == "balance"
            } != 1) return emptyList()
        return arr.flatMap { el ->
            val obj = el as? JsonObject ?: return@flatMap emptyList()
            if (deviceId.isNotEmpty()) {
                check(obj.str("device_id").let { it.isEmpty() || it == deviceId })
                check(obj.str("consume_type").let { it.isEmpty() || it == consumeType })
                if (obj.str("name", "pay_channel_name") == "balance") {
                    val balance = obj.bathBalance() ?: return@flatMap emptyList()
                    return@flatMap parsePayMethodItems(obj).map { it.copy(balanceFen = balance) }
                }
            }
            parsePayMethodItems(obj)
        }
    }

    /** `GET /webapi/v1/staff/withhold_status` (`ht.queryWithholdStatus`, `payWay.DdBrkoS7.js`) */
    suspend fun queryWithholdStatus(): WithholdStatusInfo {
        val data = requestProject("/webapi/v1/staff/withhold_status", emptyMap())
        val obj = data as? JsonObject ?: JsonObject(emptyMap())
        return parseWithholdStatus(obj)
    }

    /**
     * Withhold agreement signing:
     * - For Alipay (`channel == 1`), official H5 (`index.C7GcmV4d.js` `Gn()` + `qn()`) opens the
     *   Alipay Mini-Program `alipays://platformapi/startapp?appId=2021001155694496&page=/pages/AppPaySign/AppPaySign&query=...`
     *   directly (calling `/webapi/v1/staff/request_agreement?channel=1` fails on the server; that endpoint
     *   is only for WeChat PayScore `channel=2,method=2` and UnionPay `channel=9`).
     */
    suspend fun requestWithholdAgreement(
        channel: Int,
        method: Int? = null
    ): AgreementRequestResult {
        if (channel == 1) {
            val url = buildAlipayWithholdSignUrl(type = "alipayWithhold")
            return AgreementRequestResult(signUrl = url, rawData = url)
        }
        val params = linkedMapOf<String, Any?>("channel" to channel)
        if (method != null) params["method"] = method
        val data = requestProject("/webapi/v1/staff/request_agreement", params)
        return parseAgreementResult(data)
    }

    /** Builds the official H5 Alipay Mini-Program URL for `"alipayWithhold"` or `"ZCard"`. */
    fun buildAlipayWithholdSignUrl(type: String = "alipayWithhold"): String {
        val activeSession = session
            ?: throw WhxinnaApiException(
                errMsg = "login_timeout",
                message = "未登录，请先登录账号 (login_timeout)",
                requiresLogout = true
            )
        return WhxinnaSigner.buildAlipayWithholdSignUrl(
            userId = activeSession.userInfo.id,
            pid = activeSession.projectInfo.serverAppid,
            phone = activeSession.userInfo.phone,
            type = type
        )
    }

    /** `GET /webapi/v1/staff/create_alipay_agreement_sign_parameters` (`ht.createAlipayAgreementSignParameters`) */
    suspend fun createAlipayAgreementSignParameters(
        extraParams: Map<String, Any?> = emptyMap()
    ): AgreementRequestResult {
        val data = requestProject("/webapi/v1/staff/create_alipay_agreement_sign_parameters", extraParams)
        return parseAgreementResult(data)
    }

    /** `GET /webapi/v1/staff/oauth_list` (`ht.queryOauthList`, `security.Cqe4n3Tj.js`) */
    suspend fun queryOauthList(): List<OauthBindingItem> {
        val data = requestProject("/webapi/v1/staff/oauth_list", emptyMap())
        val arr = extractArray(data, "rows", "list", "oauth_list")
        return arr.mapNotNull { (it as? JsonObject)?.let(::parseOauthBindingItem) }
    }

    /** `GET /webapi/v1/staff/query_pending_order` (`ht.queryPendingOrder`, `index.B8zC7RFC.js` passes `order_status="need_pay"`) */
    suspend fun queryPendingOrders(orderStatus: String = "need_pay"): List<PendingOrderInfo> {
        val params = linkedMapOf<String, Any?>()
        if (orderStatus.isNotBlank()) params["order_status"] = orderStatus
        val data = requestProject("/webapi/v1/staff/query_pending_order", params, water = true)
        return orderRows(data).map(::parsePendingOrder)
    }

    /** `GET /webapi/v1/consume/continue_pay` (`ht.immediatePaymentOrder`, `index.C1_YE8mt.js`) */
    suspend fun continuePayOrder(
        orderId: String,
        payChannelName: String = "",
        cardNo: String = "",
        isMiniProgram: Int = 0,
        usePlatform: String = "app",
        act: String = "consume"
    ): ContinuePayResult {
        val params = linkedMapOf<String, Any?>(
            "order_id" to orderId,
            "is_miniprogram" to isMiniProgram,
            "use_platform" to usePlatform,
            "act" to act
        )
        if (payChannelName.isNotBlank()) params["pay_channel_name"] = payChannelName
        if (cardNo.isNotBlank()) params["card_no"] = cardNo
        val data = requestProject("/webapi/v1/consume/continue_pay", params)
        val obj = data as? JsonObject
        return ContinuePayResult(
            orderId = obj?.str("order_id").orEmpty().ifBlank { orderId },
            payTradeStatus = obj?.str("pay_trade_status").orEmpty(),
            payQrStr = obj?.str("pay_qr_str", "pay_url", "order_str").orEmpty(),
            rawData = data.toString()
        )
    }

    /** `GET /webapi/v1/consume/cancel` (`ht.cancelImmediatePaymentOrder`, param: `order_id`) */
    suspend fun cancelConsumeOrder(orderId: String) {
        requestProject(
            path = "/webapi/v1/consume/cancel",
            params = mapOf("order_id" to orderId)
        )
    }

    /**
     * `GET /webapi/v1/consume/list_record_by_staffid` (`ht.listRecordByStaffId`).
     * Official H5 (`index._d2VTFdr.js` & `more.DWdLo2Uz.js`) passes `{staff_id, start, end}` in `YYYY-MM-DD HH:mm:ss` format.
     */
    suspend fun listConsumeRecords(
        staffId: String = "",
        pageIndex: Int = 1,
        pageSize: Int = 20,
        start: String = "",
        end: String = ""
    ): List<ConsumeOrder> {
        val nowSec = com.whxinna.kmp.crypto.currentEpochSeconds()
        val effectiveStart = start.ifBlank { formatCstDateTime(nowSec - 30L * 86400L, endOfDay = false) }
        val effectiveEnd = end.ifBlank { formatCstDateTime(nowSec, endOfDay = true) }
        val params = linkedMapOf<String, Any?>(
            "start" to effectiveStart,
            "end" to effectiveEnd
        )
        val effectiveStaffId = staffId.ifBlank { session?.userInfo?.effectiveStaffId.orEmpty() }
        if (effectiveStaffId.isNotBlank()) params["staff_id"] = effectiveStaffId
        val data = requestProject("/webapi/v1/consume/list_record_by_staffid", params, water = true)
        return orderRows(data, "records").map { parseConsumeOrder(it) }
    }

    /** `GET /webapi/v1/staff/card/list` (`ht.queryStaffCardList`, `index.D96Vt7kO.js`) */
    suspend fun listStaffCards(
        category: String = "cloud_card",
        status: String = "0,1,8",
        staffId: String = ""
    ): List<StaffCardItem> {
        val params = linkedMapOf<String, Any?>(
            "category" to category,
            "status" to status
        )
        if (staffId.isNotBlank()) params["staff_id"] = staffId
        val data = requestProject("/webapi/v1/staff/card/list", params)
        val arr = extractArray(data, "rows", "list", "cards")
        return arr.mapNotNull { (it as? JsonObject)?.let(::parseStaffCardItem) }
    }

    /** `GET /webapi/v1/staff/bind_cloud_card` (`ht.bindCloudCard`, `cloudCard.W55uwElg.js`) */
    suspend fun bindCloudCard(
        cloudCardId: String,
        type: String = "",
        code: String = "",
        staffId: String = ""
    ) {
        val normalizedId = if (cloudCardId.length == 8) "00000000${cloudCardId}0000" else cloudCardId
        val params = linkedMapOf<String, Any?>(
            "cloud_card_id" to normalizedId
        )
        if (type.isNotBlank()) params["type"] = type
        if (code.isNotBlank()) params["code"] = code
        if (staffId.isNotBlank()) params["staff_id"] = staffId
        requestProject("/webapi/v1/staff/bind_cloud_card", params)
    }

    /** `GET /webapi/v1/staff/card/unbind` (`ht.staffUnBindCard`, param: `card_no`) */
    suspend fun unbindCloudCard(cardNo: String, staffId: String = "") {
        val params = linkedMapOf<String, Any?>("card_no" to cardNo)
        if (staffId.isNotBlank()) params["staff_id"] = staffId
        requestProject("/webapi/v1/staff/card/unbind", params)
    }

    // =========================================================================
    // Wallet Recharge (`index.DpTjpHjn.js`, `index.DBTm8Yqz.js`, `recharge.DMlr6v8r.js`)
    // =========================================================================

    /** `GET /webapi/v1/recharge/list_recharge_quota` (`ht.getListRechargeQuota`) */
    suspend fun listRechargeQuotas(): List<RechargeQuotaItem> {
        val data = requestProject("/webapi/v1/recharge/list_recharge_quota", emptyMap())
        val arr = extractArray(data, "rows", "list", "quotas")
        return arr.mapNotNull { (it as? JsonObject)?.let(::parseRechargeQuotaItem) }
    }

    /**
     * `GET /webapi/v1/recharge/createorder` (`ht.createRechargeOrder`).
     * Encodes `rechargerecord` as `base64_rechargerecord` matching `index.DpTjpHjn.js`.
     */
    suspend fun createRechargeOrder(
        moneyYuan: Double,
        rechargeMethod: String = "alipay",
        quotaId: String? = null,
        staffId: String = ""
    ): RechargeOrderResult {
        val userId = session?.userInfo?.id.orEmpty()
        val record = buildJsonObject {
            put("user_id", userId)
            put("recharge_value", moneyYuan)
            put("staff_id", staffId)
            put("isminiprogram", "False")
            put("trade_type", "APP")
            put("recharge_method", rechargeMethod)
            put("use_platform", "android")
            if (!quotaId.isNullOrBlank()) put("quota_id", quotaId)
        }
        val data = requestProject(
            path = "/webapi/v1/recharge/createorder",
            params = mapOf("rechargerecord" to record)
        )
        return parseRechargeOrderResult(data)
    }

    /** `GET /webapi/v1/recharge/get_order_by_out_trade_no` (`ht.getOrderByOutTradeNo`) */
    suspend fun getRechargeOrderByOutTradeNo(
        outTradeNo: String,
        staffId: String = ""
    ): RechargeOrderStatus {
        val params = linkedMapOf<String, Any?>(
            "out_trade_no" to outTradeNo,
            "staff_id" to staffId
        )
        val data = requestProject("/webapi/v1/recharge/get_order_by_out_trade_no", params)
        val obj = data as? JsonObject ?: JsonObject(emptyMap())
        return parseRechargeOrderStatus(obj, fallbackOutTradeNo = outTradeNo)
    }

    // =========================================================================
    // BLE APIs
    // =========================================================================

    suspend fun bleCreateHandShakeCmd(
        deviceId: String,
        mac: String = "",
        extraParams: Map<String, Any?> = emptyMap()
    ): BleHandshakeResult {
        val params = linkedMapOf<String, Any?>("device_id" to deviceId)
        if (mac.isNotBlank()) params["mac"] = mac
        params.putAll(extraParams)
        val data = requestProject("/webapi/v1/device/ble/create_hand_shake_cmd", params)
        val obj = data as? JsonObject
        return BleHandshakeResult(
            cmd = obj?.str("cmd", "command", "hand_shake_cmd") ?: data.asString(),
            sessionKey = obj?.str("session_key", "key") ?: "",
            rawData = data.toString()
        )
    }

    suspend fun bleHeartSharkResponse(
        deviceId: String,
        responseHex: String,
        extraParams: Map<String, Any?> = emptyMap()
    ): JsonElement {
        val params = linkedMapOf<String, Any?>(
            "device_id" to deviceId,
            "response" to responseHex
        )
        params.putAll(extraParams)
        return requestProject("/webapi/v1/device/ble/heart_shark_response", params)
    }

    suspend fun bleStartConsumeResponse(
        orderId: String,
        deviceId: String,
        responseHex: String,
        extraParams: Map<String, Any?> = emptyMap()
    ): BleStartResult {
        val params = linkedMapOf<String, Any?>(
            "order_id" to orderId,
            "device_id" to deviceId,
            "response" to responseHex
        )
        params.putAll(extraParams)
        val data = requestProject("/webapi/v1/consume/ble/start_consume_response", params)
        val obj = data as? JsonObject
        return BleStartResult(
            orderId = obj?.str("order_id").orEmpty().ifBlank { orderId },
            cmd = obj?.str("cmd", "command") ?: "",
            accepted = obj?.get("result")?.jsonPrimitive?.booleanOrNull ?: true,
            rawData = data.toString()
        )
    }

    suspend fun bleCreateEndConsumeCmd(
        orderId: String,
        deviceId: String,
        extraParams: Map<String, Any?> = emptyMap()
    ): BleHandshakeResult {
        val params = linkedMapOf<String, Any?>(
            "order_id" to orderId,
            "device_id" to deviceId
        )
        params.putAll(extraParams)
        val data = requestProject("/webapi/v1/consume/ble/create_end_consume_cmd", params)
        val obj = data as? JsonObject
        return BleHandshakeResult(
            cmd = obj?.str("cmd", "command", "end_cmd") ?: data.asString(),
            sessionKey = obj?.str("session_key") ?: "",
            rawData = data.toString()
        )
    }

    suspend fun bleEndConsumeResponse(
        orderId: String,
        deviceId: String,
        responseHex: String,
        extraParams: Map<String, Any?> = emptyMap()
    ): ConsumeOrder {
        val params = linkedMapOf<String, Any?>(
            "order_id" to orderId,
            "device_id" to deviceId,
            "response" to responseHex
        )
        params.putAll(extraParams)
        val data = requestProject("/webapi/v1/consume/ble/end_consume_response", params)
        val obj = data as? JsonObject ?: JsonObject(emptyMap())
        return parseConsumeOrder(obj, fallbackOrderId = orderId, fallbackDeviceId = deviceId)
    }

    // =========================================================================
    // Core HTTP Execution & Envelope Decoding
    // =========================================================================

    private suspend fun requestPlatform(
        path: String,
        params: Map<String, Any?>
    ): JsonElement {
        require(platformBaseUrl.startsWith("https://", ignoreCase = true))
        val signedParams = WhxinnaSigner.signRequestParams(
            rawParams = params,
            secretKey = WhxinnaSigner.PLATFORM_SECRET
        )
        val token = session?.platformToken.orEmpty()
        val response: HttpResponse = httpClient.get("${platformBaseUrl.trimEnd('/')}$path") {
            contentType(ContentType.Application.Json)
            if (token.isNotBlank()) {
                header(HttpHeaders.Authorization, token)
            }
            signedParams.forEach { (k, v) -> parameter(k, v) }
        }
        return parseEnvelope(path, response, verifySignSecret = null)
    }

    private suspend fun requestProject(
        path: String,
        params: Map<String, Any?>,
        water: Boolean = false,
    ): JsonElement {
        val activeSession = session
            ?: throw WhxinnaApiException(
                errMsg = "login_timeout",
                message = "未登录，请先登录账号 (login_timeout)",
                requiresLogout = true
            )
        val baseUrl = activeSession.projectInfo.effectiveServerAddr
        if (baseUrl.isBlank()) {
            throw WhxinnaApiException(
                errMsg = "no_project",
                message = "尚未绑定学校项目，请先选择学校"
            )
        }
        val secretKey = activeSession.projectInfo.effectiveSecretKey
        if (water) {
            val origin = java.net.URI(baseUrl)
            check(origin.scheme == "https" && !origin.host.isNullOrBlank() && origin.rawUserInfo == null &&
                origin.rawQuery == null && origin.rawFragment == null && secretKey.isNotBlank() &&
                activeSession.isLoggedIn && activeSession.userInfo.id.isNotBlank())
        }

        val merged = linkedMapOf<String, Any?>()
        merged.putAll(params)
        if (activeSession.userInfo.id.isNotBlank()) {
            merged["user_id"] = activeSession.userInfo.id
        }
        if (activeSession.userInfo.identityCode.isNotBlank()) {
            merged["identitycode"] = activeSession.userInfo.identityCode
        }
        if (activeSession.projectInfo.serverAppid.isNotBlank()) {
            merged["pid"] = activeSession.projectInfo.serverAppid
        }
        if (activeSession.projectInfo.serverId.isNotBlank()) {
            merged["appid"] = activeSession.projectInfo.serverId
        }

        val signedParams = WhxinnaSigner.signRequestParams(
            rawParams = merged,
            secretKey = secretKey
        )
        val response: HttpResponse = httpClient.get("$baseUrl$path") {
            contentType(ContentType.Application.Json)
            signedParams.forEach { (k, v) -> parameter(k, v) }
        }
        val data = parseEnvelope(path, response, verifySignSecret = secretKey.ifBlank { null }, strict = water)
        if (water) {
            check(activeSession === session)
            data.checkBathScope(activeSession)
        }
        return data
    }

    private suspend fun parseEnvelope(
        path: String,
        response: HttpResponse,
        verifySignSecret: String?,
        strict: Boolean = false,
    ): JsonElement {
        val statusCode = response.status.value
        val rawBody = response.bodyAsText()
        // Never emit URLs, request values, payment payloads or any response bytes.
        if (!path.startsWith("/webapi/users/")) debugLogger?.invoke("HTTP $statusCode")
        if (statusCode == 401) {
            throw WhxinnaApiException(
                errMsg = "login_timeout",
                message = "登录状态已失效，请重新登录 (http_401)",
                httpStatus = 401,
                requiresLogout = true
            )
        }
        if (statusCode !in 200..299) {
            throw WhxinnaApiException(
                errMsg = "http_$statusCode",
                message = "网络请求失败 (HTTP $statusCode)",
                httpStatus = statusCode
            )
        }

        val envelope = try {
            (if (strict) Json else sharedJson).parseToJsonElement(rawBody).jsonObject
        } catch (_: Exception) {
            check(!strict)
            return JsonPrimitive(rawBody)
        }

        val errMsg = envelope.str("err_msg")
        val msg = envelope.str("msg")
        if (errMsg in LOGOUT_ERR_MSGS || msg == "登录信息已失效，请重新登录！") {
            val codeTag = errMsg.ifBlank { "session_expired" }
            throw WhxinnaApiException(
                errMsg = errMsg,
                message = "${msg.ifBlank { "登录状态已失效，请重新登录" }} ($codeTag)",
                requiresLogout = true
            )
        }

        if (verifySignSecret != null && !WhxinnaSigner.checkSign(envelope, verifySignSecret)) {
            throw WhxinnaApiException(
                errMsg = "api_sign_error",
                message = "服务端响应签名校验失败 (api_sign_error)",
                requiresLogout = true
            )
        }

        val result = envelope["result"]?.jsonPrimitive?.booleanOrNull
        if (result == false) {
            val humanMsg = when {
                msg.isNotBlank() && errMsg.isNotBlank() && msg != errMsg -> "$msg ($errMsg)"
                msg.isNotBlank() -> msg
                errMsg.isNotBlank() -> errMsg
                else -> "请求失败"
            }
            throw WhxinnaApiException(
                errMsg = errMsg,
                message = humanMsg
            )
        }

        if (strict) check(result == true && "data" in envelope)
        val dataElement = envelope["data"] ?: return JsonObject(emptyMap())
        val decoded = if (dataElement is JsonPrimitive && dataElement.isString) {
            val content = dataElement.content
            if (content.isBlank()) JsonObject(emptyMap()) else WhxinnaSigner.decodeData(content)
        } else {
            dataElement
        }
        return decoded
    }

    // =========================================================================
    // Resilient JSON Parsers (internal for unit testing with real fixtures)
    // =========================================================================

    internal fun parseUserInfo(obj: JsonObject, fallbackPhone: String = ""): UserInfo = UserInfo(
        id = obj.str("id", "user_id"),
        phone = obj.str("phone", "mobile").ifBlank { fallbackPhone },
        name = obj.str("name", "real_name", "staff_name"),
        nickname = obj.str("nickname", "nick_name"),
        identityCode = obj.str("identity_code", "identitycode"),
        staffId = obj.str("staff_id", "id"),
        staffGroupId = obj.str("staff_groupid", "staff_group_id", "group_id"),
        avatar = obj.str("avatar", "head_img"),
        gender = obj.int("gender", "sex"),
        cardNo = obj.str("card_no"),
        alipayAccount = obj.str("alipay_account"),
        alipayAccountRealName = obj.str("alipay_account_real_name"),
        balanceFen = obj.fen("balance_fen", "balance", "money"),
        cashCouponCount = obj.int("cash_coupon_count", "coupon_count")
    )

    internal fun parseProjectInfo(obj: JsonObject, fallbackProjectId: String = ""): ProjectInfo = ProjectInfo(
        serverAddr = obj.str("server_addr", "address"),
        address = obj.str("address", "server_addr"),
        serverAppid = obj.str("server_appid", "pid"),
        serverId = obj.str("server_id", "appid"),
        projectName = obj.str("projectname", "project_name", "name"),
        projectId = obj.str("project_id", "id").ifBlank { fallbackProjectId },
        appSecret = obj.str("appsecret", "app_secret"),
        sessionSecret = obj.str("session_secret")
    )

    private fun parseProjectItem(obj: JsonObject): ProjectItem = ProjectItem(
        id = obj.str("id", "project_id"),
        name = obj.str("name", "projectname", "project_name"),
        address = obj.str("address"),
        areaName = obj.str("area_name", "area"),
        serverAppid = obj.str("server_appid"),
        serverId = obj.str("server_id"),
        serverAddr = obj.str("server_addr", "address"),
        referralCode = obj.str("referral_code"),
        isHide = obj.int("is_hide")
    )

    private fun parseBuildingItem(obj: JsonObject): BuildingItem = BuildingItem(
        id = obj.str("id", "building_id", "buildingid"),
        name = obj.str("name", "building_name"),
        buildingName = obj.str("building_name", "name"),
        genderType = obj.int("gender_type"),
        deviceCount = obj.int("device_count")
    )

    private fun parseFloorItem(obj: JsonObject, fallbackBuildingId: String): FloorItem = FloorItem(
        id = obj.str("id", "floor_id", "floorid"),
        buildingId = obj.str("building_id", "buildingid").ifBlank { fallbackBuildingId },
        name = obj.str("name", "floor_name"),
        floorName = obj.str("floor_name", "name"),
        deviceCount = obj.int("device_count")
    )

    private fun parseRoomItem(obj: JsonObject, fallbackFloorId: String): RoomItem = RoomItem(
        id = obj.str("id", "room_id", "roomid"),
        buildingId = obj.str("building_id", "buildingid"),
        floorId = obj.str("floor_id", "floorid").ifBlank { fallbackFloorId },
        name = obj.str("name", "room_name"),
        roomName = obj.str("room_name", "name"),
        genderType = obj.int("gender_type"),
        deviceCount = obj.int("device_count")
    )

    private fun parseDeviceInfo(obj: JsonObject): DeviceInfo = DeviceInfo(
        deviceId = obj.str("device_id", "id"),
        buildingId = obj.str("building_id", "buildingid"),
        floorId = obj.str("floor_id", "floorid"),
        roomId = obj.str("room_id", "roomid"),
        deviceName = obj.str("device_name", "name"),
        deviceType = obj.int("device_type"),
        status = obj.int("status"),
        consumeStatus = obj.int("consume_status"),
        appointmentStatus = obj.int("appointment_status"),
        repairStatus = obj.int("repair_status"),
        netType = obj.int("net_type", "primary_consume_net_type"),
        primaryConsumeNetType = obj.int("primary_consume_net_type"),
        netModule = obj.str("net_module"),
        bleMac = obj.str("ble_mac", "mac"),
        bleName = obj.str("ble_name"),
        buildingName = obj.str("building_name"),
        floorName = obj.str("floor_name"),
        roomName = obj.str("room_name"),
        waterSupplyTime = obj.str("water_supply_time"),
        groupId = obj.int("group_id"),
        consumeType = obj.str("consume_type", "type"),
        // Older controllers omit reservation and repair flags when not applicable.
        // An explicitly malformed field must never look like an absent flag.
        statusConfirmed = listOf("status", "consume_status").all { (obj[it] as? JsonPrimitive)?.intOrNull != null },
        statusMalformed = listOf("status", "consume_status", "repair_status", "appointment_status").any {
            it in obj && (obj[it] as? JsonPrimitive)?.intOrNull == null
        },
    )

    private fun parseChargeRule(obj: JsonObject, fallbackDeviceId: String): ChargeRuleInfo = ChargeRuleInfo(
        id = obj.str("id", "rule_id"),
        consumeType = obj.str("consume_type"),
        echoedDeviceId = obj.str("device_id") == fallbackDeviceId,
        deviceId = obj.str("device_id").ifBlank { fallbackDeviceId },
        ruleName = obj.str("rule_name", "name").ifBlank { "标准计费" },
        unitPriceFen = obj.ruleFen("unit_price_fen", "unit_price", "price"),
        preDeductFen = obj.ruleFen("pre_deduct_fen", "pre_deduct", "freeze_money"),
        minBalanceFen = obj.ruleFen("min_balance_fen", "min_balance"),
        billingUnit = obj.str("billing_unit", "unit"),
        description = obj.str("description", "remark")
    )

    private fun parseWalletInfo(obj: JsonObject): WalletInfo {
        val balance = obj.fen("balance_fen", "balance", "money", "account_balance", "wallet_balance", "cash_balance")
        val gift = obj.fen("gift_balance_fen", "gift_balance", "give_money", "subsidy_balance", "bonus_balance")
        val total = obj.fen("total_balance_fen", "total_balance").let { if (it > 0) it else balance + gift }
        val frozen = obj.fen("frozen_balance_fen", "frozen_balance")
        val coupons = obj.int("cash_coupon_count", "coupon_count")
        return WalletInfo(
            balanceFen = balance,
            giftBalanceFen = gift,
            totalBalanceFen = total,
            frozenBalanceFen = frozen,
            cashCouponCount = coupons
        )
    }

    internal fun parseConsumeOrder(
        obj: JsonObject,
        fallbackOrderId: String = "",
        fallbackDeviceId: String = "",
        fallbackNetType: Int = 0
    ): ConsumeOrder {
        val payMoney = obj.fen("pay_money_fen", "pay_money", "consume_money", "amount_fen", "amount", "money")
        val createdAt = obj.str("create_at", "create_time", "start_time")
        return ConsumeOrder(
            orderId = obj.str("order_id", "id", "bill_id").ifBlank { fallbackOrderId },
            prepareId = obj.str("prepare_id"),
            deviceId = obj.str("device_id").ifBlank { fallbackDeviceId },
            deviceName = obj.str("device_name"),
            consumeType = obj.str("consume_type", "type").ifBlank { "bath" },
            status = obj.str("status", "order_status"),
            netType = obj.int("net_type").let { if (it != 0) it else fallbackNetType },
            payChannel = obj.int("pay_channel"),
            reportedPayFen = obj.explicitFen("pay_money_fen", "pay_money", "consume_money"),
            reportedType = obj.str("consume_type", "type"),
            reportedChannel = obj.str("pay_channel", "pay_channel_name"),
            payMoneyFen = payMoney,
            amountFen = payMoney,
            durationSeconds = obj.int("duration_seconds", "duration", "use_time"),
            createAt = createdAt,
            createTime = createdAt,
            endTime = obj.str("end_time", "end_at"),
            processLog = obj.str("process_log"),
            bleStartCmd = obj.str("ble_start_cmd", "cmd", "start_cmd"),
            bleMac = obj.str("ble_mac", "mac"),
            buildingName = obj.str("building_name"),
            floorName = obj.str("floor_name"),
            roomName = obj.str("room_name")
        )
    }

    internal fun parseWithholdStatus(obj: JsonObject): WithholdStatusInfo {
        val alipayObj = obj["alipay"] as? JsonObject
        val wechatObj = obj["wechat"] as? JsonObject
        val branchCardObj = obj["branch_card"] as? JsonObject
        val wxScoreObj = obj["wx_payscore"] as? JsonObject
        val unionPayObj = obj["unionpay"] as? JsonObject ?: obj["lkl_unionpay"] as? JsonObject

        var alipayStatus = alipayObj?.int("status") ?: obj.int("alipay_status")
        val wechatStatus = wechatObj?.int("status") ?: obj.int("wechat_status")
        var branchCardStatus = branchCardObj?.int("status", "zcard_status") ?: obj.int("branch_card_status")
        val agreementNo = branchCardObj?.str("agreement_no").orEmpty().ifBlank { obj.str("agreement_no") }
        val wxPayScoreStatus = wxScoreObj?.int("status") ?: obj.int("wx_payscore_status")
        val unionPayStatus = unionPayObj?.int("status")
            ?: if (unionPayObj?.str("sgn_no").orEmpty().isNotBlank()) 1 else obj.int("unionpay_status")

        if (branchCardObj != null) {
            if (branchCardStatus == 1) alipayStatus = 1
            if (agreementNo.isBlank()) {
                branchCardStatus = 0
            } else {
                alipayStatus = 1
            }
        }
        return WithholdStatusInfo(
            alipayStatus = alipayStatus,
            wechatStatus = wechatStatus,
            branchCardStatus = branchCardStatus,
            unionPayStatus = unionPayStatus,
            wxPayScoreStatus = wxPayScoreStatus,
            agreementNo = agreementNo
        )
    }

    private fun parseAgreementResult(data: JsonElement): AgreementRequestResult {
        val obj = data as? JsonObject
        val respContent = obj?.str("resp_content").orEmpty()
        var signUrl = obj?.str("sign_url", "url", "alipay_url", "sign_params", "order_str").orEmpty()
        if (signUrl.isBlank() && respContent.isNotBlank()) {
            try {
                val inner = sharedJson.parseToJsonElement(respContent) as? JsonObject
                signUrl = inner?.str("sign_url", "url", "order_str", "tn").orEmpty()
            } catch (_: Exception) {
                if (respContent.startsWith("http") || respContent.startsWith("alipays://")) {
                    signUrl = respContent
                }
            }
        }
        if (signUrl.isBlank() && data is JsonPrimitive) {
            signUrl = data.content
        }
        return AgreementRequestResult(
            signUrl = signUrl,
            respContent = respContent,
            orderStr = obj?.str("order_str", "sign_params").orEmpty(),
            rawData = data.toString()
        )
    }

    internal fun parsePayMethodItems(obj: JsonObject): List<PayMethodItem> {
        val rawName = obj.str("name", "pay_channel_name")
        val rawDesc = obj.str("desc", "description", "title", "remark")
        val channelInt = obj.int("pay_channel", "channel", "id")
        val consumeMode = obj.int("consume_mode")
        val extensions = obj["extensions"]

        // Official H5 (`index.CHVdo9gn.js`): "onecard" expands its extensions array into per-card pay methods
        if (rawName == "onecard" && extensions is JsonArray && extensions.isNotEmpty()) {
            return extensions.mapNotNull { ext ->
                val extObj = ext as? JsonObject ?: return@mapNotNull null
                val hidden = (extObj["is_hidden"] as? JsonPrimitive)?.booleanOrNull == true
                val cardNo = extObj.str("card_no")
                val label = extObj.str("name", "card_name").ifBlank { rawDesc.ifBlank { "校园一卡通" } }
                PayMethodItem(
                    channelCode = "onecard",
                    payChannel = channelInt,
                    name = if (cardNo.isNotBlank()) "$label (${cardNo.takeLast(4)})" else label,
                    cardNo = cardNo,
                    balanceFen = extObj.fen("balance_fen", "balance", "money"),
                    consumeMode = consumeMode,
                    isDefault = false,
                    enabled = !hidden,
                    description = rawDesc
                )
            }
        }

        val extObj = extensions as? JsonObject
        val isHidden = extObj?.get("is_hidden")?.jsonPrimitive?.booleanOrNull == true
        val balanceFen = obj.fen("balance_fen", "balance", "money")
            .let { if (it > 0) it else extObj?.fen("balance_fen", "balance", "money") ?: 0 }
        val friendlyName = rawDesc.ifBlank {
            PAY_CHANNEL_LABELS[rawName] ?: when (channelInt) {
                1 -> "账户余额"
                2 -> "支付宝免密/代扣"
                3 -> "微信代扣"
                4 -> "校园卡/云卡"
                9 -> "云闪付无感支付"
                12 -> "微信支付分"
                else -> rawName.ifBlank { "支付方式 #$channelInt" }
            }
        }
        return listOf(
            PayMethodItem(
                channelCode = rawName,
                payChannel = channelInt,
                name = friendlyName,
                cardNo = obj.str("card_no").ifBlank { extObj?.str("card_no").orEmpty() },
                balanceFen = balanceFen,
                consumeMode = consumeMode,
                isDefault = (obj["is_default"] as? JsonPrimitive)?.let { it.booleanOrNull == true || it.intOrNull == 1 } ?: false,
                enabled = !isHidden && ((obj["enabled"] as? JsonPrimitive)?.let { it.booleanOrNull != false && it.intOrNull != 0 } ?: true),
                description = rawDesc
            )
        )
    }

    private fun parsePendingOrder(obj: JsonObject): PendingOrderInfo = PendingOrderInfo(
        orderId = obj.str("order_id", "id"),
        deviceId = obj.str("device_id"),
        deviceName = obj.str("device_name"),
        consumeType = obj.str("consume_type", "type").ifBlank { "bath" },
        payMoneyFen = obj.fen("pay_money_fen", "pay_money", "consume_money", "money"),
        payChannel = obj.int("pay_channel"),
        createAt = obj.str("create_at", "create_time"),
        status = obj.str("status")
    )

    private fun parseOauthBindingItem(obj: JsonObject): OauthBindingItem {
        val nick = obj.str("nick_name", "nickname", "name")
        val openId = obj.str("open_id", "openid", "user_id")
        return OauthBindingItem(
            oauthType = obj.str("oauth_type", "type"),
            nickName = nick.ifBlank { "未绑定" },
            openId = openId,
            avatar = obj.str("avatar", "head_img"),
            isBound = (nick.isNotBlank() && nick != "未绑定") || openId.isNotBlank()
        )
    }

    private fun parseStaffCardItem(obj: JsonObject): StaffCardItem = StaffCardItem(
        cardNo = obj.str("card_no", "cloud_card_id", "id"),
        cardName = obj.str("name", "card_name").ifBlank { "住理云卡" },
        category = obj.str("category").ifBlank { "cloud_card" },
        status = obj.int("status"),
        balanceFen = obj.fen("balance_fen", "balance", "money")
    )

    internal fun parseRechargeQuotaItem(obj: JsonObject): RechargeQuotaItem {
        val id = obj.str("id")
        val quota = (obj["quota"] as? JsonPrimitive)?.let {
            it.doubleOrNull ?: it.contentOrNull?.toDoubleOrNull()
        } ?: (obj["money"] as? JsonPrimitive)?.let {
            it.doubleOrNull ?: it.contentOrNull?.toDoubleOrNull()
        } ?: 0.0
        val gift = (obj["gift"] as? JsonPrimitive)?.let {
            it.doubleOrNull ?: it.contentOrNull?.toDoubleOrNull()
        } ?: (obj["give_money"] as? JsonPrimitive)?.let {
            it.doubleOrNull ?: it.contentOrNull?.toDoubleOrNull()
        } ?: 0.0
        val isCustom = id == "00000000-0000-0000-0000-000000000000"
        return RechargeQuotaItem(
            id = id,
            quotaYuan = quota,
            giftYuan = gift,
            label = obj.str("label", "name", "desc"),
            isCustom = isCustom
        )
    }

    internal fun parseRechargeOrderResult(data: JsonElement): RechargeOrderResult {
        val obj = data as? JsonObject
        val orderId = obj?.str("order_id", "id").orEmpty()
        val outTradeNo = obj?.str("out_trade_no").orEmpty().ifBlank { orderId }
        val orderContent = obj?.str("order_content", "order_str", "pay_str").orEmpty()
        return RechargeOrderResult(
            orderId = orderId,
            outTradeNo = outTradeNo,
            orderContent = orderContent,
            rawData = data.toString()
        )
    }

    internal fun parseRechargeOrderStatus(
        obj: JsonObject,
        fallbackOutTradeNo: String = ""
    ): RechargeOrderStatus = RechargeOrderStatus(
        orderId = obj.str("order_id", "id"),
        outTradeNo = obj.str("out_trade_no").ifBlank { fallbackOutTradeNo },
        tradeStatus = obj.str("trade_status", "status"),
        rechargeValueFen = obj.fen("recharge_value_fen", "recharge_value", "money")
    )

    private fun parseUserRelatedDetails(obj: JsonObject): UserRelatedDetails = UserRelatedDetails(
        alipayAccount = obj.str("alipay_account"),
        alipayAccountRealName = obj.str("alipay_account_real_name"),
        alipayUserId = obj.str("alipay_user_id"),
        balanceFen = obj.fen("balance_fen", "balance", "related_staff_balance", "money"),
        cashCouponCount = obj.int("cash_coupon_count", "coupon_count"),
        phone = obj.str("phone", "mobile"),
        name = obj.str("name", "related_name"),
        rawWithhold = obj.str("withhold")
    )

    private fun extractArray(element: JsonElement, vararg keys: String): JsonArray {
        if (element is JsonArray) return element
        if (element is JsonObject) {
            for (k in keys) {
                val child = element[k]
                if (child is JsonArray) return child
            }
        }
        return JsonArray(emptyList())
    }

    private fun JsonObject.str(vararg keys: String): String {
        for (k in keys) {
            val v = this[k] as? JsonPrimitive ?: continue
            val c = v.contentOrNull
            if (!c.isNullOrBlank() && c != "null") return c
        }
        return ""
    }

    private fun JsonObject.int(vararg keys: String): Int {
        for (k in keys) {
            val v = this[k] as? JsonPrimitive ?: continue
            v.intOrNull?.let { return it }
            v.contentOrNull?.toIntOrNull()?.let { return it }
        }
        return 0
    }

    private fun JsonObject.fen(vararg keys: String): Int {
        for (k in keys) {
            val v = this[k] as? JsonPrimitive ?: continue
            val isFenField = k.endsWith("_fen")
            if (isFenField) {
                v.intOrNull?.let { return it }
                v.doubleOrNull?.let { return it.roundToInt() }
                v.contentOrNull?.toDoubleOrNull()?.let { return it.roundToInt() }
            } else {
                val dbl = v.doubleOrNull ?: v.contentOrNull?.toDoubleOrNull()
                if (dbl != null) return (dbl * 100.0).roundToInt()
            }
        }
        return 0
    }

    private fun JsonElement.asString(): String =
        if (this is JsonPrimitive) content else toString()

    /** Pure-Kotlin UTC+8 civil date formatter (`YYYY-MM-DD 00:00:00` or `YYYY-MM-DD 23:59:59`). */
    private fun formatCstDateTime(epochSeconds: Long, endOfDay: Boolean): String {
        val cstSeconds = epochSeconds + 8L * 3600L
        val z = cstSeconds.floorDiv(86400L) + 719468L
        val era = (if (z >= 0) z else z - 146096L) / 146097L
        val doe = z - era * 146097L
        val yoe = (doe - doe / 1460L + doe / 36524L - doe / 146096L) / 365L
        var y = yoe + era * 400L
        val doy = doe - (365L * yoe + yoe / 4L - yoe / 100L)
        val mp = (5L * doy + 2L) / 153L
        val d = doy - (153L * mp + 2L) / 5L + 1L
        val m = mp + (if (mp < 10L) 3L else -9L)
        if (m <= 2L) y += 1L
        val ys = y.toString().padStart(4, '0')
        val ms = m.toString().padStart(2, '0')
        val ds = d.toString().padStart(2, '0')
        val time = if (endOfDay) "23:59:59" else "00:00:00"
        return "$ys-$ms-$ds $time"
    }

    companion object {
        /** Official H5 `Jr("consume")` in `index.C7GcmV4d.js` */
        const val DEFAULT_CONSUMING_NET_TYPES: String = "[1,5,6,16,32,64,80]"

        private val PAY_CHANNEL_LABELS = mapOf(
            "balance" to "账户余额",
            "alipay_withhold" to "支付宝免密支付",
            "alipay" to "支付宝支付",
            "wx_withhold" to "微信免密支付",
            "wx_payscore" to "微信支付分",
            "unionpay_withhold" to "云闪付无感支付",
            "onecard" to "校园一卡通",
            "cloud_card" to "住理云卡",
            "coupon" to "代金券"
        )


        private val LOGOUT_ERR_MSGS = setOf(
            "error_user_id",
            "api_sign_error",
            "login_error",
            "login_timeout",
            "bad_request",
            "forbidden"
        )

        val sharedJson: Json = Json {
            ignoreUnknownKeys = true
            isLenient = true
            coerceInputValues = true
        }

        /**
         * Pure lookups. Everything else may move water or money, and the service uses GET for
         * those too, so an endpoint that is not listed here is always treated as a command.
         */
        private val REPEATABLE = setOf(
            "/webapi/projects/list",
            "/webapi/users/history_projects",
            "/webapi/v1/building/list_onlybuilding",
            "/webapi/v1/building/list_floors",
            "/webapi/v1/building/list_rooms",
            "/webapi/v1/device/get_by_id",
            "/webapi/v1/device/get_by_mac",
            "/webapi/v1/device/list_room_device_by_consume_type",
            "/webapi/v1/device/refresh_device_status",
            "/webapi/v1/device_chargerule/get",
            "/webapi/v1/consume/get_staff_consumeing",
            "/webapi/v1/consume/list_record_by_staffid",
            "/webapi/v1/recharge/get_order_by_out_trade_no",
            "/webapi/v1/recharge/list_recharge_quota",
            "/webapi/v1/staff/card/list",
            "/webapi/v1/staff/get_bill_detail_by_id",
            "/webapi/v1/staff/get_user_related_details",
            "/webapi/v1/staff/query_pay_method",
            "/webapi/v1/staff/query_pending_order",
            "/webapi/v1/staff/wallet",
            "/webapi/v1/staff/withhold_status",
        )

        /** Shorter than the 120 s after which the service was seen to drop an idle connection. */
        private const val IDLE_SECONDS = 30L
        private const val CONNECT_SECONDS = 6L
        /** A shower controller answers through its own radio link and may need a while. */
        private const val READ_SECONDS = 25L

        fun defaultHttpClient(): HttpClient = HttpClient(OkHttp) {
            followRedirects = false
            engine {
                val pool = ConnectionPool(5, IDLE_SECONDS, TimeUnit.SECONDS)
                config {
                    connectionPool(pool)
                    connectTimeout(CONNECT_SECONDS, TimeUnit.SECONDS)
                    readTimeout(READ_SECONDS, TimeUnit.SECONDS)
                    // Needed to replace a connection that the service has already closed, and to try
                    // the next address of a host. Turning it off made the first request after a
                    // pause fail on a healthy network. Commands are protected separately below.
                    retryOnConnectionFailure(true)
                    followRedirects(false)
                    followSslRedirects(false)
                    addInterceptor { chain ->
                        val request = chain.request()
                        if (request.url.encodedPath in REPEATABLE) return@addInterceptor chain.proceed(request)
                        // A command starts on a new connection, so a stale one cannot swallow it.
                        pool.evictAll()
                        chain.proceed(request.newBuilder()
                            .tag(AtomicBoolean::class.java, AtomicBoolean()).build())
                    }
                    // Guard at the network layer: once a command has gone out it is never sent again,
                    // neither after a lost answer nor after a 503 with Retry-After: 0.
                    addNetworkInterceptor { chain ->
                        val sent = chain.request().tag(AtomicBoolean::class.java)
                        if (sent != null && !sent.compareAndSet(false, true)) throw IOException("请求结果待核对")
                        chain.proceed(chain.request())
                    }
                }
            }
            install(ContentNegotiation) {
                json(sharedJson)
            }
        }
    }
}
