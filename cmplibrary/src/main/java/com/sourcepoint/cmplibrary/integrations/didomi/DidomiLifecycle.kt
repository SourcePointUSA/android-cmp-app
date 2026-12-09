package com.sourcepoint.cmplibrary.integrations.didomi

import android.content.ActivityNotFoundException
import java.util.Collections
import java.util.WeakHashMap

/**
 * The consent UI of Didomi (one at a time) as seen by the client: which view was handed to which owner.
 * Pure bookkeeping, so it can be tested without Didomi. [V] is the view and [O] the owner of the displayed UI (the
 * client binding of the library that asked for it).
 */
internal class ConsentUiSession<V : Any, O : Any> {
    /** The view handed to the client by `onUIReady` that was not finished yet. */
    var delivered: V? = null
        private set

    var owner: O? = null
        private set

    /** Views whose end is on its way (the UI was dismissed): they are still reported to their owner. Weak, so it cannot leak. */
    private val ending: MutableMap<V, O> = WeakHashMap()

    /** Views taken away from their owner: their end is not reported to anyone. Weak, so it cannot leak. */
    private val discarded: MutableSet<V> = Collections.newSetFromMap(WeakHashMap())

    /** What was displayed when its owner went away, to be shown again to the next one. */
    var interrupted: UiKind? = null
        private set

    var kind: UiKind = UiKind.NOTICE
        private set

    fun deliver(view: V, owner: O, kind: UiKind) {
        delivered = view
        this.owner = owner
        this.kind = kind
        interrupted = null
    }

    /**
     * The delivered UI is being dismissed: it is no longer displayed, but its end is still reported. The Didomi
     * finished event comes later, a load asked for in the meantime must not take the UI for a displayed one.
     */
    fun beginEnd() {
        val view = delivered ?: return
        ending[view] = owner ?: return
        delivered = null
        owner = null
    }

    /** @return the owner to report the end of [view] to; null when [view] was not delivered (or was discarded): nobody is told. */
    fun finish(view: V): O? {
        if (discarded.remove(view)) return null
        ending.remove(view)?.let { return it }
        if (delivered !== view) return null
        val finishedOwner = owner
        delivered = null
        owner = null
        return finishedOwner
    }

    /**
     * Takes the displayed UI away from [gone] (its Activity is destroyed, the view still holds the Activity).
     * @return the view to dismiss, null when [gone] has none displayed.
     */
    fun discardOwnedBy(gone: O): V? {
        val view = delivered?.takeIf { owner === gone } ?: ending.entries.firstOrNull { it.value === gone }?.key?.also { ending.remove(it) }
        view ?: return null
        if (delivered === view) {
            delivered = null
            owner = null
            interrupted = kind
        }
        discarded += view
        return view
    }

    /** @return who the end of [view] is reported to while it is displayed or on its way out, null otherwise. */
    fun ownerOf(view: V): O? = if (delivered === view) owner else ending[view]

    fun takeInterrupted(): UiKind? = interrupted.also { interrupted = null }
}

internal enum class UiKind { NOTICE, PREFERENCES }

/** The one client (library instance) the process-wide integration reports to: the one that acted last. */
internal class ActiveClient<B : Any> {
    var active: B? = null
        private set

    /** @return true when [client] was not the active one yet. */
    fun activate(client: B): Boolean {
        if (active === client) return false
        active = client
        return true
    }

    /** @return true when [client] was the active one, which is no longer. Releasing another one changes nothing. */
    fun release(client: B): Boolean {
        if (active !== client) return false
        active = null
        return true
    }
}

internal enum class RequestKind { LOAD_MESSAGE, PRIVACY_MANAGER }

/**
 * A new request replaces the one in flight, as Didomi shows one UI at a time. A newer request of the same kind and
 * owner simply wins, any other replaced request is lost and must be reported to its owner.
 */
internal class RequestArbiter<O : Any> {
    class Lost<O>(val kind: RequestKind, val owner: O)

    private var inFlight: Lost<O>? = null

    /** Who the request in flight belongs to. */
    val owner: O? get() = inFlight?.owner

    /** @return the request that was replaced and is lost, null when there is none. */
    fun begin(kind: RequestKind, owner: O): Lost<O>? {
        val lost = inFlight?.takeIf { it.kind != kind || it.owner !== owner }
        inFlight = Lost(kind, owner)
        return lost
    }

    fun end() {
        inFlight = null
    }
}

/** Errors about the network are transient: they must not wipe a consent the user gave. */
internal fun cleansUserDataOnError(cleanUserDataOnError: Boolean, networkRelated: Boolean): Boolean =
    cleanUserDataOnError && !networkRelated

/** The consent is complete (what Didomi stores for IAB too) once its consent changed event came, which follows the save. */
internal class SavedConsentGate {
    private var waiting: (() -> Unit)? = null
    private var savedSinceShown = false

    fun uiShown() {
        savedSinceShown = false
        waiting = null
    }

    fun consentSaved() {
        savedSinceShown = true
        val release = waiting ?: return
        waiting = null
        release()
    }

    /**
     * Runs [complete] now when no choice was made or Didomi already reported the save, else once the save is
     * reported ([release] runs it anyway, e.g. on a timeout).
     * @return true when it was held back.
     */
    fun whenSaved(choiceChanged: Boolean, complete: () -> Unit): Boolean {
        if (!choiceChanged || savedSinceShown) {
            complete()
            return false
        }
        waiting = complete
        return true
    }

    fun release() {
        val release = waiting ?: return
        waiting = null
        release()
    }

    fun cancel() {
        waiting = null
    }
}

/** Calls after dispose are an error for the client, not silence. */
internal class DisposeGuard(private val report: (String) -> Unit) {
    var disposed = false
        private set

    fun dispose() {
        disposed = true
    }

    /** @return true when [action] may go on. */
    fun allows(action: String): Boolean {
        if (!disposed) return true
        report("SpConsentLib was disposed: $action was ignored. Create a new SpConsentLib.")
        return false
    }
}

/** Runs a task later, like a Handler: a seam so that the timers can be tested without Android. */
internal interface TimerScheduler {
    fun postDelayed(delayMillis: Long, task: Runnable)
    fun remove(task: Runnable)
}

/**
 * Tells once that the user left the displayed consent UI alone for [timeoutMillis]. [start] begins the countdown for a
 * newly displayed UI, [interaction] (touch, key, scroll, action) restarts it, and [stop] ends the watch. After it fired
 * it is quiet until the next [start]. A [timeoutMillis] of 0 or less turns it off: nothing is ever scheduled.
 */
internal class InactivityWatch(
    private val timeoutMillis: Long,
    private val scheduler: TimerScheduler,
    private val onInactive: () -> Unit,
) {
    private var running = false
    private val expire = Runnable {
        if (!running) return@Runnable
        running = false
        onInactive()
    }

    val enabled: Boolean get() = timeoutMillis > 0

    fun start() {
        if (!enabled) return
        running = true
        restart()
    }

    fun interaction() {
        if (running) restart()
    }

    fun stop() {
        running = false
        scheduler.remove(expire)
    }

    private fun restart() {
        scheduler.remove(expire)
        scheduler.postDelayed(timeoutMillis, expire)
    }
}

/**
 * Runs [navigate] (what Didomi does with a link that leaves the notice: start an activity) and keeps its failure from
 * crashing the host: when nothing can open [url] the navigation is consumed and [onNoActivity] is told.
 * @return what [navigate] returned, true when it failed.
 */
internal inline fun consumeUnopenableNavigation(url: String, onNoActivity: (String) -> Unit, navigate: () -> Boolean): Boolean =
    try {
        navigate()
    } catch (e: ActivityNotFoundException) {
        onNoActivity(url)
        true
    } catch (e: SecurityException) {
        // An activity exists but may not be started by this app: for the client that is the same as none
        onNoActivity(url)
        true
    }
