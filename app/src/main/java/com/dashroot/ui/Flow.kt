package com.dashroot.ui

/** Pure presentation transitions. 流程只往前走：没有"退回上一页"这个事件。 */
internal enum class Flow { HOME, SELECT, PREPARE1, RUN1, DONE1, RESTART1, PREPARE2, RUN2, DONE2, RESTART2, COMPLETE }
internal enum class FlowEvent { NEXT, FINISH, RESET }
internal fun transition(current: Flow, event: FlowEvent, singleStage: Boolean = false): Flow = when (event) {
    FlowEvent.RESET -> Flow.HOME
    FlowEvent.FINISH -> when (current) {
        Flow.RUN1 -> if (singleStage) Flow.DONE2 else Flow.DONE1
        Flow.RUN2 -> Flow.DONE2
        else -> current
    }
    FlowEvent.NEXT -> when (current) {
        Flow.HOME -> Flow.SELECT; Flow.SELECT -> Flow.PREPARE1; Flow.PREPARE1 -> Flow.RUN1
        Flow.DONE1 -> Flow.RESTART1; Flow.RESTART1 -> Flow.PREPARE2; Flow.PREPARE2 -> Flow.RUN2
        Flow.DONE2 -> Flow.RESTART2; Flow.RESTART2 -> Flow.COMPLETE; else -> current
    }
}
