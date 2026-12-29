package dev.asmrmoon

import android.app.Instrumentation
import android.os.Looper
import android.os.SystemClock
import androidx.lifecycle.Lifecycle.State
import androidx.navigation.NavBackStackEntry
import androidx.navigation.compose.NavBackStackEntryInfo
import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventTransitionState
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** 从仪器线程驱动隔离包的真实 NavHost。两个回调均在仪器线程执行，分别检查当前页和直接来源页。
 * 前置条件为普通子页持有返回权，未打开输入法、菜单或播放器。系统边缘触摸识别另行验收。
 */
internal fun Instrumentation.verifyPredictiveNavigation(
    host: MoonActivity,
    verifyCurrent: () -> Unit,
    verifyPrevious: () -> Unit,
    markStep: (String) -> Unit = {},
) {
    check(Looper.myLooper() != Looper.getMainLooper())
    check(targetContext.packageName == "dev.asmrmoon.uitest" && host.packageName == targetContext.packageName)
    val dispatcher = navigationMain { host.navigationEventDispatcher }
    val input = DirectNavigationEventInput()
    val idle = NavigationEventTransitionState.Idle
    var dragging = false

    // 1、只在当前页入场完毕且窗口仍属于验收应用时开始。读同一个分发器公开的导航条目。
    fun current(): NavBackStackEntry? {
        val history = dispatcher.history.value
        return (history.mergedHistory.getOrNull(history.currentIndex) as? NavBackStackEntryInfo)?.visibleEntry
    }
    fun awaitPage(label: String, ready: () -> Boolean) {
        markStep(label)
        val end = SystemClock.uptimeMillis() + 8_000
        while (SystemClock.uptimeMillis() < end) {
            if (navigationMain {
                    host.lifecycle.currentState == State.RESUMED && host.hasWindowFocus() &&
                        dispatcher.transitionState.value == idle && ready()
                }) return
            SystemClock.sleep(32)
        }
        error(label)
    }
    awaitPage("等待导航子页取得返回权") { current()?.lifecycle?.currentState == State.RESUMED }
    verifyCurrent()
    val page = navigationMain { checkNotNull(current()) }

    // 2、分帧推进到一半。NavHost 在准备转场时把上下两页都置为 STARTED。
    // 依据实际参与预览的条目判定来源，不依赖合并历史中其他返回处理器的位置或同名标题。
    fun halfway(): NavBackStackEntry {
        navigationMain {
            check(current() === page && page.lifecycle.currentState == State.RESUMED)
            input.backStarted(NavigationEvent(swipeEdge = NavigationEvent.EDGE_LEFT))
            dragging = true
        }
        for (fraction in listOf(.25f, .5f)) {
            nextNavigationFrame(host)
            navigationMain {
                input.backProgressed(NavigationEvent(swipeEdge = NavigationEvent.EDGE_LEFT, progress = fraction))
            }
        }
        nextNavigationFrame(host)
        return navigationMain {
            val state = dispatcher.transitionState.value
            check(state is NavigationEventTransitionState.InProgress &&
                state.direction == NavigationEventTransitionState.TRANSITIONING_BACK &&
                state.latestEvent.progress == .5f)
            check(current() === page && page.lifecycle.currentState == State.STARTED)
            dispatcher.history.value.mergedHistory.mapNotNull { (it as? NavBackStackEntryInfo)?.visibleEntry }
                .single { it !== page && it.lifecycle.currentState == State.STARTED }
        }
    }

    navigationMain { dispatcher.addInput(input) }
    try {
        // 3、取消后必须是原条目重新恢复交互，再由调用方检查页面内容、底栏和筛选等状态。
        markStep("预测返回到一半仍在原页")
        val previous = halfway()
        navigationMain { input.backCancelled(); dragging = false }
        awaitPage("取消预测返回后等待原页回弹") {
            current() === page && page.lifecycle.currentState == State.RESUMED
        }
        verifyCurrent()

        // 4、再拉一次应预览同一来源。提交后原条目销毁，预览中的直接上级恢复，不能多退一层。
        markStep("第二次预测返回应预览同一来源")
        check(halfway() === previous)
        navigationMain { input.backCompleted(); dragging = false }
        awaitPage("提交预测返回后仅退出一层") {
            page.lifecycle.currentState == State.DESTROYED && previous.lifecycle.currentState == State.RESUMED
        }
        verifyPrevious()
    } finally {
        navigationMain {
            if (!host.isDestroyed) {
                if (dragging) input.backCancelled()
                dispatcher.removeInput(input)
            }
        }
    }
}

/** 将断言失败交还仪器线程报告，避免主线程异常终止整个验收进程。 */
private fun <T> Instrumentation.navigationMain(block: () -> T): T {
    var result: Result<T>? = null
    runOnMainSync { result = runCatching(block) }
    return checkNotNull(result).getOrThrow()
}

/** 等待下一次绘制时钟，避免启动、推进、取消在同一帧内被合并。 */
private fun Instrumentation.nextNavigationFrame(host: MoonActivity) {
    val frame = CountDownLatch(1)
    navigationMain { host.window.decorView.postOnAnimation { frame.countDown() } }
    check(frame.await(3, TimeUnit.SECONDS)) { "预测返回等待窗口绘制超时" }
}
