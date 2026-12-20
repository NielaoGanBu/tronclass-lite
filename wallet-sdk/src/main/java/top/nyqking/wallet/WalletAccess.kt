/*
 * ProjectItem, WalletInfo, RechargeQuotaItem and the login steps are adapted from
 * KazemiyaMione/whxinna-kmp @ 03050abd (MIT, Copyright (c) 2026 KazemiyaMione).
 * See assets/whxinna-kmp-LICENSE.txt and whxinna-kmp-DISCLAIMER.md.
 */
package top.nyqking.wallet

import android.app.Activity
import kotlinx.coroutines.flow.StateFlow

/** Only the display fields of the upstream project. No server addresses or credentials. */
data class ProjectItem(
    val id: String,
    val name: String,
    val address: String = "",
    val areaName: String = "",
)

/** The available balance is separate. Missing components don't mean zero. */
data class WalletInfo(
    val balanceFen: Long? = null,
    val giftBalanceFen: Long? = null,
    val totalBalanceFen: Long? = null,
    val frozenBalanceFen: Long? = null,
    val cashCouponCount: Int? = null,
)

/** Only fixed, service-approved offers are selectable. Amounts are integral fen. */
data class RechargeQuotaItem(
    val id: String,
    val quotaFen: Long,
    val giftFen: Long = 0,
    val label: String = "",
    val isCustom: Boolean = false,
)

/** An order recovered from the service must be reconciled without reopening the cashier. */
data class RechargeOptions(
    val owner: WalletId,
    val quotas: List<RechargeQuotaItem>,
    val pending: Order? = null,
)

internal fun <T> List<T>.distinctChoices(id: (T) -> String): List<T> {
    val counts = groupingBy(id).eachCount()
    return filter { id(it).isNotBlank() && counts[id(it)] == 1 }
}

/**
 * Credential-free counterpart of LoginScreen's sign-in / phone binding / project binding steps.
 * A connected instance represents one authorization, even when the same person logs in again.
 */
sealed interface WalletLogin {
    data object SignedOut : WalletLogin
    data object VerifyPhone : WalletLogin
    class ChooseProject(projects: List<ProjectItem>) : WalletLogin {
        val choices = projects.distinctChoices(ProjectItem::id).filter { it.name.isNotBlank() }
    }
    class Connected(val owner: WalletId, val project: ProjectItem) : WalletLogin {
        init { require(owner.project == project.id && project.name.isNotBlank()) }
    }
}

/**
 * Implement only with an approved provider, scoped to the current opaque local school profile.
 * Keep profile local. The provider handles all sign-in and phone input on its own trusted surface.
 * Implementations must reject expired authorizations and invalidate login on logout or account change.
 * All calls must be main-safe. Never send school credentials, cookies or the profile to the cashier.
 */
interface WalletAccess : WalletService {
    val profile: String
    val login: StateFlow<WalletLogin>
    /** True only for a provider whose real service supports in-app order creation and cashier. */
    val supportsInAppRecharge: Boolean get() = false
    suspend fun signIn(activity: Activity)
    suspend fun verifyPhone(activity: Activity)
    suspend fun bindProject(projectId: String)
    suspend fun disconnect()
}

/**
 * Optional follow-up to [WalletLogin.VerifyPhone], for providers whose first Alipay sign-in has
 * to bind an existing phone account. Credentials stay in the provider's own API calls.
 */
interface PhoneBindingAccess {
    suspend fun sendBindCode(phone: String)
    suspend fun bindPhoneByCode(phone: String, smsCode: String, password: String = "")
    suspend fun bindPhoneByPassword(phone: String, password: String)
}

/** Independent login, never an Alipay account binding operation. */
interface PasswordLoginAccess {
    suspend fun loginWithPassword(phone: String, password: String, captcha: String): PasswordResult
    suspend fun loginCaptcha(phone: String): String
}
enum class PasswordResult { CONNECTED, CAPTCHA, REJECTED, NETWORK }
