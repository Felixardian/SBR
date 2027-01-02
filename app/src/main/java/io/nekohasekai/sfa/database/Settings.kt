package io.nekohasekai.sfa.database

import android.util.Log
import androidx.room.Room
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.sfa.Application
import io.nekohasekai.sfa.bg.ProxyService
import io.nekohasekai.sfa.bg.VPNService
import io.nekohasekai.sfa.constant.Path
import io.nekohasekai.sfa.constant.ServiceMode
import io.nekohasekai.sfa.constant.SettingsKey
import io.nekohasekai.sfa.database.preference.KeyValueDatabase
import io.nekohasekai.sfa.database.preference.KeyValueEntity
import io.nekohasekai.sfa.database.preference.RoomPreferenceDataStore
import io.nekohasekai.sfa.ktx.boolean
import io.nekohasekai.sfa.ktx.int
import io.nekohasekai.sfa.ktx.long
import io.nekohasekai.sfa.ktx.string
import io.nekohasekai.sfa.ktx.stringSet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

object Settings {
    @OptIn(DelicateCoroutinesApi::class)
    private val instance by lazy {
        Application.application.getDatabasePath(Path.SETTINGS_DATABASE_PATH).parentFile?.mkdirs()
        Room.databaseBuilder(
            Application.application,
            KeyValueDatabase::class.java,
            Path.SETTINGS_DATABASE_PATH,
        ).fallbackToDestructiveMigration()
            .enableMultiInstanceInvalidation()
            .setQueryExecutor { GlobalScope.launch { it.run() } }
            .build()
    }
    val dataStore = RoomPreferenceDataStore { instance.keyValuePairDao() }
    var selectedProfile by dataStore.long(SettingsKey.SELECTED_PROFILE) { -1L }

    // Set when the user deletes the bundled default profile, so it is not
    // recreated on the next launch. Absent means it was never deleted.
    var defaultProfileDeleted by dataStore.boolean(SettingsKey.DEFAULT_PROFILE_DELETED)
    var serviceMode by dataStore.string(SettingsKey.SERVICE_MODE) { ServiceMode.NORMAL }
    var startedByUser by dataStore.boolean(SettingsKey.STARTED_BY_USER)
    var batteryGuideShown by dataStore.boolean(SettingsKey.BATTERY_GUIDE_SHOWN)

    var dynamicNotification by dataStore.boolean(SettingsKey.DYNAMIC_NOTIFICATION) { true }

    const val PER_APP_PROXY_EXCLUDE = 1
    const val PER_APP_PROXY_INCLUDE = 2

    var perAppProxyEnabled by dataStore.boolean(SettingsKey.PER_APP_PROXY_ENABLED) { false }
    var perAppProxyMode by dataStore.int(SettingsKey.PER_APP_PROXY_MODE) { PER_APP_PROXY_EXCLUDE }
    var perAppProxyList by dataStore.stringSet(SettingsKey.PER_APP_PROXY_LIST) { emptySet() }
    var perAppProxyManagedMode by dataStore.boolean(SettingsKey.PER_APP_PROXY_MANAGED_MODE) { false }
    var perAppProxyManagedList by dataStore.stringSet(SettingsKey.PER_APP_PROXY_MANAGED_LIST) { emptySet() }

    const val PACKAGE_QUERY_MODE_SHIZUKU = "SHIZUKU"
    const val PACKAGE_QUERY_MODE_ROOT = "ROOT"
    var perAppProxyPackageQueryMode by dataStore.string(SettingsKey.PER_APP_PROXY_PACKAGE_QUERY_MODE) { PACKAGE_QUERY_MODE_SHIZUKU }

    fun getEffectivePerAppProxyMode(): Int = if (perAppProxyManagedMode) {
        PER_APP_PROXY_EXCLUDE
    } else {
        perAppProxyMode
    }

    fun getEffectivePerAppProxyList(): Set<String> = if (perAppProxyManagedMode) {
        perAppProxyManagedList
    } else {
        perAppProxyList
    }

    var allowBypass by dataStore.boolean(SettingsKey.ALLOW_BYPASS) { false }
    // Android auto_redirect (root netfilter), default off;
    // failure falls back to plain TUN.
    var autoRedirectEnabled by dataStore.boolean(SettingsKey.AUTO_REDIRECT_ENABLED) { false }
    var systemProxyEnabled by dataStore.boolean(SettingsKey.SYSTEM_PROXY_ENABLED) { true }



    var activeRemoteServerId by dataStore.long(SettingsKey.ACTIVE_REMOTE_SERVER_ID) { 0L }



    fun serviceClass(): Class<*> = when (serviceMode) {
        ServiceMode.VPN -> VPNService::class.java
        else -> ProxyService::class.java
    }

    suspend fun rebuildServiceMode() = withContext(Dispatchers.IO) {
        ProfileContent.snapshotMutex.withLock {
            val newMode = detectServiceModeLocked()
            if (serviceMode != newMode) saveServiceMode(newMode)
        }
    }

    suspend fun saveServiceMode(mode: String) {
        dataStore.putBatchConfirmed(listOf(KeyValueEntity(SettingsKey.SERVICE_MODE).put(mode)))
    }

    suspend fun saveDefaultProfileDeleted(deleted: Boolean) {
        dataStore.putBatchConfirmed(listOf(KeyValueEntity(SettingsKey.DEFAULT_PROFILE_DELETED).put(deleted)))
    }

    suspend fun saveProfileSelection(id: Long, mode: String? = null) {
        dataStore.putBatchConfirmed(buildList {
            add(KeyValueEntity(SettingsKey.SELECTED_PROFILE).put(id))
            if (mode != null) add(KeyValueEntity(SettingsKey.SERVICE_MODE).put(mode))
        })
    }

    suspend fun saveManagedApps(apps: Set<String>) {
        dataStore.putBatchConfirmed(listOf(KeyValueEntity(SettingsKey.PER_APP_PROXY_MANAGED_LIST).put(apps)))
    }

    suspend fun detectServiceMode(): String = withContext(Dispatchers.IO) {
        ProfileContent.snapshotMutex.withLock { detectServiceModeLocked() }
    }

    private suspend fun detectServiceModeLocked(): String {
        try {
            if (needVPNService()) {
                return ServiceMode.VPN
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            // Never silently fall back to NORMAL: a TUN config would then
            // start without a TUN interface and traffic would bypass the
            // proxy while the UI claims it is running. Fail the start
            // instead, keeping the previous serviceMode untouched, and
            // surface the concrete cause to the caller/user.
            Log.e("Settings", "Unable to detect whether the selected profile needs a TUN inbound", error)
            throw IllegalStateException(
                "无法检测配置是否需要 TUN（VPN）模式，已取消启动以免 TUN 不生效：${error.message ?: error}",
                error,
            )
        }
        return ServiceMode.NORMAL
    }

    private suspend fun needVPNService(): Boolean {
        val selectedProfileId = selectedProfile
        if (selectedProfileId == -1L) return false
        val profile = ProfileManager.get(selectedProfileId) ?: return false
        return Libbox.hasTunInbound(File(profile.typed.path).readText())
    }
}
