package com.appsonar.thellmadventure.game

import java.util.ArrayDeque

/**
 * Breadth-first search on a tile grid. Deliberately kept simple: rooms are
 * at most 16×12 tiles, the outdoor map at most ~24 parcels of 12×12 –
 * that is a few thousand tiles, no need for A*.
 *
 * For the outdoor map there are the variants with explicit bounds
 * [minX, minY, maxXExcl, maxYExcl] – there tile coordinates are global
 * and can be negative. The (w, h) signatures delegate with (0, 0).
 */
object Pathfinder {

    /**
     * Shortest path from [start] to [target] (exclusive/inclusive respectively:
     * the result contains [target] but not [start]). Empty if no
     * path exists or start equals target.
     */
    fun findPath(
        w: Int, h: Int,
        walkable: (Int, Int) -> Boolean,
        start: Pair<Int, Int>,
        target: Pair<Int, Int>,
    ): List<Pair<Int, Int>> = findPath(0, 0, w, h, walkable, start, target)

    fun findPath(
        minX: Int, minY: Int, maxXExcl: Int, maxYExcl: Int,
        walkable: (Int, Int) -> Boolean,
        start: Pair<Int, Int>,
        target: Pair<Int, Int>,
    ): List<Pair<Int, Int>> {
        if (start == target) return emptyList()
        if (target.first !in minX until maxXExcl || target.second !in minY until maxYExcl) return emptyList()
        if (!walkable(target.first, target.second)) return emptyList()

        val prev = HashMap<Pair<Int, Int>, Pair<Int, Int>>()
        val queue = ArrayDeque<Pair<Int, Int>>()
        val seen = HashSet<Pair<Int, Int>>()
        queue.add(start)
        seen.add(start)

        while (queue.isNotEmpty()) {
            val cur = queue.poll() ?: break
            if (cur == target) break
            for ((dx, dy) in NEIGHBORS) {
                val next = cur.first + dx to cur.second + dy
                if (next.first !in minX until maxXExcl || next.second !in minY until maxYExcl) continue
                if (next in seen || !walkable(next.first, next.second)) continue
                seen.add(next)
                prev[next] = cur
                queue.add(next)
            }
        }

        if (target !in prev) return emptyList()
        val path = ArrayList<Pair<Int, Int>>()
        var cur = target
        while (cur != start) {
            path.add(cur)
            cur = prev[cur] ?: return emptyList()
        }
        path.reverse()
        return path
    }

    /**
     * Path to the nearest walkable neighbor tile of [target] – for stepping
     * up to blocking props and characters. If the player already stands
     * next to it, an empty list comes back (no path needed).
     */
    fun findPathAdjacent(
        w: Int, h: Int,
        walkable: (Int, Int) -> Boolean,
        start: Pair<Int, Int>,
        target: Pair<Int, Int>,
    ): List<Pair<Int, Int>>? = findPathAdjacent(0, 0, w, h, walkable, start, target)

    fun findPathAdjacent(
        minX: Int, minY: Int, maxXExcl: Int, maxYExcl: Int,
        walkable: (Int, Int) -> Boolean,
        start: Pair<Int, Int>,
        target: Pair<Int, Int>,
    ): List<Pair<Int, Int>>? {
        val candidates = NEIGHBORS
            .map { (dx, dy) -> target.first + dx to target.second + dy }
            .filter {
                it.first in minX until maxXExcl && it.second in minY until maxYExcl &&
                    walkable(it.first, it.second)
            }
        if (candidates.isEmpty()) return null
        if (start in candidates) return emptyList()
        return candidates
            .mapNotNull { cand ->
                findPath(minX, minY, maxXExcl, maxYExcl, walkable, start, cand).takeIf { it.isNotEmpty() }
            }
            .minByOrNull { it.size }
    }

    private val NEIGHBORS = listOf(0 to -1, 1 to 0, 0 to 1, -1 to 0)
}
