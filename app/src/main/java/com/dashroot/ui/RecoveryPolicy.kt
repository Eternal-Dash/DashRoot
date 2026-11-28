package com.dashroot.ui

/** A pending recovery is replayed until explicitly accepted or cancelled, without re-logging. */
internal enum class RecoveryDecision { NONE, REPORT_INTERRUPTED, SHOW_PENDING }

internal fun recoveryDecision(active: Boolean, pending: Boolean, previousToken: String?, currentToken: String): RecoveryDecision = when {
    pending -> RecoveryDecision.SHOW_PENDING
    active && previousToken != currentToken -> RecoveryDecision.REPORT_INTERRUPTED
    else -> RecoveryDecision.NONE
}

internal fun bootCountAdvanced(previous: Int, current: Int): Boolean = previous >= 0 && current > previous
