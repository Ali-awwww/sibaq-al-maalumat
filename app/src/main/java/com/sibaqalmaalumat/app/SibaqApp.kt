package com.sibaqalmaalumat.app

import android.app.Application
import android.content.Context
import com.sibaqalmaalumat.app.data.local.BankLoader
import com.sibaqalmaalumat.app.data.local.LegacyMigration
import com.sibaqalmaalumat.app.data.local.SettingsStore
import com.sibaqalmaalumat.app.data.local.SibaqDatabase
import com.sibaqalmaalumat.app.data.remote.SupabaseAuth
import com.sibaqalmaalumat.app.data.remote.SupabaseClient
import com.sibaqalmaalumat.app.data.remote.SupabaseDailyStore
import com.sibaqalmaalumat.app.data.remote.UrlConnectionTransport
import com.sibaqalmaalumat.app.data.repository.AsyncRepository
import com.sibaqalmaalumat.app.data.repository.DailyRepository
import com.sibaqalmaalumat.app.data.repository.OnlineRepository
import com.sibaqalmaalumat.app.data.repository.PowerRepository
import com.sibaqalmaalumat.app.data.repository.ProfileRepository
import com.sibaqalmaalumat.app.data.repository.QuestRepository
import com.sibaqalmaalumat.app.data.repository.QuestionRepository
import com.sibaqalmaalumat.app.data.repository.TeamRepository
import com.sibaqalmaalumat.app.data.repository.TeacherRepository
import com.sibaqalmaalumat.app.data.repository.WeeklyLeagueRepository
import com.sibaqalmaalumat.app.domain.model.Profile
import com.sibaqalmaalumat.app.util.Haptics
import com.sibaqalmaalumat.app.util.Sounds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * Single centralized container (SPEC §6.1 builder's decision: no Hilt/Koin).
 * Owns the database, repositories, settings and sound/haptic helpers.
 */
class AppContainer(private val context: Context) {

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val db: SibaqDatabase by lazy { SibaqDatabase.get(context) }
    val settings = SettingsStore(context)
    val questions = QuestionRepository(db)
    val profiles = ProfileRepository(db)
    val powers = PowerRepository(db)
    val quests = QuestRepository(db)
    val weeklyLeague = WeeklyLeagueRepository(db)

    // Online stack (slice 6): plain-HTTPS Supabase client, no new SDK.
    val httpTransport = UrlConnectionTransport()
    val auth = SupabaseAuth(httpTransport, settings)
    val supabase = SupabaseClient(httpTransport, auth)
    val daily = DailyRepository(db, SupabaseDailyStore(supabase, auth))
    val online = OnlineRepository(
        auth = auth,
        client = supabase,
        db = db,
        settings = settings,
        profiles = profiles,
        questionIdsForRoom = { room ->
            com.sibaqalmaalumat.app.domain.selection.QuestionSelection
                .onlineQuestions(questions.regularBank(), room.questionCount, room.code)
                .map { it.id }
        },
    )
    val async = AsyncRepository(supabase, auth, settings, db)
    val teams = TeamRepository(settings, db)
    val teacher = TeacherRepository(supabase, auth, db)
    val sounds = Sounds(context)
    val haptics = Haptics(context)

    /**
     * First-launch setup: seed the Room bank from assets, run the legacy
     * `ilmrace-*` migration when reachable, and record the daily streak.
     * Never blocks the UI: the home screen shows at once, play works as
     * soon as the bank is seeded (a 588 KB asset parse, well under 2 s).
     */
    fun initialize(onReady: () -> Unit = {}) {
        scope.launch {
            try {
                // Seed on first launch and re-seed whenever the bundled
                // bank version grows, so added/corrected questions reach
                // existing installs (the old boolean flag froze the bank
                // at whatever version was installed first). Also re-seed
                // if the table is empty despite the stored version (e.g.
                // database cleared but preferences kept).
                if (settings.getBankVersion() < BankLoader.BANK_VERSION ||
                    questions.count() == 0
                ) {
                    BankLoader.seedOrUpdate(context, db)
                    questions.invalidateCache()
                    settings.setBankVersion(BankLoader.BANK_VERSION)
                    settings.setBankSeeded(true)
                }
                // Keep the synchronous language mirror in sync.
                SettingsStore.cacheLanguage(context, settings.language.first())
                // Legacy migration (SPEC §5.1): only when a profile is still fresh.
                val current = profiles.get()
                if (current.games == 0 && current.xp == 0) {
                    val legacy = LegacyMigration.readLegacy(context)
                    if (legacy.migrated) {
                        profiles.save(
                            current.copy(
                                xp = legacy.xp,
                                games = legacy.games,
                                wins = legacy.wins,
                                bestStreak = legacy.bestStreak,
                                name = legacy.name ?: current.name,
                            ),
                        )
                        // Never regress campaign progress the player
                        // already earned in the native app.
                        settings.setUnlockedLevel(
                            maxOf(settings.getUnlockedLevel(), legacy.unlockedLevel),
                        )
                        LegacyMigration.clearLegacy(context)
                    }
                }
                // Daily streak bookkeeping (SPEC §2.7-هـ) via StreakRules:
                // a device date that moved backward (travel/clock fix)
                // keeps the streak and never writes lastOpened backward.
                val todayDate = LocalDate.now()
                val lastOpened = settings.getLastOpenedDate()
                    ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                if (lastOpened != todayDate) {
                    val previous = settings.streakDays.first()
                    settings.setStreakDays(
                        com.sibaqalmaalumat.app.domain.usecase.StreakRules
                            .streakAfterOpen(lastOpened, todayDate, previous),
                    )
                    settings.setLastOpenedDate(
                        com.sibaqalmaalumat.app.domain.usecase.StreakRules
                            .lastOpenedAfterOpen(lastOpened, todayDate)
                            .toString(),
                    )
                }
            } catch (_: Exception) {
                // Initialization is best-effort; the app still opens.
            }
            // Local setup is done: the game (robot/offline included) is
            // fully playable from here with zero network. Everything
            // below is best-effort online work and must never delay it —
            // a guest with no account and no connection loses nothing.
            onReady()
            // NOTE (Mu'adh brief): the bundled local bank (1030) is the
            // sole source of truth; Supabase questions (1110) are an
            // online mirror only and are never merged over the local
            // bank, and the app never writes the questions table.
            try {
                // Online queues: live-result retries first (their drain
                // may enqueue Elo), then Elo retries + pending reports.
                online.drainResultQueue()
                online.drainEloQueue()
                online.flushPendingReports()
            } catch (_: Exception) {
                // Offline: the queues wait for the next launch.
            }
        }
    }
}

class SibaqApp : Application(), androidx.work.Configuration.Provider {
    lateinit var container: AppContainer
        private set

    /** WorkManager manual init (SPEC §4.14): on-demand config so the
     *  reminders work even where androidx.startup has not run yet
     *  (e.g. Robolectric tests). */
    override val workManagerConfiguration: androidx.work.Configuration
        get() = androidx.work.Configuration.Builder().build()

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        // Local reminders (slice 8, SPEC §4.14): channel + 6-hourly worker.
        // Scheduled off the main thread (حزمة E): WorkManager init does
        // disk I/O and must not delay the first frame. Best-effort.
        container.scope.launch {
            try {
                com.sibaqalmaalumat.app.work.ReminderWorker.createChannel(this@SibaqApp)
                com.sibaqalmaalumat.app.work.ReminderWorker.schedule(this@SibaqApp)
            } catch (_: Exception) {
                // Reminders will be scheduled on the next launch.
            }
        }
        container.initialize()
    }
}
