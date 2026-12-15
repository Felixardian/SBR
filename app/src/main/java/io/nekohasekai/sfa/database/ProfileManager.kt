package io.nekohasekai.sfa.database

import androidx.room.Room
import androidx.room.withTransaction
import io.nekohasekai.sfa.Application
import io.nekohasekai.sfa.bg.UpdateProfileWork
import io.nekohasekai.sfa.constant.Path
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Suppress("RedundantSuspendModifier")
object ProfileManager {
    private val callbacks = mutableListOf<() -> Unit>()

    fun registerCallback(callback: () -> Unit) {
        callbacks.add(callback)
    }

    fun unregisterCallback(callback: () -> Unit) {
        callbacks.remove(callback)
    }

    @OptIn(DelicateCoroutinesApi::class)
    private val instance by lazy {
        Application.application.getDatabasePath(Path.PROFILES_DATABASE_PATH).parentFile?.mkdirs()
        Room
            .databaseBuilder(
                Application.application,
                ProfileDatabase::class.java,
                Path.PROFILES_DATABASE_PATH,
            )
            .addMigrations(ProfileDatabase.MIGRATION_1_2, ProfileDatabase.MIGRATION_2_3)
            .fallbackToDestructiveMigrationOnDowngrade()
            .enableMultiInstanceInvalidation()
            .setQueryExecutor { GlobalScope.launch { it.run() } }
            .build()
    }

    // The DAO methods are blocking (non-suspend), so every entry point
    // here switches to IO itself: callers on the main thread (Compose
    // import/save/select paths) can never hit Room's
    // "Cannot access database on the main thread" again.
    suspend fun nextOrder(): Long = withContext(Dispatchers.IO) {
        instance.profileDao().nextOrder() ?: 0
    }

    suspend fun nextFileID(): Long = withContext(Dispatchers.IO) {
        instance.profileDao().nextFileID() ?: 1
    }

    suspend fun get(id: Long): Profile? = withContext(Dispatchers.IO) {
        instance.profileDao().get(id)
    }

    suspend fun create(profile: Profile): Profile = withContext(Dispatchers.IO) {
        profile.id = instance.profileDao().insert(profile)
        onProfilesChanged()
        profile
    }

    suspend fun update(profile: Profile): Int = withContext(Dispatchers.IO) {
        try {
            instance.profileDao().update(profile)
        } finally {
            onProfilesChanged()
        }
    }

    suspend fun update(profiles: List<Profile>): Int = withContext(Dispatchers.IO) {
        try {
            instance.profileDao().update(profiles)
        } finally {
            onProfilesChanged()
        }
    }

    suspend fun delete(profile: Profile): Int = withContext(Dispatchers.IO) {
        try {
            instance.profileDao().delete(profile)
        } finally {
            onProfilesChanged()
        }
    }

    suspend fun delete(profiles: List<Profile>): Int = withContext(Dispatchers.IO) {
        try {
            instance.profileDao().delete(profiles)
        } finally {
            onProfilesChanged()
        }
    }

    suspend fun list(): List<Profile> = withContext(Dispatchers.IO) {
        instance.profileDao().list()
    }

    private suspend fun onProfilesChanged() {
        UpdateProfileWork.reconfigureUpdater()
        for (callback in callbacks.toList()) {
            callback()
        }
    }

    internal suspend fun <T> transaction(block: suspend () -> T): T =
        withContext(Dispatchers.IO) { instance.withTransaction(block) }

    fun remoteServerDao(): RemoteServer.Dao = instance.remoteServerDao()
}
