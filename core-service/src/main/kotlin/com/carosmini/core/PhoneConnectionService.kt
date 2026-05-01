package com.carosmini.core

import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.RemoteCallbackList
import com.carosmini.core.db.CarOsDatabase
import kotlinx.coroutines.*

class PhoneConnectionService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val listeners = RemoteCallbackList<IPhoneConnectionListener>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var disconnectRunnable: Runnable? = null
    private var currentDevice: PairedDevice? = null

    private val btReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val device: BluetoothDevice = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                ?: return
            when (intent.action) {
                BluetoothDevice.ACTION_ACL_CONNECTED -> handleConnected(device)
                BluetoothDevice.ACTION_ACL_DISCONNECTED -> handleDisconnected(device)
            }
        }
    }

    private val binder = object : IPhoneConnectionService.Stub() {

        override fun getPairedDevices(): List<PairedDevice> {
            val bonded = BluetoothAdapter.getDefaultAdapter()?.bondedDevices ?: emptySet()
            return runBlocking(scope.coroutineContext) {
                val db = CarOsDatabase.getInstance(this@PhoneConnectionService)
                bonded.map { bt ->
                    db.deviceLinkDao().getByMac(bt.address)
                        ?: PairedDevice(macAddress = bt.address, displayName = bt.name ?: bt.address)
                }
            }
        }

        override fun linkDeviceToProfile(macAddress: String, profileId: Int) {
            scope.launch {
                val db = CarOsDatabase.getInstance(this@PhoneConnectionService)
                val existing = db.deviceLinkDao().getByMac(macAddress)
                    ?: PairedDevice(macAddress = macAddress, displayName = macAddress)
                db.deviceLinkDao().upsert(existing.copy(linkedProfileId = profileId))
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
            val linked = db.deviceLinkDao().getByMac(btDevice.address)
                ?: PairedDevice(macAddress = btDevice.address, displayName = btDevice.name ?: btDevice.address)
            currentDevice = linked

            // If linked to a profile, activate it
            if (linked.linkedProfileId != -1) {
                val profileIntent = Intent("com.carosmini.core.ACTION_SET_PROFILE")
                profileIntent.putExtra("profileId", linked.linkedProfileId)
                sendBroadcast(profileIntent)
            }

            val count = listeners.beginBroadcast()
            repeat(count) { i -> listeners.getBroadcastItem(i).onDeviceConnected(linked) }
            listeners.finishBroadcast()
        }
    }

    private fun handleDisconnected(btDevice: BluetoothDevice) {
        val device = currentDevice ?: return
        if (device.macAddress != btDevice.address) return

        // 30-second grace period before reverting to default profile
        disconnectRunnable = Runnable {
            currentDevice = null
            val profileIntent = Intent("com.carosmini.core.ACTION_REVERT_PROFILE")
            sendBroadcast(profileIntent)

            val count = listeners.beginBroadcast()
            repeat(count) { i -> listeners.getBroadcastItem(i).onDeviceDisconnected(device) }
            listeners.finishBroadcast()
        }.also { mainHandler.postDelayed(it, 30_000L) }
    }
}
