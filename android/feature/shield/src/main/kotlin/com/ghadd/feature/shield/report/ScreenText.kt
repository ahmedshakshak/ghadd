package com.ghadd.feature.shield.report

import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo

/** Reads one kind of tree node for [ScreenText]. Lets the logic run in JVM tests with fake nodes. */
interface TextNodeReader<N> {
    fun childCount(node: N): Int

    fun child(
        node: N,
        index: Int,
    ): N?

    fun text(node: N): CharSequence?

    fun contentDescription(node: N): CharSequence?

    fun isPassword(node: N): Boolean

    fun isVisible(node: N): Boolean

    /** Gives a node obtained by [child] back to the system. */
    fun release(node: N)
}

/**
 * The text of the screen for a debug report (decision 0046): one line per element with text or a
 * description, depth-first. Password fields become [PASSWORD] and are never read. Elements the user
 * cannot see are skipped. At most [MAX_CHARS] characters, [MAX_NODES] elements and [MAX_DEPTH] levels.
 */
object ScreenText {
    const val MAX_CHARS = 4_000
    const val MAX_NODES = 1_500
    const val MAX_DEPTH = 40
    const val PASSWORD = "[password]"
    const val CUT = "[cut]"

    fun <N> read(
        root: N,
        reader: TextNodeReader<N>,
        maxChars: Int = MAX_CHARS,
    ): String {
        val out = StringBuilder()
        val budget = intArrayOf(MAX_NODES)
        visit(root, reader, 0, out, budget, maxChars)
        if (out.length > maxChars) {
            out.setLength(maxChars)
            out.append('\n').append(CUT)
        }
        return out.toString().trimEnd()
    }

    /** Returns false once the text is long enough. */
    private fun <N> visit(
        node: N,
        reader: TextNodeReader<N>,
        depth: Int,
        out: StringBuilder,
        budget: IntArray,
        maxChars: Int,
    ): Boolean {
        if (budget[0]-- <= 0 || out.length > maxChars) return false
        if (!reader.isVisible(node)) return true
        if (reader.isPassword(node)) {
            // Neither the text nor the children of a password field are read.
            out.append("  ".repeat(depth.coerceAtMost(INDENT_LEVELS))).append(PASSWORD).append('\n')
            return true
        }
        val text =
            reader
                .text(node)
                ?.toString()
                ?.trim()
                .orEmpty()
        val description =
            reader
                .contentDescription(node)
                ?.toString()
                ?.trim()
                .orEmpty()
        val line =
            when {
                text.isNotEmpty() && description.isNotEmpty() && description != text -> "$text ($description)"
                text.isNotEmpty() -> text
                description.isNotEmpty() -> "($description)"
                else -> null
            }
        if (line != null) out.append("  ".repeat(depth.coerceAtMost(INDENT_LEVELS))).append(line.replace('\n', ' ')).append('\n')
        if (depth >= MAX_DEPTH) return true
        for (i in 0 until reader.childCount(node)) {
            val child = reader.child(node, i) ?: continue
            val more =
                try {
                    visit(child, reader, depth + 1, out, budget, maxChars)
                } finally {
                    reader.release(child)
                }
            if (!more) return false
        }
        return true
    }

    private const val INDENT_LEVELS = 8
}

/** Reads `AccessibilityNodeInfo`. Releases nodes on Android 11 and 12, where recycling still matters. */
internal object AccessibilityTextReader : TextNodeReader<AccessibilityNodeInfo> {
    override fun childCount(node: AccessibilityNodeInfo): Int = node.childCount

    override fun child(
        node: AccessibilityNodeInfo,
        index: Int,
    ): AccessibilityNodeInfo? = node.getChild(index)

    override fun text(node: AccessibilityNodeInfo): CharSequence? = node.text

    override fun contentDescription(node: AccessibilityNodeInfo): CharSequence? = node.contentDescription

    override fun isPassword(node: AccessibilityNodeInfo): Boolean = node.isPassword

    override fun isVisible(node: AccessibilityNodeInfo): Boolean = node.isVisibleToUser

    override fun release(node: AccessibilityNodeInfo) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            @Suppress("DEPRECATION")
            node.recycle()
        }
    }
}
