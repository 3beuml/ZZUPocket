package com.zzupocket.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

/**
 * 学习记录本地备份专用 DAO（P2-A）。
 *
 * 单独一个接口，不往 [FocusTagDao] / [FocusSessionDao] 上继续堆方法
 * （两个接口的函数数已接近 detekt 阈值）；只做整表读/整表替换，不参与日常读写。
 */
@Dao
interface FocusBackupDao {

    @Query("SELECT * FROM focus_tags ORDER BY sortOrder ASC, id ASC")
    suspend fun allTags(): List<FocusTagEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTags(tags: List<FocusTagEntity>)

    @Query("DELETE FROM focus_tags")
    suspend fun deleteTags()

    @Query("SELECT * FROM focus_sessions ORDER BY startedAt DESC")
    suspend fun allSessions(): List<FocusSessionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSessions(rows: List<FocusSessionEntity>)

    @Query("DELETE FROM focus_sessions")
    suspend fun deleteSessions()
}
