package com.sibaqalmaalumat.app

import android.content.Context
import android.os.Looper
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.sibaqalmaalumat.app.data.local.BankLoader
import com.sibaqalmaalumat.app.data.local.SettingsStore
import com.sibaqalmaalumat.app.data.local.SibaqDatabase
import com.sibaqalmaalumat.app.data.repository.ProfileRepository
import com.sibaqalmaalumat.app.data.repository.QuestionRepository
import com.sibaqalmaalumat.app.domain.model.Difficulty
import com.sibaqalmaalumat.app.domain.model.Question
import com.sibaqalmaalumat.app.domain.model.QuestionCategories
import com.sibaqalmaalumat.app.domain.model.QuestionType
import com.sibaqalmaalumat.app.domain.model.RaceMode
import com.sibaqalmaalumat.app.domain.selection.QuestionSelection
import com.sibaqalmaalumat.app.ui.components.CategoryPicker
import com.sibaqalmaalumat.app.ui.race.RaceViewModel
import com.sibaqalmaalumat.app.ui.theme.SibaqColors
import com.sibaqalmaalumat.app.ui.theme.SibaqTheme
import com.sibaqalmaalumat.app.util.Haptics
import com.sibaqalmaalumat.app.util.Sounds
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.pow

/**
 * Round 2 package C: the player chooses the question category.
 * Pure selection rules first, then the picker UI, persistence, the
 * real bank, and the race engine end to end.
 */
class CategorySelectionTest {

    private fun bank(): List<Question> =
        QuestionCategories.ALL.flatMapIndexed { catIndex, category ->
            (1..20).map { n ->
                Question(
                    id = catIndex * 100 + n,
                    category = category,
                    difficulty = Difficulty.EASY,
                    type = QuestionType.MCQ,
                    questionText = "سؤال $category $n؟",
                    options = listOf("أ", "ب", "ج", "د"),
                    correctIndex = 0,
                    correctOrder = null,
                    explanation = "شرح",
                    source = "مصدر",
                    enQuestion = null, enOptions = null, enExplanation = null,
                    hifzType = null,
                )
            }
        }

    @Test
    fun `picker offers exactly the six bank categories`() {
        assertEquals(
            listOf("القرآن", "الحديث", "الفقه", "السيرة", "العقيدة", "التاريخ"),
            QuestionCategories.ALL,
        )
        assertEquals("الكل", QuestionCategories.ALL_LABEL)
    }

    @Test
    fun `normalize keeps known categories and maps the rest to all`() {
        assertEquals("الفقه", QuestionCategories.normalize("الفقه"))
        assertEquals("القرآن", QuestionCategories.normalize(" القرآن "))
        assertNull(QuestionCategories.normalize(""))
        assertNull(QuestionCategories.normalize(null))
        assertNull(QuestionCategories.normalize("الكل"))
        assertNull(QuestionCategories.normalize("رياضيات"))
    }

    @Test
    fun `training questions are all from the chosen category`() {
        val bank = bank()
        QuestionCategories.ALL.forEach { category ->
            val picked = QuestionSelection.trainingQuestions(
                bank, 10, seed = 42, category = category,
            )
            assertEquals(10, picked.size)
            assertTrue(
                "$category: ${picked.map { it.category }}",
                picked.all { it.category == category },
            )
        }
    }

    @Test
    fun `all restores the unfiltered behaviour exactly`() {
        val bank = bank()
        val unfiltered = QuestionSelection.trainingQuestions(bank, 10, seed = 7)
        assertEquals(
            unfiltered,
            QuestionSelection.trainingQuestions(bank, 10, seed = 7, category = null),
        )
        assertEquals(
            unfiltered,
            QuestionSelection.trainingQuestions(bank, 10, seed = 7, category = ""),
        )
        assertTrue(unfiltered.map { it.category }.distinct().size > 1)
    }

    @Test
    fun `survival and time trial stream respects the category`() {
        val bank = bank()
        val stream = QuestionSelection.shuffledStream(
            bank, seed = 3, category = "السيرة",
        )
        assertEquals(20, stream.size)
        assertTrue(stream.all { it.category == "السيرة" })
        // «الكل»: the whole bank, a permutation of it.
        val all = QuestionSelection.shuffledStream(bank, seed = 3, category = "")
        assertEquals(bank.map { it.id }.sorted(), all.map { it.id }.sorted())
        // Unknown category never yields an empty stream.
        val fallback = QuestionSelection.shuffledStream(
            bank, seed = 3, category = "غير موجودة",
        )
        assertEquals(bank.size, fallback.size)
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "ar-ldrtl-w411dp-h891dp-xhdpi")
class CategoryPickerUiTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ScreenshotHostActivity>()

    @Test
    fun `picker shows all plus six, selection state and 48dp targets`() {
        val selected = mutableStateOf("")
        composeRule.setContent {
            SibaqTheme(theme = "dark") {
                CategoryPicker(
                    selectedCategory = selected.value,
                    onCategoryChange = { selected.value = it },
                )
            }
        }
        // «الكل» starts selected; every chip is a >=48dp target.
        composeRule.onNodeWithContentDescription("فئة الأسئلة: الكل")
            .assertIsSelected()
            .assertHeightIsAtLeast(48.dp)
        QuestionCategories.ALL.forEach { category ->
            composeRule.onNodeWithContentDescription("فئة الأسئلة: $category")
                .assertIsNotSelected()
                .assertHeightIsAtLeast(48.dp)
        }
        // Choosing a category moves the selected state and reports it.
        composeRule.onNodeWithContentDescription("فئة الأسئلة: الفقه")
            .performClick()
        assertEquals("الفقه", selected.value)
        composeRule.onNodeWithContentDescription("فئة الأسئلة: الفقه")
            .assertIsSelected()
        composeRule.onNodeWithContentDescription("فئة الأسئلة: الكل")
            .assertIsNotSelected()
        // Back to «الكل».
        composeRule.onNodeWithContentDescription("فئة الأسئلة: الكل")
            .performClick()
        assertEquals("", selected.value)
        composeRule.onNodeWithContentDescription("فئة الأسئلة: الكل")
            .assertIsSelected()
    }

    @Test
    fun `selected chip text keeps contrast on dark and light`() {
        fun composite(fg: Color, alpha: Float, bg: Color) = Color(
            red = fg.red * alpha + bg.red * (1 - alpha),
            green = fg.green * alpha + bg.green * (1 - alpha),
            blue = fg.blue * alpha + bg.blue * (1 - alpha),
        )
        fun luminance(c: Color): Double {
            fun channel(v: Float): Double {
                val x = v.toDouble()
                return if (x <= 0.03928) x / 12.92 else ((x + 0.055) / 1.055).pow(2.4)
            }
            return 0.2126 * channel(c.red) + 0.7152 * channel(c.green) +
                0.0722 * channel(c.blue)
        }
        fun contrast(a: Color, b: Color): Double {
            val (hi, lo) = listOf(luminance(a), luminance(b)).sortedDescending()
            return (hi + 0.05) / (lo + 0.05)
        }
        val darkChip = composite(SibaqColors.Gold, 0.28f, SibaqColors.DarkCard)
        assertTrue(contrast(SibaqColors.DarkText, darkChip) >= 4.5)
        val lightChip = composite(SibaqColors.Gold, 0.28f, SibaqColors.LightCard)
        assertTrue(contrast(SibaqColors.LightText, lightChip) >= 4.5)
        // Gold border / label colour on the dark card (round-1 standard).
        assertTrue(contrast(SibaqColors.Gold, SibaqColors.DarkCard) >= 4.5)
    }

    @Test
    fun `chosen category persists in settings`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val settings = SettingsStore(context)
        runBlocking {
            settings.setSelectedCategory("السيرة")
            assertEquals("السيرة", settings.selectedCategory.first())
            settings.setSelectedCategory("")
            assertEquals("", settings.selectedCategory.first())
        }
    }

    @Test
    fun `picker categories match the real bank and can fill a race`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val json = context.assets.open("questions.json").bufferedReader().readText()
        val bank = BankLoader.parseAsset(json)
        assertEquals(1030, bank.size)
        assertEquals(
            QuestionCategories.ALL.toSet(),
            bank.map { it.category }.distinct().toSet(),
        )
        QuestionCategories.ALL.forEach { category ->
            assertTrue(
                "$category too small to fill a race",
                bank.count { it.category == category } >= 10,
            )
        }
    }

    @Test
    fun `race engine honours the category end to end`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = SibaqDatabase.inMemory(context)
        runBlocking { BankLoader.seedIfEmpty(context, db) }
        val vm = RaceViewModel(
            QuestionRepository(db),
            ProfileRepository(db),
            Sounds(context).also { it.enabled = false },
            Haptics(context).also { it.enabled = false },
            timersEnabled = false,
        )
        fun awaitState() {
            var waited = 0
            while (vm.state.value == null && waited < 50) {
                Thread.sleep(100)
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                waited++
            }
            assertTrue("race state should be set", vm.state.value != null)
        }
        // Training in one category: every question from it.
        vm.start(RaceMode.TRAINING, category = "الفقه")
        awaitState()
        assertEquals(10, vm.state.value!!.questions.size)
        assertTrue(vm.state.value!!.questions.all { it.category == "الفقه" })
        // Survival stream in one category.
        vm.reset()
        vm.start(RaceMode.SURVIVAL, category = "الحديث")
        awaitState()
        assertTrue(vm.state.value!!.questions.isNotEmpty())
        assertTrue(vm.state.value!!.questions.all { it.category == "الحديث" })
        // «الكل» (blank from navigation): a full mixed race as before.
        vm.reset()
        vm.start(RaceMode.TRAINING, category = "")
        awaitState()
        assertEquals(10, vm.state.value!!.questions.size)
        assertTrue(
            vm.state.value!!.questions.all { it.category in QuestionCategories.ALL },
        )
        vm.reset()
    }
}
