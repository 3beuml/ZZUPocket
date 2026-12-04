package com.zzupocket.app.data.prefs

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** AI 配置引导的持久化：默认未展示，写入一次后永久为 true。 */
class NewsPrefsStoreTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun `AI 引导默认未展示写入后永久为 true`() = runTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val store = NewsPrefsStore(
                PreferenceDataStoreFactory.create(
                    scope = scope,
                    produceFile = { File(temporaryFolder.root, "news_prefs.preferences_pb") },
                ),
                Json { ignoreUnknownKeys = true; encodeDefaults = true },
            )

            assertFalse(store.aiGuideShown.first())

            store.markAiGuideShown()
            assertTrue(store.aiGuideShown.first())

            // 再写一次仍为 true，且不会因为重复调用变回 false。
            store.markAiGuideShown()
            assertTrue(store.aiGuideShown.first())
        } finally {
            scope.cancel()
        }
    }
}
