package com.ghadd.core.policy

import com.ghadd.core.model.BoundingBox
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Decision 0055: light mode checks only the biggest people on screen. */
class BiggestPeopleTest {
    private fun box(
        left: Float,
        side: Float,
    ) = BoundingBox(left, 0f, left + side, side)

    private fun tracks(vararg boxes: BoundingBox): List<Track> {
        val tracker = Tracker()
        return tracker.update(boxes.toList()).toList()
    }

    @Test
    fun `light mode checks two people`() {
        assertEquals(2, BiggestPeople.LIGHT_MODE_PEOPLE)
    }

    @Test
    fun `the two biggest boxes by area are checked`() {
        // Ids 1 to 4 in this order: small, biggest, middle, second biggest.
        val people = tracks(box(0f, 50f), box(100f, 400f), box(600f, 150f), box(800f, 300f))
        assertEquals(setOf(2, 4), BiggestPeople.ids(people))
    }

    @Test
    fun `with two people or fewer everyone is checked`() {
        assertEquals(emptySet<Int>(), BiggestPeople.ids(emptyList()))
        assertEquals(setOf(1), BiggestPeople.ids(tracks(box(0f, 10f))))
        assertEquals(setOf(1, 2), BiggestPeople.ids(tracks(box(0f, 10f), box(100f, 500f))))
    }

    @Test
    fun `a tie goes to the older track`() {
        val people = tracks(box(0f, 100f), box(200f, 100f), box(400f, 100f))
        assertEquals(setOf(1, 2), BiggestPeople.ids(people))
    }

    @Test
    fun `ranking follows the boxes of each capture`() {
        val tracker = Tracker()
        // Capture 1: person 3 is small, outside the two biggest.
        val first = tracker.update(listOf(box(0f, 300f), box(400f, 200f), box(800f, 100f)))
        assertEquals(setOf(1, 2), BiggestPeople.ids(first))
        // Capture 2: a scroll brings person 3 close; person 2 shrinks. Same tracks, new ranking.
        val second = tracker.update(listOf(box(0f, 300f), box(400f, 120f), box(790f, 140f)))
        assertEquals(listOf(1, 2, 3), second.map { it.id })
        assertEquals(setOf(1, 3), BiggestPeople.ids(second))
    }
}
