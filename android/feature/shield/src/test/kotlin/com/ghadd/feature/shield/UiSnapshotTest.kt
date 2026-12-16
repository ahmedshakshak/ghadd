package com.ghadd.feature.shield

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.ghadd.core.model.BoundingBox
import com.ghadd.core.policy.UiNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UiSnapshotTest {
    private class Fake(
        val name: String,
        val kids: List<Fake> = emptyList(),
    )

    private class FakeReader : NodeReader<Fake> {
        val released = ArrayList<String>()

        override fun childCount(node: Fake) = node.kids.size

        override fun child(
            node: Fake,
            index: Int,
        ) = node.kids[index]

        override fun copy(
            node: Fake,
            children: List<UiNode>,
        ) = SnapshotNode(node.name, null, null, null, false, BoundingBox(0f, 0f, 1f, 1f), children)

        override fun release(node: Fake) {
            released.add(node.name)
        }
    }

    private fun names(node: UiNode): List<String> = listOf(node.text!!) + node.children.flatMap { names(it) }

    private fun chain(depth: Int): Fake = if (depth == 0) Fake("leaf") else Fake("n$depth", listOf(chain(depth - 1)))

    @Test
    fun `copies the tree in order and releases every child`() {
        val tree = Fake("root", listOf(Fake("a", listOf(Fake("a1"))), Fake("b")))
        val reader = FakeReader()
        val copy = UiSnapshot.capture(tree, reader)
        assertEquals(listOf("root", "a", "a1", "b"), names(copy))
        assertEquals(listOf("a1", "a", "b"), reader.released)
    }

    @Test
    fun `stops at the node budget`() {
        val tree = Fake("root", List(10) { Fake("c$it", listOf(Fake("g$it"))) })
        val copy = UiSnapshot.capture(tree, FakeReader(), maxNodes = 5)
        assertEquals(listOf("root", "c0", "g0", "c1", "g1"), names(copy))
    }

    @Test
    fun `stops at the depth limit`() {
        val copy = UiSnapshot.capture(chain(10), FakeReader(), maxDepth = 3)
        assertEquals(listOf("n10", "n9", "n8", "n7"), names(copy))
    }

    @Test
    fun `reads accessibility nodes`() {
        val root = AccessibilityNodeInfo.obtain()
        root.className = "android.widget.FrameLayout"
        root.setBoundsInScreen(Rect(0, 0, 1080, 2400))
        val close = AccessibilityNodeInfo.obtain()
        close.text = "Close"
        close.contentDescription = "Dismiss ad"
        close.viewIdResourceName = "com.ads:id/iv_close"
        close.isClickable = true
        close.setBoundsInScreen(Rect(980, 40, 1060, 120))
        shadowOf(root).addChild(close)

        val copy = UiSnapshot.capture(root, AccessibilityNodeReader)
        assertEquals("android.widget.FrameLayout", copy.className)
        assertNull(copy.text)
        assertEquals(BoundingBox(0f, 0f, 1080f, 2400f), copy.boundsInScreen)
        val child = copy.children.single()
        assertEquals("Close", child.text)
        assertEquals("Dismiss ad", child.contentDescription)
        assertEquals("com.ads:id/iv_close", child.viewIdResourceName)
        assertTrue(child.isClickable)
        assertEquals(BoundingBox(980f, 40f, 1060f, 120f), child.boundsInScreen)
    }

    @Test
    fun `inverted bounds become empty boxes`() {
        val box = AccessibilityNodeReader.boxOf(Rect(100, 50, 20, 10))
        assertEquals(BoundingBox(100f, 50f, 100f, 50f), box)
    }
}
