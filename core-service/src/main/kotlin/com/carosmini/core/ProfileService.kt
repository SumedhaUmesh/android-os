package com.carosmini.core

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.os.RemoteCallbackList
import com.carosmini.core.db.CarOsDatabase
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

class ProfileService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val listeners = RemoteCallbackList<IProfileListener>()
    private var activeProfile: Profile? = null

    private val binder = object : IProfileService.Stub() {

        override fun getProfiles(): List<Profile> = runBlocking(scope.coroutineContext) {
            CarOsDatabase.getInstance(this@ProfileService).profileDao().getAll().first()
        }

        override fun getActiveProfile(): Profile? = activeProfile

        override fun setActiveProfile(profileId: Int) {
            scope.launch {
                val db = CarOsDatabase.getInstance(this@ProfileService)
                val profile = db.profileDao().getById(profileId) ?: return@launch
                db.profileDao().clearDefault()
                db.profileDao().setDefault(profileId)
                activeProfile = profile
                notifyListeners(profile)
            }
        }

        override fun createProfile(profile: Profile) {
            scope.launch {
                CarOsDatabase.getInstance(this@ProfileService).profileDao().insert(profile)
            }
        }

        override fun deleteProfile(profileId: Int) {
            scope.launch {
                val db = CarOsDatabase.getInstance(this@ProfileService)
                db.profileDao().getById(profileId)?.let { db.profileDao().delete(it) }
            }
        }

        override fun registerProfileListener(listener: IProfileListener?) {
            listeners.register(listener)
        }

        override fun unregisterProfileListener(listener: IProfileListener?) {
            listeners.unregister(listener)
        }
    }

    override fun onCreate() {
        super.onCreate()
        scope.launch {
            val db = CarOsDatabase.getInstance(this@ProfileService)
            activeProfile = db.profileDao().getDefault()
                ?: Profile(name = "Guest", isDefault = true).also { guest ->
                    val id = db.profileDao().insert(guest).toInt()
                    activeProfile = guest.copy(id = id)
                }
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
        listeners.kill()
    }

    private fun notifyListeners(profile: Profile) {
        val count = listeners.beginBroadcast()
        repeat(count) { i -> listeners.getBroadcastItem(i).onProfileChanged(profile) }
        listeners.finishBroadcast()
    }
}
