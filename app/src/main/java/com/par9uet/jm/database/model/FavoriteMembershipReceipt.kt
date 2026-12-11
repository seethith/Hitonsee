package com.par9uet.jm.database.model

import androidx.room.Entity

/** Latest acknowledged cloud membership change. An uncollect remains after the comic is removed. */
@Entity(
    tableName = "favorite_membership_receipts",
    primaryKeys = ["accountId", "albumId"],
)
data class FavoriteMembershipReceipt(
    val accountId: Int,
    val albumId: Int,
    val collected: Boolean,
    val acknowledgedAt: Long,
)
