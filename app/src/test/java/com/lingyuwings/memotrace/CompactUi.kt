package com.lingyuwings.memotrace

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.lingyuwings.memotrace.ui.theme.MemoTraceTheme
import com.lingyuwings.memotrace.ui.theme.ThemeMode
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf

/** Each Robolectric activity needs its own frame clock, including when running the whole suite. */
@OptIn(InternalComposeUiApi::class)
internal class CompactUiClock(private val view: ComposeView) {
    val frames = BroadcastFrameClock()

    fun advanceUiTime(millis: Long) {
        val main = shadowOf(Looper.getMainLooper())
        var remaining = millis
        while (remaining > 0) {
            val step = minOf(remaining, 16L)
            Snapshot.sendApplyNotifications()
            main.idleFor(step, TimeUnit.MILLISECONDS)
            frames.sendFrame(SystemClock.uptimeMillis() * 1_000_000L)
            main.idle()
            remaining -= step
        }
        // Robolectric does not always schedule a layout pass after a semantics action.
        (view.getChildAt(0) as RootForTest).measureAndLayoutForTest()
        view.measure(
            View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, 320, 480)
    }
}

internal fun descendants(node: SemanticsNode): List<SemanticsNode> =
    listOf(node) + node.children.flatMap(::descendants)

@OptIn(InternalComposeUiApi::class)
internal fun renderCompactUi(
    mode: ThemeMode,
    content: @Composable () -> Unit,
    fontScale: Float = 2f,
    verify: CompactUiClock.(ComponentActivity, List<SemanticsNode>) -> Unit,
) {
    val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
    val view = ComposeView(controller.get())
    val clock = CompactUiClock(view)
    val scope = CoroutineScope(Handler(Looper.getMainLooper()).asCoroutineDispatcher().immediate + clock.frames)
    val recomposer = Recomposer(scope.coroutineContext)
    scope.launch { recomposer.runRecomposeAndApplyChanges() }
    try {
        val activity = controller.get()
        view.apply {
            setParentCompositionContext(recomposer)
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(1f, fontScale)) {
                    MemoTraceTheme(mode) {
                        Surface(Modifier.width(320.dp).height(480.dp)) { content() }
                    }
                }
            }
        }
        activity.setContentView(view)
        clock.advanceUiTime(300)
        val root = (view.getChildAt(0) as RootForTest).semanticsOwner.rootSemanticsNode
        clock.verify(activity, descendants(root))
    } finally {
        recomposer.cancel()
        scope.cancel()
        controller.pause().stop().destroy()
    }
}
