package com.ghadd.core.policy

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
        // One answer for the target label at 0.5 or more hides for good.
        "WOMEN, FEMALE 0.55; MALE 0.99; MALE 0.99; MALE 0.99, HIDE",
        "WOMEN, MALE 0.99; MALE 0.99; FEMALE 0.6, HIDE",
        "MEN, MALE 0.51; FEMALE 0.99; FEMALE 0.99, HIDE",
        // A tie votes for both labels.
        "WOMEN, MALE 0.5; MALE 0.99; MALE 0.99, HIDE",
        "MEN, FEMALE 0.5; FEMALE 0.99; FEMALE 0.99, HIDE",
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
        assertEquals(expected, HidePolicy.decide(votes(answers), target, hideAllPeople = false))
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
        assertEquals(Votes(female = true, male = true, sureFemale = 1, sureMale = 1), v)
        // The same capture answered twice: only the sticky flags change.
        val again = Votes.NONE.add(MALE, 0.95f).add(MALE, 0.95f, newCapture = false)
        assertEquals(Votes(male = true, sureMale = 1), again)
        assertEquals(Votes(female = true, sureMale = 1), again.copy(male = false).add(FEMALE, 0.6f, newCapture = false))
    }

    @Test
    fun `inherit passes only the sticky flags`() {
        val gone = Votes(female = true, male = false, sureFemale = 0, sureMale = 1)
        assertEquals(Votes(female = true, sureMale = 2), Votes(sureMale = 2).inherit(gone))
        assertEquals(Votes(female = true), Votes.NONE.inherit(gone))
    }
}
