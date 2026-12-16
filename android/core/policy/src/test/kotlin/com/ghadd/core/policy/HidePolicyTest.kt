package com.ghadd.core.policy

import com.ghadd.core.model.BoundingBox
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.Gender
import com.ghadd.core.model.Gender.FEMALE
import com.ghadd.core.model.Gender.MALE
import com.ghadd.core.model.GenderTarget
import com.ghadd.core.policy.HideDecision.HIDE
import com.ghadd.core.policy.HideDecision.SHOW
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.EnumSource

class HidePolicyTest {
    /** Votes from answers like "MALE 0.95", one per capture. */
    private fun votes(answers: String): Votes =
        answers
            .split(';')
            .filter { it.isNotBlank() }
            .fold(Votes.NONE) { votes, answer ->
                val (gender, confidence) = answer.trim().split(' ')
                votes.add(Gender.valueOf(gender), confidence.toFloat())
            }

    @ParameterizedTest(name = "{0}: {1} -> {2}")
    @CsvSource(
        // Two sure answers from different captures reveal a person outside the target.
        "WOMEN, MALE 0.95; MALE 0.93, SHOW",
        "MEN, FEMALE 0.99; FEMALE 0.92, SHOW",
        // The threshold is inclusive.
        "WOMEN, MALE 0.92; MALE 0.92, SHOW",
        // One answer never reveals, however sure.
        "WOMEN, MALE 0.99, HIDE",
        "MEN, FEMALE 1.0, HIDE",
        // Answers below the reveal threshold do not count, even many of them.
        "WOMEN, MALE 0.88; MALE 0.91; MALE 0.9; MALE 0.89, HIDE",
        "WOMEN, MALE 0.88; MALE 0.95, HIDE",
        // Weaker answers for the non-target label in between do not block a reveal.
        "WOMEN, MALE 0.95; MALE 0.7; MALE 0.94, SHOW",
        // One answer for the target label at the threshold (0.70 in these cases) or more hides for good.
        "WOMEN, FEMALE 0.75; MALE 0.99; MALE 0.99; MALE 0.99, HIDE",
        "WOMEN, MALE 0.99; MALE 0.99; FEMALE 0.7, HIDE",
        "MEN, MALE 0.71; FEMALE 0.99; FEMALE 0.99, HIDE",
        // A weaker target answer does not stick: two sure answers still reveal (decision 0044).
        "WOMEN, FEMALE 0.55; MALE 0.99; MALE 0.99, SHOW",
        "MEN, MALE 0.69; FEMALE 0.99; FEMALE 0.99, SHOW",
        // People in the target are hidden at any confidence.
        "WOMEN, FEMALE 0.99; FEMALE 0.99, HIDE",
        "MEN, MALE 0.99; MALE 0.99, HIDE",
        // Unknown answers carry no vote.
        "WOMEN, UNKNOWN 0.0; UNKNOWN 0.0, HIDE",
        "WOMEN, MALE 0.95; UNKNOWN 0.0; MALE 0.95, SHOW",
        // No answer yet: hidden.
        "WOMEN, '', HIDE",
    )
    fun `decision per target and answers`(
        target: GenderTarget,
        answers: String,
        expected: HideDecision,
    ) {
        assertEquals(expected, HidePolicy.decide(votes(answers), target, hideAllPeople = false, threshold = 0.70f))
    }

    /** Phone review 2026-12-16, item 4: the user's sensitivity is the sticky threshold (decision 0044). */
    @ParameterizedTest(name = "{0} at {1}: {2} -> {3}")
    @CsvSource(
        // Hide more (0.50): the 0042 rule. A tie votes for both labels.
        "WOMEN, 0.50, FEMALE 0.55; MALE 0.99; MALE 0.99, HIDE",
        "WOMEN, 0.50, MALE 0.5; MALE 0.99; MALE 0.99, HIDE",
        "MEN, 0.50, FEMALE 0.5; FEMALE 0.99; FEMALE 0.99, HIDE",
        // Hide less (0.90): only a strong target answer sticks.
        "WOMEN, 0.90, FEMALE 0.85; MALE 0.95; MALE 0.95, SHOW",
        "WOMEN, 0.90, FEMALE 0.9; MALE 0.95; MALE 0.95, HIDE",
        // The two-vote reveal rule (0.92) stays at every setting.
        "WOMEN, 0.90, MALE 0.91; MALE 0.91, HIDE",
        "WOMEN, 0.90, MALE 0.99, HIDE",
    )
    fun `the sticky threshold follows the user's sensitivity`(
        target: GenderTarget,
        threshold: Float,
        answers: String,
        expected: HideDecision,
    ) {
        assertEquals(expected, HidePolicy.decide(votes(answers), target, hideAllPeople = false, threshold = threshold))
    }

    @Test
    fun `the settings overload uses the stored sensitivity, but never for all people`() {
        val answers = votes("FEMALE 0.6; MALE 0.95; MALE 0.95")
        val women = FilterSettings(genderTarget = GenderTarget.WOMEN, hideSensitivity = 0.7f, hideSensitivityChosen = true)
        assertEquals(SHOW, HidePolicy.decide(answers, women))
        assertEquals(HIDE, HidePolicy.decide(answers, women.copy(hideSensitivity = 0.5f)))
        assertEquals(HIDE, HidePolicy.decide(answers, women.copy(hideSensitivity = 0.9f, hideAllPeople = true)))
        assertEquals(HIDE, HidePolicy.decide(answers, FilterSettings(genderTarget = GenderTarget.BOTH, hideSensitivity = 0.9f)))
    }

    @Test
    fun `the Marie Curie answer alone never reveals`() {
        // Emulator, 2026-12-16: a woman's portrait re-detected as a new track, one answer MALE 0.88.
        assertEquals(HIDE, HidePolicy.decide(votes("MALE 0.88"), GenderTarget.WOMEN, hideAllPeople = false))
        assertEquals(HIDE, HidePolicy.decide(votes("MALE 0.88; MALE 0.88"), GenderTarget.WOMEN, hideAllPeople = false))
    }

    @Test
    fun `target votes are sticky per target`() {
        val woman = votes("FEMALE 0.7; FEMALE 0.95")
        assertTrue(HidePolicy.targetVoted(woman, GenderTarget.WOMEN))
        assertFalse(HidePolicy.targetVoted(woman, GenderTarget.MEN))
        assertTrue(HidePolicy.targetVoted(votes("FEMALE 0.6"), GenderTarget.WOMEN, threshold = 0.5f))
        assertFalse(HidePolicy.targetVoted(votes("FEMALE 0.6"), GenderTarget.WOMEN, threshold = 0.7f))
        assertTrue(HidePolicy.targetVoted(Votes.NONE, GenderTarget.BOTH))
        assertFalse(HidePolicy.targetVoted(Votes.NONE, GenderTarget.WOMEN))
    }

    @ParameterizedTest
    @EnumSource(Gender::class)
    fun `both hides every person`(gender: Gender) {
        val sure = Votes.NONE.add(gender, 1f).add(gender, 1f)
        assertEquals(HIDE, HidePolicy.decide(sure, GenderTarget.BOTH, hideAllPeople = false))
    }

    @ParameterizedTest
    @EnumSource(GenderTarget::class)
    fun `hide all people hides a sure non-target`(target: GenderTarget) {
        assertEquals(HIDE, HidePolicy.decide(votes("MALE 1.0; MALE 1.0"), target, hideAllPeople = true))
        assertEquals(HIDE, HidePolicy.decide(votes("FEMALE 1.0; FEMALE 1.0"), target, hideAllPeople = true))
    }

    @Test
    fun `settings overload reads target and hide all`() {
        val women = FilterSettings(genderTarget = GenderTarget.WOMEN)
        val sureMan = votes("MALE 0.95; MALE 0.95")
        assertEquals(SHOW, HidePolicy.decide(sureMan, women))
        assertEquals(HIDE, HidePolicy.decide(sureMan, women.copy(hideAllPeople = true)))
    }

    @Test
    fun `votes count sure answers per label and keep target flags`() {
        val v =
            Votes.NONE
                .add(MALE, 0.95f)
                .add(MALE, 0.6f)
                .add(FEMALE, 0.93f)
        assertEquals(Votes(topFemale = 0.93f, topMale = 0.95f, sureFemale = 1, sureMale = 1), v)
        // The same capture answered twice: only the strongest answers change.
        val again = Votes.NONE.add(MALE, 0.95f).add(MALE, 0.97f, newCapture = false)
        assertEquals(Votes(topMale = 0.97f, sureMale = 1), again)
        assertEquals(Votes(topFemale = 0.6f, sureMale = 1), again.copy(topMale = 0f).add(FEMALE, 0.6f, newCapture = false))
        // Below 0.5 an answer can never count for its label.
        assertEquals(Votes(topMale = 0.6f), Votes.NONE.add(MALE, 0.6f))
    }

    @Test
    fun `inherit passes only the strongest answers`() {
        val gone = Votes(topFemale = 0.8f, topMale = 0f, sureFemale = 0, sureMale = 1)
        assertEquals(Votes(topFemale = 0.8f, sureMale = 2), Votes(sureMale = 2).inherit(gone))
        assertEquals(Votes(topFemale = 0.8f), Votes.NONE.inherit(gone))
        assertEquals(Votes(topFemale = 0.9f), Votes(topFemale = 0.9f).inherit(gone))
    }

    @ParameterizedTest(name = "{0}, hide all {1}: {2} -> {3}")
    @CsvSource(
        "WOMEN, false, '', NOT_SURE_YET",
        "WOMEN, false, MALE 0.95, NOT_SURE_YET",
        "WOMEN, false, MALE 0.95; MALE 0.93, TWO_SURE_VOTES",
        "WOMEN, false, FEMALE 0.75; MALE 0.99; MALE 0.99, TARGET_VOTE",
        "MEN, false, MALE 0.7, TARGET_VOTE",
        "WOMEN, true, MALE 0.99; MALE 0.99, ALL_PEOPLE",
        "BOTH, false, MALE 0.99; MALE 0.99, ALL_PEOPLE",
    )
    fun `the rule names why a person is hidden or shown`(
        target: GenderTarget,
        hideAll: Boolean,
        answers: String?,
        rule: HideRule,
    ) {
        val v = votes(answers.orEmpty())
        assertEquals(rule, HidePolicy.rule(v, target, hideAll))
        assertEquals(rule.decision, HidePolicy.decide(v, target, hideAll))
    }

    @Test
    fun `a track keeps the source of its last answer`() {
        val tracker = Tracker()
        tracker.update(listOf(BoundingBox(0f, 0f, 10f, 10f)))
        assertEquals(AnswerSource.BODY, tracker.tracks.single().source)
        tracker.classify(1, FEMALE, 0.93f, AnswerSource.FACE)
        assertEquals(AnswerSource.FACE, tracker.tracks.single().source)
        assertEquals(HideRule.TARGET_VOTE, tracker.tracks.single().rule(GenderTarget.WOMEN, false))
    }
}
