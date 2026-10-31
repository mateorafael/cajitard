package com.listo.pos.ecf

import kotlin.random.Random

/** Pure retry/backoff and state-transition rules (see Phase 0 ecf-queue-design.md). */
object QueueEngine {
    const val BASE_MS = 15_000L
    const val CAP_MS = 30 * 60_000L
    const val LEASE_MS = 2 * 60_000L
    const val CONTINGENCY_WINDOW_MS = 72 * 3_600_000L // VERIFIED: Decreto 587-24, Art. 40 (72 horas)
    val POLL_MS = longArrayOf(10_000, 30_000, 120_000, 900_000)

    /** Exponential backoff with full jitter. */
    fun backoffMs(attempts: Int, rnd: Random = Random.Default): Long {
        val ceil = minOf(CAP_MS, BASE_MS shl minOf(attempts, 20))
        return rnd.nextLong(BASE_MS / 3, ceil + 1)
    }

    fun pollDelayMs(polls: Int) = POLL_MS[minOf(polls, POLL_MS.size - 1)]

    enum class State { PENDING_SETUP, BUILT, SIGNED, SUBMITTING, SUBMITTED, ACCEPTED, ACCEPTED_CONDITIONAL, REJECTED, FAILED_RETRYABLE, DEAD }

    data class Transition(val state: State, val trackId: String? = null, val error: String? = null, val retry: Boolean = false)

    fun afterSubmit(r: SubmitResult): Transition = when (r) {
        is SubmitResult.Received -> Transition(State.SUBMITTED, trackId = r.trackId)
        is SubmitResult.Rejected -> Transition(State.REJECTED, error = r.message)
        is SubmitResult.Retryable -> Transition(State.FAILED_RETRYABLE, error = r.message, retry = true)
        is SubmitResult.NotConfigured -> Transition(State.FAILED_RETRYABLE, error = r.message, retry = true)
    }

    fun afterStatus(r: StatusResult): Transition? = when (r) {
        StatusResult.Accepted -> Transition(State.ACCEPTED)
        StatusResult.AcceptedConditional -> Transition(State.ACCEPTED_CONDITIONAL)
        is StatusResult.Rejected -> Transition(State.REJECTED, error = r.message)
        StatusResult.Pending, is StatusResult.Error -> null
    }

    val pickable = setOf(State.SIGNED, State.BUILT, State.FAILED_RETRYABLE)
}
