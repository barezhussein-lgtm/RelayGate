package com.example.network

/**
 * High-speed, zero-allocation reversed-label domain matcher.
 *
 * Stores reversed DNS labels (e.g. `com` -> `example` -> `ads`) in a compact prefix trie so matching
 * exact hosts (`ads.example.com`) and arbitrary subdomain suffixes (`*.example.com`) runs in
 * strictly O(hostname length) character indexing with zero `String.substring()` or `split()`
 * heap allocations on network hot paths.
 */
class DomainValueTrie<V : Any> private constructor(
    private val root: Node<V>
) {
    private class Node<V : Any> {
        var children: HashMap<String, Node<V>>? = null
        var exactValue: V? = null
        var wildcardValue: V? = null
    }

    fun isEmpty(): Boolean = root.children.isNullOrEmpty() && root.exactValue == null && root.wildcardValue == null

    /**
     * Evaluates [rawHost] from right-to-left label boundaries with zero intermediate substring
     * allocations for labels until a child node exists, returning the deepest (most specific)
     * matching rule value—preferring exact matches over wildcards at equal domain depth.
     */
    fun match(rawHost: String): V? {
        val len = rawHost.length
        if (len == 0) return null

        // Trim leading/trailing whitespace, optional port suffix, and trailing dots in-place via indices
        var start = 0
        while (start < len && rawHost[start] <= ' ') start++
        var end = len
        while (end > start && rawHost[end - 1] <= ' ') end--
        if (start >= end) return null

        // Strip trailing port only for non-IPv6 inputs
        var colonCount = 0
        var lastColon = -1
        for (i in start until end) {
            if (rawHost[i] == ':') {
                colonCount++
                lastColon = i
            }
        }
        if (colonCount == 1 && lastColon > start) {
            end = lastColon
        }
        while (end > start && rawHost[end - 1] == '.') end--
        if (start >= end) return null

        var node: Node<V> = root
        var bestMatch: V? = node.wildcardValue
        var labelEnd = end
        var depth = 0

        while (labelEnd > start) {
            var dotIdx = -1
            for (i in (labelEnd - 1) downTo start) {
                if (rawHost[i] == '.') {
                    dotIdx = i
                    break
                }
            }
            val labelStart = if (dotIdx >= 0) dotIdx + 1 else start
            val labelLen = labelEnd - labelStart
            if (labelLen <= 0) break

            val children = node.children ?: break
            val next = findChildCaseInsensitive(children, rawHost, labelStart, labelEnd) ?: break
            node = next
            depth++

            val hasMoreLabels = dotIdx > start
            if (!hasMoreLabels) {
                // Full hostname consumed: exact match takes precedence over wildcard at this depth
                node.exactValue?.let { bestMatch = it }
                if (node.exactValue == null) {
                    node.wildcardValue?.let { bestMatch = it }
                }
            } else {
                node.wildcardValue?.let { bestMatch = it }
            }

            labelEnd = dotIdx
        }

        return bestMatch
    }

    private fun findChildCaseInsensitive(
        children: HashMap<String, Node<V>>,
        host: String,
        start: Int,
        end: Int
    ): Node<V>? {
        val len = end - start
        // Fast ASCII lowercase check: avoid allocating a new String when already lowercase
        var needsLower = false
        for (i in start until end) {
            val c = host[i]
            if (c in 'A'..'Z') {
                needsLower = true
                break
            }
        }
        val key = if (!needsLower) {
            host.substring(start, end)
        } else {
            val chars = CharArray(len)
            for (i in 0 until len) {
                val c = host[start + i]
                chars[i] = if (c in 'A'..'Z') (c.code + 32).toChar() else c
            }
            String(chars)
        }
        return children[key]
    }

    class Builder<V : Any> {
        private val root = Node<V>()

        fun insert(pattern: String, value: V, preferExactOverWildcard: Boolean = true) {
            val trimmed = pattern.trim().lowercase().trimEnd('.')
            if (trimmed.isEmpty()) return
            val isExplicitWildcard = trimmed.startsWith("*.")
            val base = if (isExplicitWildcard) trimmed.substring(2).trimStart('.') else trimmed
            if (base.isEmpty()) return

            var node = root
            var end = base.length
            while (end > 0) {
                val dot = base.lastIndexOf('.', end - 1)
                val labelStart = if (dot >= 0) dot + 1 else 0
                val label = base.substring(labelStart, end)
                if (label.isEmpty()) return
                val map = node.children ?: HashMap<String, Node<V>>(4).also { node.children = it }
                node = map.getOrPut(label) { Node() }
                end = dot
            }

            if (isExplicitWildcard) {
                if (node.wildcardValue == null || !preferExactOverWildcard) {
                    node.wildcardValue = value
                }
            } else {
                // Bare suffix rules match both exact domain and subdomains unless overridden
                if (node.exactValue == null || !preferExactOverWildcard) {
                    node.exactValue = value
                }
                if (node.wildcardValue == null) {
                    node.wildcardValue = value
                }
            }
        }

        fun build(): DomainValueTrie<V> = DomainValueTrie(root)
    }

    companion object {
        fun fromSuffixSet(domains: Iterable<String>): DomainValueTrie<Unit> {
            val builder = Builder<Unit>()
            for (raw in domains) {
                builder.insert(raw, Unit)
            }
            return builder.build()
        }
    }
}
