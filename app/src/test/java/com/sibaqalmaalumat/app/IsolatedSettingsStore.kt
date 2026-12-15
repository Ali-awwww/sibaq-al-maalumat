package com.sibaqalmaalumat.app

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.emptyPreferences
import com.sibaqalmaalumat.app.data.local.SettingsStore
import com.sibaqalmaalumat.app.data.local.TokenCipher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.io.File
import java.nio.file.Files

/**
 * Per-test DataStore isolation (round-2 package E).
 *
 * The production `preferencesDataStore` delegates are process-wide
 * singletons bound to the first Context's files dir. Robolectric gives
 * every test method its own temp dataDir and deletes it afterwards, so
 * in a full-suite run the cached delegate kept writing into a deleted
 * directory ("Unable to rename .../sibaq_tokens.preferences_pb.tmp")
 * and poisoned every later test in the class — the legacy-session
 * migration test passed alone and failed in the suite. The
 * Application's async initialize() writer also shares those files.
 *
 * Each test-class instance (JUnit creates one per method) owns one of
 * these: two DataStores backed by unique temp files that no other
 * test, class, or the Application can touch. [create] always reuses
 * the same two DataStore instances, so several SettingsStore wrappers
 * in one test still see one consistent store.
 */
class IsolatedSettingsStore(private val context: Context) {

    private val dir: File = Files.createTempDirectory("sibaq-settings-test").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val settingsDataStore = PreferenceDataStoreFactory.create(
        corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
        scope = scope,
    ) { File(dir, "sibaq_prefs.preferences_pb") }

    private val tokenDataStore = PreferenceDataStoreFactory.create(
        corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
        scope = scope,
    ) { File(dir, "sibaq_tokens.preferences_pb") }

    fun create(tokenCipher: TokenCipher): SettingsStore =
        SettingsStore(context, tokenCipher, settingsDataStore, tokenDataStore)

    /** Cancel the DataStore scope and remove the temp files. */
    fun close() {
        scope.cancel()
        dir.deleteRecursively()
    }
}
