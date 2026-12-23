package com.zzupocket.app.ui.settings

import com.zzupocket.app.data.repo.FocusRepository
import com.zzupocket.app.data.prefs.FocusAutoBackupStore
import com.zzupocket.app.domain.FocusBackup
import androidx.lifecycle.viewModelScope
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.nio.file.Files

/** [FocusBackupViewModel] 的纯 JVM 单测：解析校验、确认前不写库、恢复前留快照、失败不动数据。 */
class FocusBackupViewModelTest : com.zzupocket.app.ViewModelTestBase() {

    private val dispatcher = StandardTestDispatcher()
    private val created = mutableListOf<FocusBackupViewModel>()
    private lateinit var autoDir: java.io.File
    private lateinit var autoStore: FocusAutoBackupStore

    private val backup = FocusBackup.FocusBackupData(
        exportedAt = 1_766_000_000_000L,
        appVersion = "0.42.0",
        zoneId = "Asia/Shanghai",
        tags = listOf(FocusBackup.TagBackup(id = 1, name = "数学", sortOrder = 1, createdAt = 1L)),
        records = listOf(
            FocusBackup.RecordBackup(
                id = 10, tagId = 1, tagName = "数学", phase = "FOCUS",
                startedAt = 1_766_000_000_000L, endedAt = 1_766_003_600_000L,
                actualSeconds = 3600, completed = true,
            ),
        ),
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        autoDir = Files.createTempDirectory("focus-backup-vm-test").toFile()
        autoStore = FocusAutoBackupStore(autoDir)
    }

    @After
    fun tearDown() {
        created.forEach { runCatching { it.viewModelScope.cancel() } }
        created.clear()
        autoDir.deleteRecursively()
        Dispatchers.resetMain()
    }

    private fun makeVm(repo: FocusRepository): FocusBackupViewModel =
        FocusBackupViewModel(
            repo = repo,
            autoBackup = autoStore,
            now = { 1_766_000_000_000L },
            appVersion = "0.42.0",
            zoneId = "Asia/Shanghai",
        )
            .also { created += it }

    @Test
    fun `导出返回可解码的备份文本`() = runTest(dispatcher) {
        val repo = mockk<FocusRepository>()
        coEvery { repo.exportBackup(any(), any(), any()) } returns backup
        val vm = makeVm(repo)

        val text = vm.exportText()

        assertNotNull(text)
        assertEquals(backup, FocusBackup.decode(text!!))
        assertNull(vm.ui.value.error)
    }

    @Test
    fun `损坏文件不进入待确认状态`() = runTest(dispatcher) {
        val repo = mockk<FocusRepository>(relaxed = true)
        val vm = makeVm(repo)

        vm.parseForRestore("not a backup")

        assertNull(vm.ui.value.pendingRestore)
        assertNotNull(vm.ui.value.error)
        coVerify(exactly = 0) { repo.restoreBackup(any()) }
    }

    @Test
    fun `解析通过只进入待确认不写库`() = runTest(dispatcher) {
        val repo = mockk<FocusRepository>(relaxed = true)
        val vm = makeVm(repo)

        vm.parseForRestore(FocusBackup.encode(backup))

        assertNotNull(vm.ui.value.pendingRestore)
        assertNull(vm.ui.value.error)
        coVerify(exactly = 0) { repo.restoreBackup(any()) }
    }

    @Test
    fun `确认恢复后写入备份并保留恢复前快照`() = runTest(dispatcher) {
        val repo = mockk<FocusRepository>(relaxed = true)
        coEvery { repo.exportBackup(any(), any(), any()) } returns backup
        coEvery { repo.restoreBackup(any()) } returns Unit
        val vm = makeVm(repo)
        vm.parseForRestore(FocusBackup.encode(backup))
        advanceUntilIdle()

        vm.confirmRestore()
        advanceUntilIdle()

        coVerify(exactly = 1) { repo.restoreBackup(backup) }
        assertNotNull(vm.ui.value.lastAutoSnapshotName)
        assertEquals(1, vm.ui.value.autoSnapshots.size)
        assertNotNull(autoStore.read(vm.ui.value.autoSnapshots.first().name))
        assertNull(vm.ui.value.pendingRestore)
        assertTrue(vm.ui.value.message!!.contains("1 条学习记录"))
        assertNull(vm.ui.value.error)
    }

    @Test
    fun `恢复失败时提示错误且不清空待确认状态`() = runTest(dispatcher) {
        val repo = mockk<FocusRepository>(relaxed = true)
        coEvery { repo.exportBackup(any(), any(), any()) } returns backup
        coEvery { repo.restoreBackup(any()) } throws IllegalStateException("db error")
        val vm = makeVm(repo)
        vm.parseForRestore(FocusBackup.encode(backup))
        advanceUntilIdle()

        vm.confirmRestore()
        advanceUntilIdle()

        assertNotNull(vm.ui.value.error)
        assertNotNull(vm.ui.value.pendingRestore)
        assertNull(vm.ui.value.message)
    }

    @Test
    fun `恢复前快照落盘失败时不写库并报错`() = runTest(dispatcher) {
        val repo = mockk<FocusRepository>(relaxed = true)
        coEvery { repo.exportBackup(any(), any(), any()) } returns backup
        // 用一个不可写的目录：指向一个已存在的普通文件，mkdirs/写入都会失败
        val blocker = java.io.File(autoDir, "blocker").apply { writeText("x") }
        val failingStore = FocusAutoBackupStore(java.io.File(blocker, "child"))
        val vm = FocusBackupViewModel(
            repo = repo,
            autoBackup = failingStore,
            now = { 1_766_000_000_000L },
            appVersion = "0.42.0",
            zoneId = "Asia/Shanghai",
        ).also { created += it }
        vm.parseForRestore(FocusBackup.encode(backup))
        advanceUntilIdle()

        vm.confirmRestore()
        advanceUntilIdle()

        coVerify(exactly = 0) { repo.restoreBackup(any()) }
        assertNotNull(vm.ui.value.error)
        assertNotNull(vm.ui.value.pendingRestore)
        assertNull(vm.ui.value.lastAutoSnapshotName)
    }

    @Test
    fun `自动快照可被选中回滚且走同样的校验确认`() = runTest(dispatcher) {
        val repo = mockk<FocusRepository>(relaxed = true)
        coEvery { repo.exportBackup(any(), any(), any()) } returns backup
        val snap = autoStore.save(FocusBackup.encode(backup), 1_766_000_000_000L)!!
        val vm = makeVm(repo)
        assertEquals(1, vm.ui.value.autoSnapshots.size)

        vm.parseAutoSnapshotForRestore(snap.name)
        advanceUntilIdle()

        assertNotNull(vm.ui.value.pendingRestore)
        assertEquals(snap.name, vm.ui.value.lastRestoreLabel)
        coVerify(exactly = 0) { repo.restoreBackup(any()) }
    }

    @Test
    fun `读取不存在的自动快照给错误提示不写库`() = runTest(dispatcher) {
        val repo = mockk<FocusRepository>(relaxed = true)
        val vm = makeVm(repo)

        vm.parseAutoSnapshotForRestore("focus_auto_before_restore_missing.json")

        assertNotNull(vm.ui.value.error)
        assertNull(vm.ui.value.pendingRestore)
        coVerify(exactly = 0) { repo.restoreBackup(any()) }
    }
}
