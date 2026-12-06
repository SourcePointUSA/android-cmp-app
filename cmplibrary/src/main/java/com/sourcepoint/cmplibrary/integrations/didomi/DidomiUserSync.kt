package com.sourcepoint.cmplibrary.integrations.didomi

import io.didomi.sdk.Didomi
import io.didomi.sdk.DidomiUserParameters
import io.didomi.sdk.events.EventListener
import io.didomi.sdk.events.SyncErrorEvent
import io.didomi.sdk.events.SyncReadyEvent
import io.didomi.sdk.user.model.UserAuthWithoutParams

/**
 * Maps Sourcepoint's `authId` to Didomi's organization user id and tracks the cross-device sync it triggers.
 *
 * `Didomi.setUser` only starts a sync (it is not blocking and it takes no callback): the outcome comes as a
 * `SyncReadyEvent` (also when there was nothing to apply) or a `SyncErrorEvent`. The need for a notice is only
 * known once the user's consent was synced, so the load waits for it.
 *
 * Not thread safe: use it from the main thread only. [post] hops Didomi's event callbacks to it.
 */
internal class DidomiUserSync(
    private val gateway: Gateway,
    private val post: (() -> Unit) -> Unit,
) {

    /** What the sync needs from Didomi. */
    interface Gateway {
        /** Starts listening to the outcome of the sync, which is reported on any thread. Returns the way to stop. */
        fun listen(onReady: (organizationUserId: String?) -> Unit, onError: () -> Unit): () -> Unit

        /** Sets Didomi's organization user, which starts the sync. Didomi must be ready. */
        fun setUser(authId: String)
    }

    // Didomi's current user if its sync succeeded; cleared when the user changes. A failed sync is not recorded.
    private var syncedAuthId: String? = null
    private var inFlightAuthId: String? = null
    private var stopListening: (() -> Unit)? = null
    private var onSynced: (() -> Unit)? = null

    /**
     * Makes sure the user [authId] is synced before the load continues with [onDone].
     *
     * - null/empty [authId]: keeps the user Didomi already has, it doesn't clear it. If a sync is running the load
     *   waits for it like a repeated load of that user (returns true, [onDone] replaces the waiting one), otherwise
     *   returns false and [onDone] is not called.
     * - an [authId] that is already synced and is still Didomi's user: nothing to do, returns false.
     * - the same user's sync is already running (e.g. `loadMessage` repeated from `onResume`): doesn't sync again,
     *   [onDone] replaces the previous waiting load and is called once the running sync is over.
     * - otherwise: sets the user (a different one supersedes a running sync) and returns true. [onDone] is called on
     *   the main thread when the sync succeeded or failed, whatever the outcome the load goes on.
     *
     * Didomi must be ready.
     */
    fun sync(authId: String?, onDone: () -> Unit): Boolean {
        if (authId.isNullOrEmpty()) {
            // Keeps the user Didomi has: a sync still running for it must be waited for, not abandoned
            if (inFlightAuthId == null) return false
            onSynced = onDone
            return true
        }
        if (authId == inFlightAuthId) {
            onSynced = onDone
            return true
        }
        if (authId == syncedAuthId) {
            cancel()
            return false
        }
        cancel()
        inFlightAuthId = authId
        onSynced = onDone
        // Listening first, so that no outcome is missed
        stopListening = gateway.listen(
            onReady = { id -> post { complete(authId, ready = true, organizationUserId = id) } },
            onError = { post { complete(authId, ready = false) } },
        )
        // Didomi's user is about to change (or the sync to restart): what was synced is no longer the current user
        syncedAuthId = null
        try {
            gateway.setUser(authId)
        } catch (e: Throwable) {
            cancel()
            throw e
        }
        return true
    }

    /** Stops waiting for the running sync, if any. Didomi's sync itself can't be cancelled. */
    fun cancel() {
        stopListening?.invoke()
        stopListening = null
        inFlightAuthId = null
        onSynced = null
    }

    private fun complete(authId: String, ready: Boolean, organizationUserId: String? = authId) {
        // Outcome of a user that is no longer the one being synced
        if (authId != inFlightAuthId) return
        if (ready && organizationUserId != authId) return
        val done = onSynced
        cancel()
        if (ready) syncedAuthId = authId
        done?.invoke()
    }
}

internal class RealDidomiUserSyncGateway(private val didomi: Didomi) : DidomiUserSync.Gateway {

    override fun listen(onReady: (String?) -> Unit, onError: () -> Unit): () -> Unit {
        val listener = object : EventListener() {
            override fun syncReady(event: SyncReadyEvent) = onReady(event.organizationUserId)
            override fun syncError(event: SyncErrorEvent) = onError()
        }
        didomi.addEventListener(listener)
        return { runCatching { didomi.removeEventListener(listener) } }
    }

    override fun setUser(authId: String) {
        didomi.setUser(DidomiUserParameters(userAuth = UserAuthWithoutParams(authId)))
    }
}
