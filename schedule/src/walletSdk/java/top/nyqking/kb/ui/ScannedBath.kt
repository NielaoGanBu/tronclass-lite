package top.nyqking.kb.ui

import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.launch
import top.nyqking.wallet.BathReference

/** The scan page owns a quote only while this exact authorization and page remain visible. */
@Composable
fun ScannedBath(
    connection: BathScanHandoff,
    reference: BathReference,
    foreground: Boolean,
    visible: () -> Boolean,
    onContinue: () -> Unit,
) {
    val activity = LocalActivity.current as? ComponentActivity
    val water = remember(connection) { connection.water() }
    if (water == null || connection !== LocalBathHandoff.current || activity == null) {
        Text("住理账号已变化，请重新登录后扫码")
        TextButton(onContinue) { Text("继续扫码") }
        return
    }
    val state by water.state.collectAsState()
    val scope = rememberCoroutineScope()
    val current by rememberUpdatedState(visible)
    val active by rememberUpdatedState(foreground)
    var resumed by remember(activity) { mutableStateOf(activity.lifecycle.currentState == Lifecycle.State.RESUMED) }
    var mounted by remember { mutableStateOf(true) }
    fun live() = mounted && active && current() && !activity.isFinishing && !activity.isDestroyed &&
        activity.lifecycle.currentState == Lifecycle.State.RESUMED && connection.access.login.value === connection.login
    fun finish() {
        if (!live() || water.state.value.unresolved || water.state.value.busy) return
        mounted = false
        water.leave(dismissReceipt = true)
        onContinue()
    }

    HoldCampusNotices(state.busy || state.unresolved)
    DisposableEffect(activity, water) {
        val secure = WindowManager.LayoutParams.FLAG_SECURE
        val alreadySecure = activity.window.attributes.flags and secure != 0
        if (!alreadySecure) activity.window.addFlags(secure)
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    resumed = false
                    water.leave()
                }
                Lifecycle.Event.ON_RESUME -> resumed = true
                else -> Unit
            }
        }
        activity.lifecycle.addObserver(observer)
        onDispose {
            mounted = false
            activity.lifecycle.removeObserver(observer)
            water.leave()
            if (!alreadySecure) activity.window.clearFlags(secure)
        }
    }
    val inFront = foreground && resumed
    var first by remember(reference) { mutableStateOf(true) }
    LaunchedEffect(water, inFront) {
        if (!inFront || !live()) {
            water.leave()
            return@LaunchedEffect
        }
        // inspect first reconciles the durable journal. Never repeat a quote or a write on resume.
        val inspect = first && !water.state.value.unresolved
        first = false
        if (inspect) {
            water.leave(dismissReceipt = true)
            water.inspect(reference)
        } else if (water.state.value.unresolved) water.checkOrder()
    }
    PollBathOrder(water, inFront, state) { connection.access.login.value === connection.login }
    BathDetails(connection.login, water, state, state.preview?.device, state.busy, inFront, inFront,
        ::live, ::finish, inline = true)
    if (state.use == null && !state.busy) {
        if (state.preview?.ready != true) {
            Button(
                onClick = { scope.launch { if (live() && !water.state.value.busy) water.inspect(reference) } },
                enabled = inFront, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                shape = RoundedCornerShape(KbShape.card),
            ) { Text("重新核对设备", fontWeight = FontWeight.Bold, fontSize = 16.sp) }
        }
        TextButton(::finish, modifier = Modifier.fillMaxWidth()) { Text("继续扫码") }
    }
}
