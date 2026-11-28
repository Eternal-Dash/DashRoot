package com.dashroot.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FlowTest {
    @Test fun completeTwoStageJourney() {
        var state = Flow.HOME
        val journey = listOf(
            FlowEvent.NEXT to Flow.SELECT, FlowEvent.NEXT to Flow.PREPARE1,
            FlowEvent.NEXT to Flow.RUN1, FlowEvent.FINISH to Flow.DONE1,
            FlowEvent.NEXT to Flow.RESTART1, FlowEvent.NEXT to Flow.PREPARE2,
            FlowEvent.NEXT to Flow.RUN2, FlowEvent.FINISH to Flow.DONE2,
            FlowEvent.NEXT to Flow.RESTART2, FlowEvent.NEXT to Flow.COMPLETE
        )
        journey.forEach { (event, expected) -> state = transition(state, event); assertEquals(expected, state) }
    }

    /** 流程没有"退回上一页"：任何状态收到 NEXT 只会前进或原地不动，绝不会回退。 */
    @Test fun journeyNeverGoesBackwards() {
        val order = listOf(Flow.HOME, Flow.SELECT, Flow.PREPARE1, Flow.RUN1, Flow.DONE1, Flow.RESTART1,
            Flow.PREPARE2, Flow.RUN2, Flow.DONE2, Flow.RESTART2, Flow.COMPLETE)
        order.forEach { from ->
            val next = transition(from, FlowEvent.NEXT)
            assertTrue("$from → $next 不是前进", next == from || order.indexOf(next) == order.indexOf(from) + 1)
        }
    }

    @Test fun completeSingleStageFastTrackJourney() {
        var state = Flow.HOME
        val journey = listOf(
            FlowEvent.NEXT to Flow.SELECT, FlowEvent.NEXT to Flow.PREPARE1,
            FlowEvent.NEXT to Flow.RUN1, FlowEvent.FINISH to Flow.DONE2,
            FlowEvent.NEXT to Flow.RESTART2, FlowEvent.NEXT to Flow.COMPLETE,
        )
        journey.forEach { (event, expected) ->
            state = transition(state, event, singleStage = true)
            assertEquals(expected, state)
        }
    }

    @Test fun resetFromEveryStateAndIgnoreInvalidEvents() {
        Flow.entries.forEach { assertEquals(Flow.HOME, transition(it, FlowEvent.RESET)) }
        assertEquals(Flow.RUN1, transition(Flow.RUN1, FlowEvent.NEXT))
        assertEquals(Flow.RESTART1, transition(Flow.RESTART1, FlowEvent.FINISH))
    }
}
