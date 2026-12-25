package top.nyqking.wallet

import com.whxinna.kmp.model.WhxinnaApiException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/** One stage of the water flow. The code is shown to the user, so a report names the exact request. */
enum class BathStep(val code: String) {
    ORDERS("ORDERS"), DEVICE("DEVICE"), RULE("RULE"), LISTING("ROOM"), PAYMENT("PAY"), PENDING("PENDING"),
    PROBE("LIVE"), REFRESH("REFRESH"), CREATE("START"), BILL("BILL"), END("STOP"),
}

/** Why a check stopped. [reply] is the service's own sentence. Never a URL, account, order or device value. */
data class BathFault(val code: String, val reply: String = "")

/** The service understood the request and said no. A lost or malformed answer is never a refusal. */
internal val WhxinnaApiException.refused: Boolean get() = httpStatus == 200 && !requiresLogout

private fun Throwable.causes() = generateSequence(this) { it.cause?.takeIf { next -> next !== it } }.take(6)

/** Only a transport failure may be described as a network problem. */
internal fun Throwable.bathProblem(): BathProblem = when {
    this is WhxinnaApiException -> when {
        requiresLogout -> BathProblem.IDENTITY
        httpStatus != 200 -> BathProblem.SERVICE
        else -> BathProblem.REJECTED
    }
    causes().any { it is InterruptedIOException } -> BathProblem.TIMEOUT
    this is IOException -> BathProblem.NETWORK
    else -> BathProblem.UNCONFIRMED
}

internal fun Throwable.bathFault(step: BathStep?): BathFault {
    val kind = when {
        this is WhxinnaApiException -> when {
            requiresLogout -> "LOGIN"
            httpStatus != 200 -> "HTTP$httpStatus"
            else -> "REFUSED"
        }
        causes().any { it is UnknownHostException } -> "DNS"
        causes().any { it is SSLException } -> "TLS"
        causes().any { it is InterruptedIOException } -> "TIMEOUT"
        this is IOException -> "CONNECT"
        else -> "DATA"
    }
    val reply = (this as? WhxinnaApiException)?.takeIf { it.refused }?.message.orEmpty()
    return BathFault(listOfNotNull(step?.code, kind).joinToString("-"), reply.readable())
}

/** One short line. Long digit runs could be a phone, order or card number. */
private fun String.readable() = map { if (it.isISOControl()) ' ' else it }.joinToString("")
    .replace(Regex("[0-9]{6,}"), "…").replace(Regex("\\s+"), " ").trim().take(80)
