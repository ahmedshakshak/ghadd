package com.ghadd.feature.shield.report

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Decision 0046: screen text for debug reports, with password fields masked. */
class ScreenTextTest {
    private class Node(
        val text: String? = null,
        val description: String? = null,
        val password: Boolean = false,
        val visible: Boolean = true,
        val children: List<Node> = emptyList(),
    )

    private object Reader : TextNodeReader<Node> {
        val released = ArrayList<Node>()

        override fun childCount(node: Node) = node.children.size

        override fun child(
            node: Node,
            index: Int,
        ) = node.children[index]

        override fun text(node: Node) = node.text

        override fun contentDescription(node: Node) = node.description

        override fun isPassword(node: Node) = node.password

        override fun isVisible(node: Node) = node.visible

        override fun release(node: Node) {
            released.add(node)
        }
    }

    @Test
    fun `password fields are masked and never read`() {
        val secret = Node(text = "hunter2", password = true, children = listOf(Node(text = "hunter2 again")))
        val root = Node(children = listOf(Node(text = "Sign in"), Node(text = "ahmed"), secret, Node(description = "Show password")))
        val text = ScreenText.read(root, Reader)
        assertFalse(text.contains("hunter2"))
        assertEquals(listOf("Sign in", "ahmed", ScreenText.PASSWORD, "(Show password)"), text.lines().map { it.trim() })
    }

    @Test
    fun `hidden elements are skipped and text and description are joined`() {
        val root =
            Node(
                children =
                    listOf(
                        Node(text = "Marie Curie", description = "Portrait"),
                        Node(text = "Off screen", visible = false, children = listOf(Node(text = "inside"))),
                        Node(text = "Same", description = "Same"),
                    ),
            )
        assertEquals(listOf("Marie Curie (Portrait)", "Same"), ScreenText.read(root, Reader).lines().map { it.trim() })
    }

    @Test
    fun `long screens are cut at the size cap`() {
        val root = Node(children = List(500) { Node(text = "Line number $it of a long feed") })
        val text = ScreenText.read(root, Reader, maxChars = 200)
        assertTrue(text.length <= 200 + ScreenText.CUT.length + 1)
        assertTrue(text.endsWith(ScreenText.CUT))
    }

    @Test
    fun `every child node is released`() {
        Reader.released.clear()
        val children = listOf(Node(text = "a"), Node(text = "b", children = listOf(Node(text = "c"))))
        ScreenText.read(Node(children = children), Reader)
        assertEquals(3, Reader.released.size)
    }
}

/** The screen text is read at most once a second, from the first capture on. */
class ThrottleTest {
    @Test
    fun `the first call is due, then once per interval`() {
        val throttle = Throttle(1_000)
        val now = 1_800_000_000_000L
        assertTrue(throttle.due(now))
        assertFalse(throttle.due(now + 999))
        assertTrue(throttle.due(now + 1_000))
        assertFalse(throttle.due(now + 1_500))
        assertTrue(throttle.due(now + 2_100))
    }
}
