package com.sourcepoint.cmplibrary.integrations.didomi

/** A required vendor or purpose of Didomi: its id for Didomi calls and its Sourcepoint id, if it has one. */
internal data class DidomiEntityIds(val didomiId: String, val spId: String?)

internal class SpIdResolution(val didomiIds: Set<String>, val unknown: List<String>)

/**
 * Translates Sourcepoint ids to Didomi ids, only through the Sourcepoint id of the entities. An entity without one can't
 * be reached and a Didomi id is never taken for a Sourcepoint id, so ids that don't match are returned as [SpIdResolution.unknown].
 */
internal fun resolveSpIds(spIds: Collection<String>, candidates: List<DidomiEntityIds>): SpIdResolution {
    val bySpId = candidates.mapNotNull { c -> c.spId?.let { it to c.didomiId } }.toMap()
    val unknown = spIds.filter { it !in bySpId }.distinct()
    return SpIdResolution(spIds.mapNotNull { bySpId[it] }.toSet(), unknown)
}

internal class CustomConsentChanges(
    val enableVendors: Set<String>,
    val disableVendors: Set<String>,
    val enablePurposes: Set<String>,
    val disablePurposes: Set<String>,
)

/**
 * Callbacks waiting for something that happens later, completed in order. Main thread only.
 */
internal class PendingCallbacks<T> {
    class Entry<T>(val callback: (T) -> Unit) {
        var onDone: (() -> Unit)? = null
    }

    private val entries = ArrayDeque<Entry<T>>()

    fun add(callback: (T) -> Unit): Entry<T> = Entry(callback).also { entries.addLast(it) }

    /** @return false when there was nothing pending. */
    fun completeNext(value: T): Boolean {
        val entry = entries.removeFirstOrNull() ?: return false
        entry.onDone?.invoke()
        entry.callback(value)
        return true
    }

    /** @return false when [entry] was completed already. */
    fun complete(entry: Entry<T>, value: T): Boolean {
        if (!entries.remove(entry)) return false
        entry.onDone?.invoke()
        entry.callback(value)
        return true
    }

    /** Removes all, without calling them. */
    fun drain(): List<Entry<T>> = entries.toList().also { entries.clear(); it.forEach { e -> e.onDone?.invoke() } }
}

/**
 * Decides who gets a consent changed event. Didomi doesn't tell where a change comes from, so an event is attributed to
 * a pending custom consent call only when nothing else can have caused it: while the consent UI is displayed it may be
 * the user's action, which must always reach [report]; the pending call then completes on its own event or its timeout.
 * Changes while a message is being decided are silent and leave the pending calls alone.
 */
internal fun <T> routeConsentChange(
    isDecidingMessage: Boolean,
    isConsentUiDisplayed: Boolean,
    pending: PendingCallbacks<T>,
    consent: T,
    report: (T) -> Unit,
) {
    if (isDecidingMessage) return
    if (!isConsentUiDisplayed && pending.completeNext(consent)) return
    report(consent)
}
