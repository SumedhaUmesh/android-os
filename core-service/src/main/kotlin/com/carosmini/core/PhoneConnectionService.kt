package com.carosmini.core

import android.app.Service
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.RemoteCallbackList
import com.carosmini.core.db.CarOsDatabase
import com.carosmini.core.db.toEntity
import com.carosmini.core.db.toParcelable
import kotlinx.coroutines.*

class PhoneConnectionService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val listeners = RemoteCallbackList<IPhoneConnectionListener>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var disconnectRunnable: Runnable? = null
    private var currentDevice: PairedDevice? = null

    private val btReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // getParcelableExtra is safe here — we only use btDevice.address below,
            // which does not require BLUETOOTH_CONNECT. We deliberately avoid .name.
            @Suppress("DEPRECATION")
            val device: BluetoothDevice =
                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE) ?: return
            when (intent.action) {
                BluetoothDevice.ACTION_ACL_CONNECTED -> handleConnected(device)
                BluetoothDevice.ACTION_ACL_DISCONNECTED -> handleDisconnected(device)
            }
        }
    }

    private val binder = object : IPhoneConnectionService.Stub() {

        // Returns only DB records (devices that have been explicitly linked).
        // The launcher reads bondedDevices directly since it holds BLUETOOTH_CONNECT.
        override fun getPairedDevices(): List<PairedDevice> = runBlocking(Dispatchers.IO) {
            CarOsDatabase.getInstance(this@PhoneConnectionService)
                .deviceLinkDao().getAll().map { it.toParcelable() }
        }

        override fun linkDeviceToProfile(macAddress: String, displayName: String, profileId: Int) {
            scope.launch {
                val db = CarOsDatabase.getInstance(this@PhoneConnectionService)
                // Always update displayName — the launcher read it with BLUETOOTH_CONNECT
                // so this is the only place we get the real human-readable name.
                val updated = (db.deviceLinkDao().getByMac(macAddress)?.toParcelable()
                    ?: PairedDevice(macAddress = macAddress, displayName = displayName))
                    .copy(displayName = displayName, linkedProfileId = profileId)
                db.deviceLinkDao().upsert(updated.toEntity())
            }
        }

        override fun getCurrentlyConnectedDevice(): PairedDevice? = currentDevice

        override fun registerConnectionListener(listener: IPhoneConnectionListener?) {
            listeners.register(listener)
        }

        override fun unregisterConnectionListener(listener: IPhoneConnectionListener?) {
            listeners.unregister(listener)
        }
    }

    override fun onCreate() {
        super.onCreate()
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
        }
        registerReceiver(btReceiver, filter)
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onDestroy() {
        super.onDestroy()
        unregisterReceiver(btReceiver)
        scope.cancel()
        listeners.kill()
    }

    private fun handleConnected(btDevice: BluetoothDevice) {
        disconnectRunnable?.let { mainHandler.removeCallbacks(it) }
        disconnectRunnable = null

        scope.launch {
            val db = CarOsDatabase.getInstance(this@PhoneConnectionService)
            // Use address only — reading .name requires BLUETOOTH_CONNECT which
            // core-service does not hold. The launcher stores the display name when
            // it calls linkDeviceToProfile, so DB records have the real name.
            val linked = db.deviceLinkDao().getByMac(btDevice.address)?.toParcelable()
                ?: PairedDevice(macAddress = btDevice.address, displayName = btDevice.address)
            currentDevice = linked

            if (linked.linkedProfileId != -1) {
                sendBroadcast(Intent("com.carosmini.core.ACTION_SET_PROFILE").apply {
                    putExtra("profileId", linked.linkedProfileId)
                })
            }

            val count = listeners.beginBroadcast()
            repeat(count) { i -> listeners.getBroadcastItem(i).onDeviceConnected(linked) }
            listeners.finishBroadcast()
        }
    }

    private fun handleDisconnected(btDevice: BluetoothDevice) {
        val device = currentDevice ?: return
        if (device.macAddress != btDevice.address) return

        disconnectRunnable = Runnable {
            currentDevice = null
            sendBroadcast(Intent("com.carosmini.core.ACTION_REVERT_PROFILE"))
            val count = listeners.beginBroadcast()
            repeat(count) { i -> listeners.getBroadcastItem(i).onDeviceDisconnected(device) }
            listeners.finishBroadcast()
        }.also { mainHandler.postDelayed(it, 30_000L) }
    }
}
