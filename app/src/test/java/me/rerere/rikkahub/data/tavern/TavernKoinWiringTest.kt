package me.rerere.rikkahub.data.tavern

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.content.res.Resources
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.di.DIRECT_OKHTTP_CLIENT
import me.rerere.rikkahub.di.dataSourceModule
import me.rerere.rikkahub.di.viewModelModule
import me.rerere.rikkahub.ui.pages.extensions.tavern.TavernScriptsVM
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.rules.Timeout
import org.koin.core.Koin
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.core.qualifier.named
import org.koin.dsl.module
import java.io.File
import java.util.Locale

/**
 * 酒馆脚本相关的 Koin 装配回归测试。
 *
 * 真实的 `appModule` 只注册了 `single { AppScope() }`，并没有把 `CoroutineScope` 注册成依赖类型。
 * 这里刻意还原同样的环境（**不**绑定 `CoroutineScope`），用真实的 [dataSourceModule] 与
 * [viewModelModule] 起一遍 Koin：某个构造参数又写回 `get()` 让 Koin 去找 `CoroutineScope` 时，
 * `startKoin` 会在这里直接失败，而不是等到用户在设备上秒退才发现。
 */
class TavernKoinWiringTest {
    @get:Rule
    val temp = TemporaryFolder()

    // 解析失败时表现为一直卡住，出问题要能快速失败
    @get:Rule
    val timeout: Timeout = Timeout.seconds(120)

    private val mainDispatcher = StandardTestDispatcher()
    private lateinit var settingsScope: CoroutineScope
    private lateinit var appScope: AppScope
    private lateinit var koin: Koin

    @Before
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
        // SettingsStore 自带独立的 DataStore 文件与 scope：走 dataSourceModule 里的那一个会创建
        // 进程级的 DataStore 单例，同一文件只能有一个实例，会把后面的 SettingsStoreTest 全部拖垮
        settingsScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val settingsStore = SettingsStore(
            PreferenceDataStoreFactory.create(scope = settingsScope) {
                File(temp.root, "settings.preferences_pb")
            },
            settingsScope,
        )
        val testContext = TestContext(File(temp.root, "app"))
        appScope = AppScope()
        koin = startKoin {
            allowOverride(true)
            modules(
                dataSourceModule,
                viewModelModule,
                module {
                    // 和 appModule 一样：只有 AppScope，没有 CoroutineScope
                    single { appScope }
                    single<Context> { testContext }
                    single { settingsStore }
                },
            )
        }.koin
    }

    @After
    fun tearDown() {
        runCatching { stopKoin() }
        // TavernScriptRuntime 在 init 里往 AppScope 上挂了几个 collect，其中一个是进程级的
        // ChatGenerationTracker.generations。不取消的话 resetMain 之后它们还在派发，会把
        // 后面 ChatGenerationTrackerTest 拖挂
        runCatching {
            appScope.cancel()
            mainDispatcher.scheduler.advanceUntilIdle()
        }
        runCatching { runBlocking(Dispatchers.Default) { settingsScope.coroutineContext.job.cancelAndJoin() } }
        Dispatchers.resetMain()
    }

    @Test
    fun `CoroutineScope is not a registered type so a stray get cannot resolve it`() {
        assertNull(
            "appModule 只注册 AppScope，CoroutineScope 不应能被解析",
            koin.getOrNull<CoroutineScope>(),
        )
        assertNotNull(koin.getOrNull<AppScope>())
    }

    @Test
    fun `startKoin succeeds and tavern graph resolves with only AppScope registered`() = runTest(mainDispatcher) {
        val directClient = koin.get<OkHttpClient>(named(DIRECT_OKHTTP_CLIENT))
        assertNotNull(directClient)

        val repository = koin.get<TavernScriptRepository>()
        assertNotNull(repository)

        // 构造 Runtime 本身不能顺手拉起 WebView 或桥接服务
        val runtime = koin.get<TavernScriptRuntime>()
        assertNotNull(runtime)
        assertEquals(TavernRuntimeState.Disabled, runtime.state.value)
        assertEquals(0, runtime.currentBridgePort())
        assertSame("TavernScriptRuntime 必须是单例", runtime, koin.get<TavernScriptRuntime>())

        // 业务用的默认客户端是直连客户端派生的，并额外挂上了酒馆脚本拦截器
        val defaultClient = koin.get<OkHttpClient>()
        assertNotNull(defaultClient)
        assertNotSame(directClient, defaultClient)
        assertEquals(directClient.interceptors.size + 2, defaultClient.interceptors.size)

        val viewModel = koin.get<TavernScriptsVM>()
        assertNotNull(viewModel)
    }
}

/**
 * 单元测试用的 Context：只提供这套图解析真正会碰到的部分（资源里的语言配置、应用私有目录、
 * applicationContext），其余方法在 `unitTests.isReturnDefaultValues` 下返回默认值。
 */
private class TestContext(private val dataDir: File) : ContextWrapper(null) {
    private val localeConfiguration = Configuration().apply { locale = Locale.SIMPLIFIED_CHINESE }

    private val testResources: Resources = object : Resources(null, null, localeConfiguration) {
        override fun getConfiguration(): Configuration = localeConfiguration
    }

    override fun getApplicationContext(): Context = this

    override fun getResources(): Resources = testResources

    override fun getFilesDir(): File = dataDir.apply { mkdirs() }

    override fun getCacheDir(): File = File(dataDir, "cache").apply { mkdirs() }

    override fun getPackageName(): String = "me.rerere.rikkahub.test"
}
