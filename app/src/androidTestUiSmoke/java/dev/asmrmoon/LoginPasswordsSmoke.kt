package dev.asmrmoon

import android.util.SparseArray
import android.view.View
import android.view.autofill.AutofillValue
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.autofill.ContentDataType
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.credentials.PasswordCredential
import androidx.credentials.exceptions.CreateCredentialCancellationException
import androidx.lifecycle.ViewModelProvider
import dev.asmrmoon.ui.account.LocalLoginPasswords
import dev.asmrmoon.ui.account.LoginPasswords
import dev.asmrmoon.ui.navigation.MoonScreen
import dev.asmrmoon.ui.navigation.MoonViewModel
import java.util.UUID

/** 只在无网络权限的独立应用内运行。每次生成临时密码，不访问系统密码库，不在报告里输出字段值。 */
internal class LoginPasswordsSmoke : LoginPasswords {
    private val sample = PasswordCredential("fixture", UUID.randomUUID().toString())
    private val changed = PasswordCredential(sample.id, UUID.randomUUID().toString())
    private lateinit var root: ViewRootForTest
    override val canPick = true
    @Volatile var picks = 0
        private set
    @Volatile var saves = 0
        private set
    @Volatile var savedCorrectly = false
        private set

    /** 第一次模拟取消，后续模拟用户选中上次成功保存的凭据。 */
    override suspend fun pick(): PasswordCredential? = if (++picks == 1) null else sample

    /** 第一次同意保存，改密后取消更新。仅记录是否匹配及调用次数。 */
    override suspend fun save(username: String, password: String) {
        val expected = if (saves == 0) sample else changed
        savedCorrectly = username == expected.id && password == expected.password
        saves++
        if (saves > 1) throw CreateCredentialCancellationException()
    }

    /** 复用生产页面和 ViewModel，屏蔽宿主及其虚拟子节点的系统填充，只接受用例直接派发的填充。 */
    fun install(activity: MoonActivity) {
        check(activity.application is SmokeApp && activity.packageName == "dev.asmrmoon.uitest")
        activity.window.decorView.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        val model = ViewModelProvider(activity)[MoonViewModel::class.java]
        activity.setContent {
            val host = LocalView.current
            SideEffect {
                host.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
                root = host as ViewRootForTest
            }
            CompositionLocalProvider(LocalLoginPasswords provides this@LoginPasswordsSmoke) {
                MoonScreen(model)
            }
        }
    }

    /** 在主线程按真实虚拟节点编号派发一次 Autofill，检查两步验证展开后仍然只有一对账号密码。 */
    fun fill(checkOtp: Boolean, changePassword: Boolean) {
        val nodes = root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false)
        val username = nodes.single { it.config.getOrNull(SemanticsProperties.ContentType) == ContentType.Username }
        val password = nodes.single { it.config.getOrNull(SemanticsProperties.ContentType) == ContentType.Password }
        if (checkOtp) {
            val otp = nodes.single { it.config.getOrNull(SemanticsProperties.ContentDataType) == ContentDataType.None }
            check(!otp.config.contains(SemanticsProperties.ContentType))
        }
        root.view.autofill(SparseArray<AutofillValue>().apply {
            if (!changePassword) put(username.id, AutofillValue.forText(sample.id))
            put(password.id, AutofillValue.forText(if (changePassword) changed.password else sample.password))
        })
    }
}
