package com.sourcepoint.cmplibrary.integrations.didomi

/** A required vendor or purpose of Didomi: its id for Didomi calls and its Sourcepoint id, if it has one. */
internal data class DidomiEntityIds(val didomiId: String, val spId: String?)

internal class IdResolution(val didomiIds: Set<String>, val unknown: List<String>)

/**
 * Translates the ids given to a custom consent call to Didomi ids. The Sourcepoint id of an entity is tried first and
 * the Didomi id second, so clients that already use Didomi ids keep working and a Sourcepoint id wins when both match
 * different entities. Ids that match neither are returned as [IdResolution.unknown].
 */
internal fun resolveCustomConsentIds(ids: Collection<String>, candidates: List<DidomiEntityIds>): IdResolution {
    val bySpId = candidates.mapNotNull { c -> c.spId?.let { it to c.didomiId } }.toMap()
    val didomiIds = candidates.map { it.didomiId }.toSet()
    fun resolve(id: String): String? = bySpId[id] ?: id.takeIf { it in didomiIds }
    val unknown = ids.filter { resolve(it) == null }.distinct()
    return IdResolution(ids.mapNotNull { resolve(it) }.toSet(), unknown)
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
