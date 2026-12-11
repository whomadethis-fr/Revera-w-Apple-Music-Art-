package app.myspoti.extensions

import org.junit.Assert.*
import org.junit.Test

class QueueLookaheadTest {
    @Test fun keepsFirstFiveInOrderIncludingDuplicateRecordings() {
        val queue = listOf("a", "a", "b", "c", "d", "e")
        assertEquals(listOf("a", "a", "b", "c", "d"), QueueLookahead.next(queue))
    }

    @Test fun planNextByIdKeysByTrackIdAndOnlyReplansChangedNextTwo() {
        val (firstPlan, tracked) = QueueLookahead.planNextById(listOf("t1", "t2", "t3"), emptySet(), maxCount = 2)
        assertEquals(listOf("t1", "t2"), firstPlan)
        assertEquals(setOf("t1", "t2"), tracked)

        // Tail changes after index 2: already planned next-2 IDs need no re-planning.
        val (noChange, trackedAfterTailEdit) = QueueLookahead.planNextById(listOf("t1", "t2", "t99"), tracked, maxCount = 2)
        assertEquals(emptyList<String>(), noChange)
        assertEquals(setOf("t1", "t2"), trackedAfterTailEdit)

        // New track inserted at position 0 (Play Next / reorder): only newly entered ID is planned.
        val (afterInsert, trackedAfterInsert) = QueueLookahead.planNextById(listOf("t0", "t1", "t2"), trackedAfterTailEdit, maxCount = 2)
        assertEquals(listOf("t0"), afterInsert)
        assertEquals(setOf("t0", "t1"), trackedAfterInsert)
    }
}
