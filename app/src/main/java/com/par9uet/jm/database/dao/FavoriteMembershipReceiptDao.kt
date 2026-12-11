package com.par9uet.jm.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.par9uet.jm.database.model.FavoriteMembershipReceipt

@Dao
interface FavoriteMembershipReceiptDao {
    @Query("SELECT * FROM favorite_membership_receipts WHERE accountId = :accountId")
    suspend fun getAll(accountId: Int): List<FavoriteMembershipReceipt>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(receipt: FavoriteMembershipReceipt)

    @Query("DELETE FROM favorite_membership_receipts WHERE accountId = :accountId AND albumId IN (:albumIds)")
    suspend fun deleteByIds(accountId: Int, albumIds: List<Int>)
}
