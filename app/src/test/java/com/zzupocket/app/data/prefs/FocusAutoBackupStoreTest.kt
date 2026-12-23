package com.zzupocket.app.data.prefs

import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** [FocusAutoBackupStore] 的文件层测试：写入/读取/裁剪/非法文件名。 */
class FocusAutoBackupStoreTest {

    private lateinit var dir: java.io.File
    private lateinit var store: FocusAutoBackupStore

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("focus-auto-backup-test").toFile()
        store = FocusAutoBackupStore(dir)
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    @Test
    fun `写入后可读回同样内容`() {
        val snap = store.save("{\"a\":1}", 1_766_000_000_000L)
        assertNotNull(snap)
        assertEquals("{\"a\":1}", store.read(snap!!.name))
        assertEquals(1, store.list().size)
        assertEquals(snap.name, store.list().first().name)
    }

    @Test
    fun `文件名带毫秒时间戳且新快照排在前面`() {
        val a = store.save("a", 1_766_000_000_000L)!!
        val b = store.save("b", 1_766_000_000_001L)!!
        assertTrue(b.name > a.name)
        assertEquals(listOf(b.name, a.name), store.list().map { it.name })
    }

    @Test
    fun `超过上限时只保留最新几份`() {
        val names = (0 until FocusAutoBackupStore.MAX_KEEP + 3).map { i ->
            store.save("snap-$i", 1_766_000_000_000L + i)!!.name
        }
        val listed = store.list().map { it.name }
        assertEquals(FocusAutoBackupStore.MAX_KEEP, listed.size)
        assertEquals(names.takeLast(FocusAutoBackupStore.MAX_KEEP).reversed(), listed)
        // 最旧的已被清掉
        assertNull(store.read(names.first()))
    }

    @Test
    fun `目录不存在时自动创建`() {
        val missing = java.io.File(dir, "nested/auto")
        val s = FocusAutoBackupStore(missing)
        assertTrue(s.list().isEmpty())
        assertNotNull(s.save("x", 1L))
        assertEquals("x", s.read(s.list().first().name))
    }

    @Test
    fun `非法文件名不读也不穿越目录`() {
        assertNull(store.read("../secret.json"))
        assertNull(store.read("other.json"))
        assertNull(store.read("focus_auto_before_restore_evil.json/../../x"))
        assertNull(store.read("focus_auto_before_restore_nope.json"))
    }

    @Test
    fun `目录里的其他文件不会被列出`() {
        dir.mkdirs()
        java.io.File(dir, "unrelated.txt").writeText("x")
        assertTrue(store.list().isEmpty())
    }
}
