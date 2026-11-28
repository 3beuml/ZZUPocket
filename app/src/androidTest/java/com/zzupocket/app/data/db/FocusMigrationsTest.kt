package com.zzupocket.app.data.db

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 学习记录重构 · 批次 2b 的迁移测试（规格三章）：
 * 覆盖 10→11 与 8→11 两条链，断言旧行不变、新列默认值正确
 * （placeKind/placeDetail 为空串，isBackfilled=0，pausedTotalMs=0）。
 *
 * 需要设备/模拟器：`connectedDebugAndroidTest`——已记入累计设备验证清单。
 */
@RunWith(AndroidJUnit4::class)
class FocusMigrationsTest {

    private val dbName = "focus-migrations-test"

    private val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java,
    )

    private fun insertLegacyRow(db: SupportSQLiteDatabase) {
        db.execSQL(
            "INSERT INTO focus_sessions " +
                "(tagId, tagName, phase, startedAt, endedAt, plannedSeconds, actualSeconds, " +
                "completed, sequenceInDay, note, contextRef) VALUES " +
                "(NULL, '高数', 'FOCUS', 1000, 2000, 1500, 1400, 1, 1, '', '')",
        )
    }

    private fun assertDefaultsAndLegacyRow(db: SupportSQLiteDatabase) {
        db.query(
            "SELECT placeKind, placeDetail, isBackfilled, pausedTotalMs, tagName, actualSeconds " +
                "FROM focus_sessions",
        ).use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("", c.getString(0))
            assertEquals("", c.getString(1))
            assertEquals(0, c.getInt(2))
            assertEquals(0L, c.getLong(3))
            // 旧行数据不变
            assertEquals("高数", c.getString(4))
            assertEquals(1400, c.getInt(5))
        }
    }

    @Test
    fun migrate10To11() {
        helper.createDatabase(dbName, 10).use { db -> insertLegacyRow(db) }
        val db = helper.runMigrationsAndValidate(dbName, 11, true, AppDatabase.MIGRATION_10_11)
        assertDefaultsAndLegacyRow(db)
    }

    @Test
    fun migrate8To11_chained() {
        helper.createDatabase(dbName, 8).use { db -> insertLegacyRow(db) }
        val db = helper.runMigrationsAndValidate(
            dbName,
            11,
            true,
            AppDatabase.MIGRATION_8_9,
            AppDatabase.MIGRATION_9_10,
            AppDatabase.MIGRATION_10_11,
        )
        assertDefaultsAndLegacyRow(db)
    }
}
