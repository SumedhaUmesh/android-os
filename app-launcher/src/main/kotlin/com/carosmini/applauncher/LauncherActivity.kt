package com.carosmini.applauncher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.IBinder
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.carosmini.core.IProfileListener
import com.carosmini.core.IProfileService
import com.carosmini.core.Profile

class LauncherActivity : AppCompatActivity() {

    private var profileService: IProfileService? = null
    private lateinit var profileLabel: TextView

    private val profileListener = object : IProfileListener.Stub() {
        override fun onProfileChanged(profile: Profile) {
            runOnUiThread { profileLabel.text = "Profile: ${profile.name}" }
        }
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            profileService = IProfileService.Stub.asInterface(service).also { svc ->
                svc.registerProfileListener(profileListener)
                val active = svc.activeProfile
                profileLabel.text = "Profile: ${active?.name ?: "Guest"}"
            }
        }

        override fun onServiceDisconnected(name: ComponentName) {
            profileService = null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_launcher)
        profileLabel = findViewById(R.id.tv_profile)

        Intent("com.carosmini.core.IProfileService").also { intent ->
            intent.setPackage("com.carosmini.core")
            bindService(intent, connection, Context.BIND_AUTO_CREATE)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        profileService?.unregisterProfileListener(profileListener)
        unbindService(connection)
    }
}
