package com.carosmini.core.db

import androidx.room.*
import com.carosmini.core.PairedDevice

@Dao
interface DeviceLinkDao {
    @Query("SELECT * FROM device_profile_links") suspend fun getAll(): List<PairedDevice>
    @Query("SELECT * FROM device_profile_links WHERE macAddress = :mac LIMIT 1")
    suspend fun getByMac(mac: String): PairedDevice?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(device: PairedDevice)
    @Query("DELETE FROM device_profile_links WHERE macAddress = :mac") suspend fun delete(mac: String)
}
