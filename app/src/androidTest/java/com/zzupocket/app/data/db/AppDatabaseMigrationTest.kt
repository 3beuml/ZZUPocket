package com.zzupocket.app.data.db

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Room 10 → 11 → 12 的真机迁移测试。
 *
 * v11 是 main 的学习记录重构（focus_sessions 加四列），v12 才加资讯雷达的
 * news_articles 表。覆盖两条路径：
 * 1. 正式用户：v10 → v11（main 四列）→ v12（建 news 表）；
 * 2. 开发机：v11 已含 news 表（旧 PR 的 v11）→ v12，IF NOT EXISTS 不能炸、旧资讯不丢。
 *
 * 断言旧行不丢、focus 新列默认值正确、news 表存在。
 */
@RunWith(AndroidJUnit4::class)
class AppDatabaseMigrationTest {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java,
    )

    private fun insertFocusRow(db: SupportSQLiteDatabase) {
        db.execSQL(
            "INSERT INTO focus_sessions " +
                "(tagId, tagName, phase, startedAt, endedAt, plannedSeconds, actualSeconds, " +
                "completed, sequenceInDay, note, contextRef) VALUES " +
                "(NULL, '高数', 'FOCUS', 1000, 2000, 1500, 1400, 1, 1, '', '')",
        )
    }

    private fun createNewsTable(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `news_articles` (" +
                "`id` TEXT NOT NULL, `title` TEXT NOT NULL, `url` TEXT NOT NULL, " +
                "`publishedAt` TEXT NOT NULL, `section` TEXT NOT NULL, `publisher` TEXT NOT NULL, " +
                "`excerpt` TEXT NOT NULL, `body` TEXT NOT NULL, `category` TEXT NOT NULL, " +
                "`keyPoints` TEXT NOT NULL, `eventDate` TEXT, `eventPlace` TEXT, " +
                "`fetchedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        )
    }

    private fun assertNewsTable(db: SupportSQLiteDatabase) {
        db.query("SELECT name FROM sqlite_master WHERE type = 'table' AND name = 'news_articles'").use { cursor ->
            assertTrue("迁移后应存在 news_articles 表", cursor.moveToFirst())
        }
    }

    @Test
    fun migrate10To12KeepsOldRowsAndCreatesNewsTable() {
        val databaseName = "migration-10-12-test.db"
        helper.createDatabase(databaseName, 10).apply {
            execSQL(
                "INSERT INTO kv_cache (`key`, `payload`, `fetchedAt`, `ttlSeconds`) " +
                    "VALUES ('migration-probe', 'kept', 0, 0)",
            )
            insertFocusRow(this)
            close()
        }

        helper.runMigrationsAndValidate(
            databaseName,
            12,
            true,
            AppDatabase.MIGRATION_10_11,
            AppDatabase.MIGRATION_11_12,
        ).use { db ->
            db.query("SELECT `payload` FROM kv_cache WHERE `key` = 'migration-probe'").use { cursor ->
                assertTrue("旧表数据在迁移后应保留", cursor.moveToFirst())
                assertEquals("kept", cursor.getString(0))
            }
            db.query(
                "SELECT placeKind, placeDetail, isBackfilled, pausedTotalMs, tagName, actualSeconds " +
                    "FROM focus_sessions",
            ).use { cursor ->
                assertTrue("旧专注记录在迁移后应保留", cursor.moveToFirst())
                assertEquals("", cursor.getString(0))
                assertEquals("", cursor.getString(1))
                assertEquals(0, cursor.getInt(2))
                assertEquals(0L, cursor.getLong(3))
                assertEquals("高数", cursor.getString(4))
                assertEquals(1400, cursor.getInt(5))
            }
            assertNewsTable(db)
        }
    }

    @Test
    fun migrateHybridV11WithNewsButNoFocusColumnsTo12() {
        val databaseName = "migration-11-hybrid-12-test.db"
        helper.createDatabase(databaseName, 10).apply {
            // 模拟开发机上的 124 包：v10 基础 + 旧 PR 的 news 表，user_version 已是 11，
            // 但没有 main v11 的 focus 四列（它基于 0.36.7）。
            insertFocusRow(this)
            createNewsTable(this)
            execSQL(
                "INSERT INTO news_articles " +
                    "(id, title, url, publishedAt, section, publisher, excerpt, body, category, " +
                    "keyPoints, eventDate, eventPlace, fetchedAt) VALUES " +
                    "('dev-probe', '旧资讯', 'https://example.com/a', '2026-11-24', 'NOTICE', '教务处', " +
                    "'摘要', '正文', 'OTHER', '[]', NULL, NULL, 1)",
            )
            execSQL("PRAGMA user_version = 11")
            close()
        }

        helper.runMigrationsAndValidate(
            databaseName,
            12,
            true,
            AppDatabase.MIGRATION_11_12,
        ).use { db ->
            assertNewsTable(db)
            db.query("SELECT title FROM news_articles WHERE id = 'dev-probe'").use { cursor ->
                assertTrue("旧 v11 已有的资讯不能丢", cursor.moveToFirst())
                assertEquals("旧资讯", cursor.getString(0))
            }
            db.query(
                "SELECT placeKind, placeDetail, isBackfilled, pausedTotalMs, tagName " +
                    "FROM focus_sessions",
            ).use { cursor ->
                assertTrue("旧专注记录在迁移后应保留", cursor.moveToFirst())
                assertEquals("", cursor.getString(0))
                assertEquals("", cursor.getString(1))
                assertEquals(0, cursor.getInt(2))
                assertEquals(0L, cursor.getLong(3))
                assertEquals("高数", cursor.getString(4))
            }
        }
    }
}
