package com.ghadd.core.policy

import com.ghadd.core.model.BoundingBox
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.Gender
import com.ghadd.core.model.Gender.FEMALE
import com.ghadd.core.model.Gender.MALE
import com.ghadd.core.model.GenderTarget
import com.ghadd.core.model.ShieldMode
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
    /** Votes from answers like "MALE 0.95", one per capture. "MALE 0.97 both 0.95" adds agreeing heads (decision 0053). */
    private fun votes(answers: String): Votes =
        answers
            .split(';')
            .filter { it.isNotBlank() }
            .fold(Votes.NONE) { votes, answer ->
                val parts = answer.trim().split(' ')
                val agreement = if (parts.size == 4 && parts[2] == "both") parts[3].toFloat() else 0f
                votes.add(Gender.valueOf(parts[0]), parts[1].toFloat(), agreement = agreement)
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

    /** Decision 0053: on a track's first capture, a sure face and a sure body for the other label show the person at once. */
    @ParameterizedTest(name = "{0}: {1} -> {2}")
    @CsvSource(
        "WOMEN, MALE 0.97 both 0.95, AGREEING_HEADS",
        "MEN, FEMALE 0.96 both 0.94, AGREEING_HEADS",
        // The weaker head decides. The threshold is inclusive.
        "WOMEN, MALE 0.97 both 0.92, AGREEING_HEADS",
        "WOMEN, MALE 0.97 both 0.91, NOT_SURE_YET",
        "WOMEN, MALE 0.97, NOT_SURE_YET",
        // Both heads sure of the target label: a target vote.
        "WOMEN, FEMALE 0.97 both 0.95, TARGET_VOTE",
        "MEN, MALE 0.97 both 0.95, TARGET_VOTE",
        // A weak answer after it keeps the person shown and provisional.
        "WOMEN, MALE 0.97 both 0.95; MALE 0.8, AGREEING_HEADS",
        "WOMEN, MALE 0.97 both 0.95; FEMALE 0.65, AGREEING_HEADS",
        "WOMEN, MALE 0.97 both 0.95; UNKNOWN 0.0, AGREEING_HEADS",
        // A second sure vote settles it.
        "WOMEN, MALE 0.97 both 0.95; MALE 0.93, TWO_SURE_VOTES",
        "MEN, FEMALE 0.96 both 0.94; FEMALE 0.99, TWO_SURE_VOTES",
        // A target answer at the threshold hides for good, whatever comes after.
        "WOMEN, MALE 0.97 both 0.95; FEMALE 0.7, TARGET_VOTE",
        "WOMEN, MALE 0.97 both 0.95; FEMALE 0.7; MALE 0.99; MALE 0.99, TARGET_VOTE",
        "MEN, FEMALE 0.96 both 0.94; MALE 0.75, TARGET_VOTE",
    )
    fun `agreeing heads show a person after one capture`(
        target: GenderTarget,
        answers: String,
        rule: HideRule,
    ) {
        val v = votes(answers)
        assertEquals(rule, HidePolicy.rule(v, target, hideAllPeople = false, threshold = 0.70f))
        assertEquals(rule.decision, HidePolicy.decide(v, target, hideAllPeople = false, threshold = 0.70f))
    }

    @Test
    fun `agreeing heads never beat all people`() {
        val agreed = votes("MALE 0.97 both 0.95")
        assertEquals(HideRule.ALL_PEOPLE, HidePolicy.rule(agreed, GenderTarget.WOMEN, hideAllPeople = true))
        assertEquals(HideRule.ALL_PEOPLE, HidePolicy.rule(agreed, GenderTarget.BOTH, hideAllPeople = false))
    }

    @Test
    fun `votes keep agreeing heads per label, and memory does not pass them on`() {
        val agreed = Votes.NONE.add(MALE, 0.97f, agreement = 0.95f)
        assertEquals(Votes(topMale = 0.97f, sureMale = 1, bothMale = 0.95f), agreed)
        assertEquals("F0 M1@97 both M@95", agreed.toString())
        assertEquals(Votes(topFemale = 0.96f, sureFemale = 1, bothFemale = 0.94f), Votes.NONE.add(FEMALE, 0.96f, agreement = 0.94f))
        assertEquals(Votes(topMale = 0.97f), Votes.NONE.inherit(agreed))
        assertEquals(Votes(topMale = 0.97f, sureMale = 1, bothMale = 0.95f), agreed.inherit(Votes.NONE))
    }

    /** Decision 0053, part 2: with Safety check first off, a person not decided yet shows while checked. */
    @ParameterizedTest(name = "{0}: {1} -> {2}")
    @CsvSource(
        "WOMEN, '', CHECKING",
        "WOMEN, MALE 0.8, CHECKING",
        "WOMEN, UNKNOWN 0.0, CHECKING",
        // A weak target answer below the threshold never covers.
        "WOMEN, FEMALE 0.65, CHECKING",
        "MEN, MALE 0.65, CHECKING",
        // A target answer at the threshold hides for good, as with the switch on.
        "WOMEN, FEMALE 0.7, TARGET_VOTE",
        "WOMEN, FEMALE 0.7; MALE 0.99; MALE 0.99, TARGET_VOTE",
        "MEN, MALE 0.9, TARGET_VOTE",
        // The reveal rules name themselves as before.
        "WOMEN, MALE 0.95; MALE 0.93, TWO_SURE_VOTES",
        "WOMEN, MALE 0.97 both 0.95, AGREEING_HEADS",
    )
    fun `with safety check first off a person not decided yet is shown`(
        target: GenderTarget,
        answers: String?,
        rule: HideRule,
    ) {
        val v = votes(answers.orEmpty())
        assertEquals(rule, HidePolicy.rule(v, target, hideAllPeople = false, threshold = 0.70f, safetyCheckFirst = false))
        assertEquals(rule.decision, HidePolicy.decide(v, target, hideAllPeople = false, threshold = 0.70f, safetyCheckFirst = false))
    }

    @Test
    fun `safety check first off never shows all people, and on keeps the old rule`() {
        assertEquals(HideRule.ALL_PEOPLE, HidePolicy.rule(Votes.NONE, GenderTarget.WOMEN, hideAllPeople = true, safetyCheckFirst = false))
        assertEquals(HideRule.ALL_PEOPLE, HidePolicy.rule(Votes.NONE, GenderTarget.BOTH, hideAllPeople = false, safetyCheckFirst = false))
        assertEquals(HideRule.NOT_SURE_YET, HidePolicy.rule(votes("MALE 0.8"), GenderTarget.WOMEN, hideAllPeople = false))
    }

    @Test
    fun `the settings overload follows the mode default of safety check first`() {
        val unsure = votes("MALE 0.8")
        val smart = FilterSettings(genderTarget = GenderTarget.WOMEN)
        assertEquals(SHOW, HidePolicy.decide(unsure, smart))
        assertEquals(HIDE, HidePolicy.decide(unsure, smart.copy(shieldMode = ShieldMode.STRICT_EVERYWHERE)))
        assertEquals(HIDE, HidePolicy.decide(unsure, smart.copy(safetyCheckFirst = true)))
        assertEquals(SHOW, HidePolicy.decide(unsure, smart.copy(shieldMode = ShieldMode.BLUR)))
        assertEquals(HIDE, HidePolicy.decide(unsure, smart.copy(shieldMode = ShieldMode.BLUR, safetyCheckFirst = true)))
        assertEquals(SHOW, HidePolicy.decide(unsure, smart.copy(safetyCheckFirst = false)))
        assertEquals(HIDE, HidePolicy.decide(votes("FEMALE 0.9"), smart.copy(safetyCheckFirst = false)))
    }

    /**
     * Decision 0055: in light mode a person outside the biggest people is "the rest". The rule order is
     * all people, target vote, two sure votes, agreeing heads, rest, then not sure yet or checking.
     */
    @ParameterizedTest(name = "{0}: {1}, cover the rest {2}, safety check first {3} -> {4}")
    @CsvSource(
        // Never checked: Cover the rest decides, whatever Safety check first says.
        "WOMEN, '', true, true, REST_COVERED",
        "WOMEN, '', true, false, REST_COVERED",
        "WOMEN, '', false, true, REST_SHOWN",
        "WOMEN, '', false, false, REST_SHOWN",
        "MEN, '', false, true, REST_SHOWN",
        // An earlier answer that decides nothing: still the rest.
        "WOMEN, MALE 0.8, false, true, REST_SHOWN",
        "WOMEN, FEMALE 0.65, true, false, REST_COVERED",
        // A target vote from when they were among the biggest still hides them for good.
        "WOMEN, FEMALE 0.7, false, false, TARGET_VOTE",
        "MEN, MALE 0.9, false, true, TARGET_VOTE",
        // Two sure votes, or agreeing heads, from earlier still show them.
        "WOMEN, MALE 0.95; MALE 0.93, true, true, TWO_SURE_VOTES",
        "WOMEN, MALE 0.97 both 0.95, true, true, AGREEING_HEADS",
    )
    fun `the rest are covered or shown by cover the rest`(
        target: GenderTarget,
        answers: String?,
        coverRest: Boolean,
        safetyCheckFirst: Boolean,
        rule: HideRule,
    ) {
        val v = votes(answers.orEmpty())
        assertEquals(rule, HidePolicy.rule(v, target, false, 0.70f, safetyCheckFirst, rest = true, coverRest = coverRest))
        assertEquals(rule.decision, HidePolicy.decide(v, target, false, 0.70f, safetyCheckFirst, rest = true, coverRest = coverRest))
    }

    @Test
    fun `all people hide the rest too, and a checked person keeps the old rules`() {
        assertEquals(HideRule.ALL_PEOPLE, HidePolicy.rule(Votes.NONE, GenderTarget.WOMEN, true, rest = true, coverRest = false))
        assertEquals(HideRule.ALL_PEOPLE, HidePolicy.rule(Votes.NONE, GenderTarget.BOTH, false, rest = true, coverRest = false))
        // Not the rest: Cover the rest changes nothing.
        assertEquals(HideRule.NOT_SURE_YET, HidePolicy.rule(Votes.NONE, GenderTarget.WOMEN, false, coverRest = false))
        assertEquals(HideRule.CHECKING, HidePolicy.rule(Votes.NONE, GenderTarget.WOMEN, false, safetyCheckFirst = false, coverRest = true))
        assertEquals(HIDE, HideRule.REST_COVERED.decision)
        assertEquals(SHOW, HideRule.REST_SHOWN.decision)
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

    /** Light mode (decision 0055, amended 2026-12-20): one sure face answer shows the person. */
    @Test
    fun `light mode shows a person on one sure answer`() {
        val women = GenderTarget.WOMEN
        val one = votes("MALE 0.92")
        assertEquals(HideRule.NOT_SURE_YET, HidePolicy.rule(one, women, hideAllPeople = false))
        assertEquals(HideRule.ONE_SURE_FACE, HidePolicy.rule(one, women, hideAllPeople = false, light = true))
        assertEquals(SHOW, HidePolicy.decide(one, women, hideAllPeople = false, light = true))
        // Below the line it is not a reveal vote.
        assertEquals(HideRule.NOT_SURE_YET, HidePolicy.rule(votes("MALE 0.91"), women, hideAllPeople = false, light = true))
        // A target answer still wins, and the rest are never shown by it.
        assertEquals(HideRule.TARGET_VOTE, HidePolicy.rule(votes("MALE 0.95; FEMALE 0.7"), women, hideAllPeople = false, light = true))
        assertEquals(HideRule.REST_COVERED, HidePolicy.rule(one, women, hideAllPeople = false, rest = true, light = true))
        // Target men: one sure woman answer shows her.
        assertEquals(HideRule.ONE_SURE_FACE, HidePolicy.rule(votes("FEMALE 0.93"), GenderTarget.MEN, hideAllPeople = false, light = true))
    }
}
