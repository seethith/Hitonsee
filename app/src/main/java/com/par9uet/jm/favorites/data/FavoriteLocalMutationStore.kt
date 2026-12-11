package com.par9uet.jm.favorites.data

import androidx.room.withTransaction
import com.par9uet.jm.data.models.Comic
import com.par9uet.jm.database.AppDatabase
import com.par9uet.jm.database.dao.FavoriteComicDao
import com.par9uet.jm.database.dao.FavoriteFolderDao
import com.par9uet.jm.database.dao.FavoriteFolderMembershipDao
import com.par9uet.jm.database.dao.FavoriteMetadataDao
import com.par9uet.jm.database.dao.FavoriteMetadataTermDao
import com.par9uet.jm.database.model.FavoriteFolderEntity
import com.par9uet.jm.database.model.FavoriteFolderMembershipEntity
import com.par9uet.jm.database.model.FavoriteMembershipReceipt

/** Write-side local mutations for favorites membership and folder cache. */
internal class FavoriteLocalMutationStore(
    private val database: AppDatabase,
    private val comicDao: FavoriteComicDao,
    private val folderDao: FavoriteFolderDao,
    private val membershipDao: FavoriteFolderMembershipDao,
    private val metadataDao: FavoriteMetadataDao,
    private val termDao: FavoriteMetadataTermDao,
) : FavoriteLocalMutation {
    private val receipts = database.favoriteMembershipReceiptDao()

    override suspend fun addFromComic(accountId: Int, comic: Comic, folderId: Int, confirmedRemote: Boolean) {
        val now = System.currentTimeMillis()
        val item = comic.toRemoteItem()
        val metadata = FavoriteMetadataPayload(
            albumId = comic.id,
            title = comic.name,
            description = comic.description,
            authors = comic.authorList,
            tags = comic.tagList,
            roles = comic.roleList,
            works = comic.workList,
        )
        database.withTransaction {
            comicDao.upsert(item.toComicEntity(accountId, 0, now, null, keepFullMetadata = true).copy(
                metadataComplete = true,
                metadataUpdatedAt = now,
            ))
            metadataDao.upsert(metadata.toEntity(accountId, now))
            termDao.replaceTerms(accountId, comic.id, metadata.toTerms(accountId, item))
            // 新收藏置顶：云端同步后服务端把最新收藏放在列表首位（remoteOrder 从 0 起）。
            // 本地预览用 MIN(remoteOrder) - 1 抢占队首，与硬编码 0 不同——0 会与云端 0 号位
            // 并列，再被 albumId ASC 顶到第二位，直到下一次同步才归位。连续本地收藏依次
            // 递减，顺序仍然正确；下一次同步按服务端真实顺序整表重写归位。
            val allOrder = membershipDao.minRemoteOrder(accountId, FAVORITE_SCOPE_ALL) - 1
            val folderOrder = if (folderId == FAVORITE_SCOPE_ALL) {
                allOrder
            } else {
                membershipDao.minRemoteOrder(accountId, folderId) - 1
            }
            membershipDao.upsertAll(
                buildList {
                    add(FavoriteFolderMembershipEntity(accountId, FAVORITE_SCOPE_ALL, comic.id, allOrder, now))
                    if (folderId != FAVORITE_SCOPE_ALL) {
                        add(FavoriteFolderMembershipEntity(accountId, folderId, comic.id, folderOrder, now))
                    }
                }
            )
            if (confirmedRemote) {
                receipts.upsert(FavoriteMembershipReceipt(accountId, comic.id, collected = true, acknowledgedAt = now))
            } else {
                receipts.deleteByIds(accountId, listOf(comic.id))
            }
        }
    }

    override suspend fun remove(accountId: Int, albumIds: Collection<Int>, confirmedRemote: Boolean) {
        if (albumIds.isEmpty()) return
        val now = System.currentTimeMillis()
        database.withTransaction {
            for (ids in albumIds.distinct().chunked(500)) {
                membershipDao.deleteForAlbums(accountId, ids)
                comicDao.deleteByIds(accountId, ids)
                metadataDao.deleteByIds(accountId, ids)
                ids.forEach { termDao.deleteForAlbum(accountId, it) }
                if (confirmedRemote) {
                    ids.forEach { albumId ->
                        receipts.upsert(FavoriteMembershipReceipt(accountId, albumId, collected = false, acknowledgedAt = now))
                    }
                } else {
                    receipts.deleteByIds(accountId, ids)
                }
            }
        }
    }

    override suspend fun acknowledgeCollected(accountId: Int, albumId: Int, fallbackComic: Comic?) {
        database.withTransaction {
            val exists = comicDao.getByIds(accountId, listOf(albumId)).isNotEmpty()
            if (!exists && fallbackComic?.id == albumId) {
                addFromComic(accountId, fallbackComic, confirmedRemote = true)
                return@withTransaction
            }
            val now = System.currentTimeMillis()
            if (exists && !membershipDao.contains(accountId, FAVORITE_SCOPE_ALL, albumId)) {
                val order = membershipDao.minRemoteOrder(accountId, FAVORITE_SCOPE_ALL) - 1
                membershipDao.upsertAll(listOf(FavoriteFolderMembershipEntity(accountId, FAVORITE_SCOPE_ALL, albumId, order, now)))
            }
            receipts.upsert(FavoriteMembershipReceipt(accountId, albumId, collected = true, acknowledgedAt = now))
        }
    }

    override suspend fun moveToFolder(accountId: Int, albumId: Int, folderId: Int) {
        if (folderId == FAVORITE_SCOPE_ALL) return
        val now = System.currentTimeMillis()
        database.withTransaction {
            membershipDao.deleteNonDefaultForAlbum(accountId, albumId)
            membershipDao.upsertAll(
                listOf(
                    FavoriteFolderMembershipEntity(
                        accountId = accountId,
                        folderId = folderId,
                        albumId = albumId,
                        // Do not fake 'newest/order 0': append after MAX(remoteOrder) of the
                        // folder items we currently know until the next server sync confirms
                        // the real order. Computed inside the same transaction as the insert.
                        remoteOrder = nextTemporaryRemoteOrder(
                            membershipDao.maxRemoteOrder(accountId, folderId)
                        ),
                        lastSyncedAt = now,
                    )
                )
            )
        }
    }

    override suspend fun cacheFolder(accountId: Int, folderId: Int, name: String) {
        if (accountId <= 0 || folderId <= FAVORITE_SCOPE_ALL || name.isBlank()) return
        folderDao.upsertAll(
            listOf(FavoriteFolderEntity(accountId, folderId, name, System.currentTimeMillis()))
        )
    }

    override suspend fun cacheFolders(accountId: Int, folders: Map<Int, String>) {
        if (accountId <= 0 || folders.isEmpty()) return
        database.withTransaction {
            val existingNames = folderDao.getAll(accountId).associate { it.folderId to it.name }
            val now = System.currentTimeMillis()
            val changed = folders.mapNotNull { (id, name) ->
                if (id <= FAVORITE_SCOPE_ALL || name.isBlank() || existingNames[id] == name) {
                    null
                } else {
                    FavoriteFolderEntity(accountId, id, name, now)
                }
            }
            if (changed.isNotEmpty()) folderDao.upsertAll(changed)
        }
    }

    override suspend fun renameFolder(accountId: Int, folderId: Int, name: String) {
        if (accountId <= 0 || folderId <= FAVORITE_SCOPE_ALL || name.isBlank()) return
        cacheFolder(accountId, folderId, name)
    }

    override suspend fun removeFolder(accountId: Int, folderId: Int) {
        if (accountId <= 0 || folderId <= FAVORITE_SCOPE_ALL) return
        database.withTransaction {
            membershipDao.deleteForScope(accountId, folderId)
            folderDao.deleteByIds(accountId, listOf(folderId))
        }
    }
}
