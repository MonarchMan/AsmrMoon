package dev.asmrmoon.ui.settings

import dev.asmrmoon.model.Appearance
import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.junit.Assert.*
import org.junit.Test

/** 让第一次读取明确停在挂起点，检查界面能观察到的第一个外观值。 */
class AppearanceTest {
    @Test fun nightIsTheFirstThemeEvenWhenReadingIsSlow() = runBlocking {
        val saved = CompletableDeferred<Appearance>()
        val appearance = flow { emit(saved.await()) }.restoreAppearance(this)
        yield()
        assertNull(appearance.value)
        saved.complete(Appearance.NIGHT)
        assertEquals(Appearance.NIGHT, appearance.filterNotNull().first())
    }

    /** 跟随系统是有效外观，切换到指定主题时继续使用同一订阅。 */
    @Test fun followsSystemAndKeepsObservingChanges() = runBlocking {
        val saved = MutableStateFlow(Appearance.SYSTEM)
        val scope = CoroutineScope(coroutineContext + Job())
        try {
            val appearance = saved.restoreAppearance(scope)
            yield()
            assertEquals(Appearance.SYSTEM, appearance.value)
            saved.value = Appearance.DAY
            yield()
            assertEquals(Appearance.DAY, appearance.value)
        } finally {
            scope.cancel()
        }
    }

    /** 读取失败时让页面使用系统配色，避免外观一直处于加载中。 */
    @Test fun readFailureFallsBackToSystem() = runBlocking {
        val appearance = flow<Appearance> { throw IOException() }.restoreAppearance(this)
        assertEquals(Appearance.SYSTEM, appearance.filterNotNull().first())
    }
}
