package com.sibaqalmaalumat.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.sibaqalmaalumat.app.data.local.SibaqDatabase
import com.sibaqalmaalumat.app.data.local.TokenCipher
import com.sibaqalmaalumat.app.data.repository.TeamRepository
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Konan mandatory feature 2026-12-16 (at 42a96f6f52): edit + leave the
 * team after creating it. Before this, the team branch of TeamScreen
 * showed only the card + battles and leaveTeam had no UI caller, so a
 * typo in the team name/avatar was permanent short of clearing app data.
 *
 * Acceptance proven here at the repository level (the UI wires the same
 * two calls from buttons inside the team card):
 * - editing name/avatar saves both and KEEPS the current team code
 *   (no new code is generated), and the settings mirror follows;
 * - leaving returns to the no-team (creation) state: myTeam() is null
 *   and the settings mirror is empty, and a fresh team can be created.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class KonanTeamEditLeave20261216Test {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val isolated = IsolatedSettingsStore(context)

    private class FakeCipher : TokenCipher {
        override fun encrypt(plaintext: String): String = TokenCipher.PREFIX + plaintext.reversed()
        override fun decrypt(stored: String): String? =
            if (!isEncrypted(stored)) null else stored.removePrefix(TokenCipher.PREFIX).reversed()
    }

    private fun repo(): TeamRepository =
        TeamRepository(isolated.create(FakeCipher()), SibaqDatabase.inMemory(context))

    @After fun tearDown() = isolated.close()

    @Test fun `edit saves name and avatar and keeps the team code`() = runBlocking {
        val settings = isolated.create(FakeCipher())
        val repo = TeamRepository(settings, SibaqDatabase.inMemory(context))
        assertTrue(repo.createTeam("فريق الأبطال", "⭐"))
        val created = repo.myTeam()
        assertNotNull(created)
        val codeBefore = created!!.code
        assertTrue(codeBefore.isNotBlank())

        assertTrue(repo.updateTeam("فريق النور", "🌙"))

        val edited = repo.myTeam()
        assertNotNull(edited)
        assertEquals("فريق النور", edited!!.name)
        assertEquals("🌙", edited.avatarId)
        assertEquals("edit must keep the current code, never generate a new one", codeBefore, edited.code)
        assertEquals("فريق النور|🌙|$codeBefore", settings.getString("sibaq_team"))
    }

    @Test fun `edit refuses a blank name and refuses when there is no team`() = runBlocking {
        val repo = repo()
        assertFalse("no team yet: nothing to edit", repo.updateTeam("اسم", "⭐"))
        assertNull(repo.myTeam())

        assertTrue(repo.createTeam("فريق الأبطال", "⭐"))
        val codeBefore = repo.myTeam()!!.code
        assertFalse(repo.updateTeam("   ", "🌙"))
        val after = repo.myTeam()!!
        assertEquals("فريق الأبطال", after.name)
        assertEquals("⭐", after.avatarId)
        assertEquals(codeBefore, after.code)
    }

    @Test fun `leave returns to the creation state and a new team can be created`() = runBlocking {
        val settings = isolated.create(FakeCipher())
        val repo = TeamRepository(settings, SibaqDatabase.inMemory(context))
        assertTrue(repo.createTeam("فريق الأبطال", "⭐"))
        assertNotNull(repo.myTeam())

        repo.leaveTeam()

        assertNull("after leaving there is no team: the creation form shows again", repo.myTeam())
        assertEquals("", settings.getString("sibaq_team"))

        assertTrue(repo.createTeam("فريق جديد", "🦅"))
        val recreated = repo.myTeam()
        assertNotNull(recreated)
        assertEquals("فريق جديد", recreated!!.name)
        assertEquals("🦅", recreated.avatarId)
    }
}
