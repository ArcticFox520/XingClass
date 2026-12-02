package com.xingclass.app.di

import android.content.Context
import com.xingclass.app.BuildConfig
import com.xingclass.app.core.AndroidLogger
import com.xingclass.app.core.AppClock
import com.xingclass.app.core.DiagnosticsLog
import com.xingclass.app.core.Logger
import com.xingclass.app.data.diagnostics.DiagnosticsLoginDiagnostics
import com.xingclass.app.core.SystemAppClock
import com.xingclass.app.data.datasource.SharedPreferencesActiveDataSourceStore
import com.xingclass.app.data.datasource.chaoxing.ChaoxingAuthProvider
import com.xingclass.app.data.datasource.chaoxing.ChaoxingCourseProvider
import com.xingclass.app.data.datasource.chaoxing.ChaoxingDataSource
import com.xingclass.app.data.datasource.cquet.CquetApiClient
import com.xingclass.app.data.datasource.cquet.CquetAuthProvider
import com.xingclass.app.data.datasource.cquet.CquetCourseProvider
import com.xingclass.app.data.datasource.cquet.CquetDataSource
import com.xingclass.app.data.local.CourseCacheStore
import com.xingclass.app.data.local.FileCourseCacheStore
import com.xingclass.app.data.local.LegacyDataMigration
import com.xingclass.app.data.mapper.CourseMapper
import com.xingclass.app.data.remote.ChaoxingApi
import com.xingclass.app.data.remote.ChaoxingApiClient
import com.xingclass.app.data.remote.ChaoxingCookieJar
import com.xingclass.app.data.remote.ChaoxingCourseRemoteDataSource
import com.xingclass.app.data.remote.CourseRemoteDataSource
import com.xingclass.app.data.remote.EncryptedCookieStore
import com.xingclass.app.data.repository.CacheStoreProvider
import com.xingclass.app.data.repository.CourseRepositoryImpl
import com.xingclass.app.data.repository.DiagnosticsRepositoryImpl
import com.xingclass.app.data.repository.SharedPreferencesSettingsRepository
import com.xingclass.app.domain.auth.AuthManager
import com.xingclass.app.domain.auth.CacheAvailability
import com.xingclass.app.domain.auth.LoginDiagnostics
import com.xingclass.app.domain.datasource.ActiveDataSourceStore
import com.xingclass.app.domain.datasource.DataSourceRegistry
import com.xingclass.app.domain.notification.CourseNotificationCalculator
import com.xingclass.app.domain.repository.CourseRepository
import com.xingclass.app.domain.repository.DiagnosticsRepository
import com.xingclass.app.domain.repository.SettingsRepository
import com.xingclass.app.keepalive.KeepAliveManager
import com.xingclass.app.notification.CourseNotificationCoordinator
import com.xingclass.app.notification.CourseNotificationManager
import com.xingclass.app.notification.CourseNotificationScheduler
import com.xingclass.app.security.CredentialStore
import com.xingclass.app.security.KeystoreSecureStorage
import com.xingclass.app.security.SecureStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Manual dependency graph.
 *
 * A DI framework (Hilt/Koin) would add a code generator or a runtime dependency for a graph of
 * this size. Manual wiring keeps builds fast and ownership obvious; [DefaultAppContainer] only
 * constructs and connects objects, it contains no business logic.
 */
interface AppContainer {
    val logger: Logger
    val clock: AppClock
    val authManager: AuthManager
    val courseRepository: CourseRepository
    val settingsRepository: SettingsRepository
    val diagnosticsRepository: DiagnosticsRepository
    val loginDiagnostics: LoginDiagnostics
    val dataSourceRegistry: DataSourceRegistry
    val activeDataSource: ActiveDataSourceStore
    val notificationManager: CourseNotificationManager
    val notificationCoordinator: CourseNotificationCoordinator
    val keepAliveManager: KeepAliveManager
    val legacyMigration: LegacyDataMigration
    val appVersionName: String
}

class DefaultAppContainer(context: Context) : AppContainer {

    private val appContext = context.applicationContext
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override val clock: AppClock = SystemAppClock()

    private val diagnosticsLog = DiagnosticsLog(
        file = File(appContext.filesDir, "logs/diagnostics.log"),
        now = clock::nowMillis,
    )

    override val logger: Logger = AndroidLogger(diagnosticsLog)

    override val loginDiagnostics: LoginDiagnostics =
        DiagnosticsLoginDiagnostics(diagnosticsLog)

    override val settingsRepository: SettingsRepository =
        SharedPreferencesSettingsRepository(appContext)

    private val secureStorage: SecureStorage = KeystoreSecureStorage(appContext, logger)
    private val credentialStore = CredentialStore(secureStorage)

    // Chaoxing stack

    private val chaoxingCookieJar = buildCookieJar(EncryptedCookieStore(secureStorage, EncryptedCookieStore.CHAOXING_KEY))
    private val chaoxingApi: ChaoxingApi = ChaoxingApiClient(
        client = buildHttpClient(chaoxingCookieJar),
        logger = logger,
        cryptoKeyProvider = { settingsRepository.cryptoKey.value },
    )
    private val chaoxingRemote: CourseRemoteDataSource = ChaoxingCourseRemoteDataSource(
        api = chaoxingApi,
        mapper = CourseMapper(),
        clock = clock,
        logger = logger,
    )
    private val chaoxingAuthProvider = ChaoxingAuthProvider(
        api = chaoxingApi,
        cookieJar = chaoxingCookieJar,
        credentials = credentialStore,
        logger = logger,
    )
    private val chaoxingCache: CourseCacheStore = FileCourseCacheStore(
        file = File(appContext.filesDir, "cache/chaoxing/course-cache.json"),
        sourceId = ChaoxingDataSource.ID,
    )
    private val chaoxingSource = ChaoxingDataSource(
        authProvider = chaoxingAuthProvider,
        courseProvider = ChaoxingCourseProvider(chaoxingRemote),
    )

    // CQUET 教务 stack

    private val cquetCookieJar = buildCookieJar(EncryptedCookieStore(secureStorage, EncryptedCookieStore.CQUET_KEY))
    private val cquetApi = CquetApiClient(
        client = buildHttpClient(cquetCookieJar),
        logger = logger,
    )
    private val cquetAuthProvider = CquetAuthProvider(
        api = cquetApi,
        cookieJar = cquetCookieJar,
        logger = logger,
    )
    private val cquetCache: CourseCacheStore = FileCourseCacheStore(
        file = File(appContext.filesDir, "cache/cquet/course-cache.json"),
        sourceId = CquetDataSource.ID,
    )
    private val cquetSource = CquetDataSource(
        authProvider = cquetAuthProvider,
        courseProvider = CquetCourseProvider(cquetApi, clock),
    )

    // Registry / active source / auth

    override val dataSourceRegistry: DataSourceRegistry = DataSourceRegistry(
        listOf(chaoxingSource, cquetSource),
    )

    override val activeDataSource: ActiveDataSourceStore = SharedPreferencesActiveDataSourceStore(
        context = appContext,
        defaultSourceId = dataSourceRegistry.default.descriptor.id,
        knownSourceIds = dataSourceRegistry.all.map { it.descriptor.id }.toSet(),
    )

    private val caches: Map<String, CourseCacheStore> = mapOf(
        ChaoxingDataSource.ID to chaoxingCache,
        CquetDataSource.ID to cquetCache,
    )

    private val cacheStores = CacheStoreProvider { id ->
        caches[id] ?: throw IllegalArgumentException("No cache for data source $id")
    }

    override val authManager: AuthManager = AuthManager(
        registry = dataSourceRegistry,
        activeSource = activeDataSource,
        credentials = credentialStore,
        cacheAvailability = CacheAvailability { id -> cacheStores.forSource(id).read() != null },
        logger = logger,
    )

    // Notifications / keep-alive

    override val notificationManager = CourseNotificationManager(appContext, logger)

    private val notificationScheduler = CourseNotificationScheduler(appContext, logger)

    private val notificationCoordinatorLazy = lazy {
        CourseNotificationCoordinator(
            context = appContext,
            repository = courseRepository,
            calculator = CourseNotificationCalculator(),
            manager = notificationManager,
            scheduler = notificationScheduler,
            settings = settingsRepository,
            clock = clock,
            logger = logger,
            scope = applicationScope,
        )
    }

    override val notificationCoordinator: CourseNotificationCoordinator
        get() = notificationCoordinatorLazy.value

    override val courseRepository: CourseRepository by lazy {
        CourseRepositoryImpl(
            registry = dataSourceRegistry,
            activeSource = activeDataSource,
            authManager = authManager,
            cacheStoreProvider = cacheStores,
            clock = clock,
            logger = logger,
            onCoursesChanged = { sourceId -> notificationCoordinatorLazy.value.onCoursesChanged(sourceId) },
        )
    }

    override val keepAliveManager = KeepAliveManager(appContext, settingsRepository, logger)

    override val legacyMigration = LegacyDataMigration(
        secureStorage = secureStorage,
        credentialStore = credentialStore,
        legacyCacheFile = File(appContext.filesDir, "course-cache.json"),
        chaoxingCache = chaoxingCache,
        logger = logger,
    )

    override val appVersionName: String = BuildConfig.VERSION_NAME.removeSuffix("-debug")

    override val diagnosticsRepository: DiagnosticsRepository by lazy {
        DiagnosticsRepositoryImpl(
            courses = courseRepository,
            diagnostics = diagnosticsLog,
            logger = logger,
            clock = clock,
            versionName = appVersionName,
        )
    }

    private fun buildCookieJar(store: EncryptedCookieStore): ChaoxingCookieJar =
        ChaoxingCookieJar(store)

    private fun buildHttpClient(cookieJar: CookieJar): OkHttpClient = OkHttpClient.Builder()
        .cookieJar(cookieJar)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .followRedirects(true)
        .build()
}
