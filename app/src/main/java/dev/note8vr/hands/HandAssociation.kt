package dev.note8vr.hands

import dev.note8vr.math.Vec3

/**
 * Assigns detected hands to the LEFT/RIGHT tracks. Cost of putting a hand on
 * a side = distance to that track's predicted wrist (or a fixed cost when the
 * side has no track) + a penalty when MediaPipe's label says otherwise. A
 * hand that moves continuously therefore keeps its side even when the label
 * flickers; labels decide only for new tracks and close calls. Hands without
 * a label use the image half as a weak label.
 */
object HandAssociation {
    class Candidate(val root: Vec3, val label: Handedness?, val score: Float, val imageX: Float)

    /** Max distance (m) between a hand and its track's prediction that still counts as "same hand". */
    const val GATE_M = 0.18f
    const val INACTIVE_COST_M = 0.12f
    const val LABEL_PENALTY_M = 0.08f

    /** @return the side for each candidate (at most 2, never both on one side). */
    fun assign(found: List<Candidate>, active: BooleanArray, predicted: Array<Vec3>): Array<Handedness> {
        fun cost(c: Candidate, side: Handedness): Float {
            val i = side.ordinal
            var cost = if (active[i]) minOf((c.root - predicted[i]).length(), GATE_M * 2f) else INACTIVE_COST_M
            val label = c.label ?: if (c.imageX < 0.5f) Handedness.LEFT else Handedness.RIGHT
            if (label != side) cost += LABEL_PENALTY_M * (if (c.label != null) c.score else 0.3f)
            return cost
        }
        if (found.size == 1) {
            val c = found[0]
            return arrayOf(if (cost(c, Handedness.LEFT) <= cost(c, Handedness.RIGHT)) Handedness.LEFT else Handedness.RIGHT)
        }
        val straight = cost(found[0], Handedness.LEFT) + cost(found[1], Handedness.RIGHT)
        val crossed = cost(found[0], Handedness.RIGHT) + cost(found[1], Handedness.LEFT)
        return if (straight <= crossed) arrayOf(Handedness.LEFT, Handedness.RIGHT) else arrayOf(Handedness.RIGHT, Handedness.LEFT)
    }
}
