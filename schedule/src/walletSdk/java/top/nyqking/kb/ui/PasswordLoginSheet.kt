package top.nyqking.kb.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.caverock.androidsvg.SVG
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.nyqking.wallet.PasswordLoginAccess
import top.nyqking.wallet.PasswordResult

// Draw only a bounded static image. No scripts, WebView, external resources or remote image loading.
internal fun captchaBitmap(raw: String): Bitmap {
    require(raw.length in 1..196608)
    val value = raw.trim()
    val bytes = when {
        value.startsWith("<") -> value.toByteArray()
        value.startsWith("data:image/svg+xml,") ->
            android.net.Uri.decode(value.substringAfter(',')).toByteArray()
        else -> Base64.getDecoder().decode(value.substringAfter(',').filterNot(Char::isWhitespace))
    }
    val text = bytes.toString(Charsets.UTF_8).trimStart().removePrefix("\uFEFF")
    if (text.startsWith("<")) {
        require("<svg" in text && !Regex("""(?i)<!DOCTYPE|<!ENTITY|<script|<image|<use|href=|@import|url\(""").containsMatchIn(text))
        val svg = SVG.getFromString(text)
        return Bitmap.createBitmap(420, 150, Bitmap.Config.ARGB_8888).also {
            val canvas = Canvas(it)
            canvas.drawColor(android.graphics.Color.WHITE)
            if (svg.documentViewBox == null && svg.documentWidth > 0 && svg.documentHeight > 0) {
                svg.setDocumentViewBox(0f, 0f, svg.documentWidth, svg.documentHeight)
            }
            svg.setDocumentWidth("100%")
            svg.setDocumentHeight("100%")
            svg.renderToCanvas(canvas)
        }
    }
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    require(bounds.outWidth in 1..1600 && bounds.outHeight in 1..800)
    return checkNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
}

@Composable
internal fun PasswordLoginSheet(access: PasswordLoginAccess, foreground: Boolean, dismiss: () -> Unit) {
    val c = LocalKbColors.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var phone by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var code by remember(phone) { mutableStateOf("") }
    var image by remember(phone) { mutableStateOf<Bitmap?>(null) }
    var required by remember(phone) { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    val valid = phone.matches(Regex("1[0-9]{10}"))
    val shape = RoundedCornerShape(16.dp)
    val enabled = foreground && !busy
    suspend fun loadImage() {
        required = true
        code = ""
        image = null
        val received = access.loginCaptcha(phone)
        image = withContext(Dispatchers.Default) { captchaBitmap(received) }
        message = "请填写图片中的验证码"
    }
    fun submit(refreshOnly: Boolean) {
        if (!enabled || !valid || busy) return
        if (!refreshOnly && (password.isBlank() || required && (image == null || code.isBlank()))) return
        focus.clearFocus()
        busy = true
        message = ""
        scope.launch {
            try {
                if (refreshOnly) loadImage()
                else when (access.loginWithPassword(phone, password, code)) {
                    PasswordResult.CONNECTED -> { password = ""; dismiss() }
                    PasswordResult.CAPTCHA -> loadImage()
                    PasswordResult.NETWORK -> message = "暂时无法连接住理，请检查网络后重试"
                    PasswordResult.REJECTED -> {
                        password = ""
                        code = ""
                        message = "登录失败，请核对住理手机号、密码和验证码"
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                message = if (required) "验证码加载失败，请换一张" else "登录失败，请稍后重试"
            } finally { busy = false }
        }
    }
    KbSheet(onDismiss = dismiss, secure = true) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("手机号登录住理", fontSize = 21.sp, fontWeight = FontWeight.Bold, color = c.text)
            Text("使用住理生活的手机号和密码。无需输入学校密码或支付宝支付密码。",
                color = c.muted, fontSize = 13.sp, lineHeight = 20.sp)
            OutlinedTextField(phone, {
                val next = it.filterNot(Char::isWhitespace)
                if (next != phone && next.length <= 11 && next.all { digit -> digit in '0'..'9' }) {
                    phone = next
                    password = ""
                    message = ""
                }
            }, Modifier.fillMaxWidth(), enabled = enabled, singleLine = true, label = { Text("住理手机号") },
                shape = shape, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone))
            OutlinedTextField(password, { password = it; message = "" }, Modifier.fillMaxWidth(),
                enabled = enabled, singleLine = true, label = { Text("住理密码") }, shape = shape,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
            if (required) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    image?.let { bitmap ->
                        Image(bitmap.asImageBitmap(), "图形验证码", Modifier.weight(1f).height(64.dp).background(Color.White))
                    }
                    TextButton(onClick = { submit(true) }, enabled = enabled) { Text("换一张") }
                }
                OutlinedTextField(code, { code = it.take(16) }, Modifier.fillMaxWidth(),
                    enabled = enabled, singleLine = true, label = { Text("图形验证码") }, shape = shape)
            }
            if (message.isNotEmpty()) Text(message, color = c.mustInk, fontSize = 13.sp,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            Button(onClick = { submit(false) },
                enabled = enabled && valid && password.isNotBlank() && (!required || image != null && code.isNotBlank()),
                modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp), shape = shape,
                colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent)) {
                Text(if (busy) "处理中…" else "登录住理")
            }
            TextButton(onClick = dismiss, modifier = Modifier.fillMaxWidth()) { Text("返回") }
        }
    }
}
