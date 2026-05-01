package com.carosmini.core.db

import androidx.room.*
import com.carosmini.core.Profile
import kotlinx.coroutines.flow.Flow

@Dao
interface ProfileDao {
    @Query("SELECT * FROM profiles") fun getAll(): Flow<List<Profile>>
    @Query("SELECT * FROM profiles WHERE isDefault = 1 LIMIT 1") suspend fun getDefault(): Profile?
    @Query("SELECT * FROM profiles WHERE id = :id LIMIT 1") suspend fun getById(id: Int): Profile?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insert(profile: Profile): Long
    @Delete suspend fun delete(profile: Profile)
    @Query("UPDATE profiles SET isDefault = 0") suspend fun clearDefault()
    @Query("UPDATE profiles SET isDefault = 1 WHERE id = :id") suspend fun setDefault(id: Int)
}
