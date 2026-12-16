package com.sourcepoint.cmplibrary.integrations.didomi

import android.app.Activity
import android.app.Application
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.LifecycleOwner
import com.sourcepoint.cmplibrary.SpClient
import com.sourcepoint.cmplibrary.model.MessageLanguage
import com.sourcepoint.cmplibrary.model.exposed.SPConsents
import io.didomi.sdk.Didomi
import io.didomi.sdk.DidomiInitializeParameters
import io.didomi.sdk.events.ErrorType
import org.json.JSONObject
import java.lang.ref.WeakReference

/**
 * What one `SpConsentLib` brings to the process-wide [DidomiIntegration]: who to call back and how it was configured.
 * The integration reports to the binding that acted last, so a library that is not the latest does not go dead: its next
 * call makes it the active one again. A released binding (`dispose()`, or its Activity was destroyed) reports an error
 * for every call instead.
 */
class DidomiClientBinding(
    val config: DidomiConfig,
    val spClient: SpClient,
    val messageTimeoutMillis: Long = 5000L,
    messageLanguage: MessageLanguage = MessageLanguage.BROWSER_DEFAULT,
    val isOffline: () -> Boolean = { false },
    val dismissMessageOnBackPress: Boolean = true,
) {
    internal val languageCode = resolveDidomiLanguage(config.languageCode, messageLanguage)

    /** Whether to wipe Didomi's data when an error is reported to the client (`SpConsentLib.cleanUserDataOnError`). */
    @Volatile
    var cleanUserDataOnError: () -> Boolean = { false }

    internal val guard = DisposeGuard { message -> spClient.onError(errorFor(message, offline = false)) }

    val isReleased: Boolean get() = guard.disposed
}

/**
 * Orchestrator of the Didomi SDK, which is a process-wide singleton: so is this integration ([obtain]). It reports to
 * the [DidomiClientBinding] that acted last.
 *
 * Responsibilities:
 * - Initialize Didomi SDK with manual UI handling mode
 * - Bridge Didomi events to Sourcepoint callbacks
 * - Manage Didomi consent UI lifecycle
 * - Map consent data between SDKs
 *
 * All state is confined to the main thread. Public entry points can be called from any thread and hop to main.
 */
class DidomiIntegration private constructor() : ResettableConsent {

    private val clients = ActiveClient<DidomiClientBinding>()
    private val client: DidomiClientBinding? get() = clients.active

    private val didomi = Didomi.getInstance()
    private val consentSource = DidomiConsentSource(didomi)
    private val consentMapper = DidomiConsentMapper(consentSource)
    private val eventAdapter = DidomiEventAdapter()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scheduler = object : TimerScheduler {
        override fun postDelayed(delayMillis: Long, task: Runnable) {
            mainHandler.postDelayed(task, delayMillis)
        }

        override fun remove(task: Runnable) = mainHandler.removeCallbacks(task)
    }
    private val consentActions = DidomiConsentActions(
        didomi = RealDidomiGateway(didomi) { isReady },
        // Like consent changed events, not reported while a load is deciding: that load reports the result itself
        onConsentUnchanged = { reportUnchangedConsent(false, isDecidingMessage) { client?.spClient?.onConsentReady(getUserConsents()) } },
        onError = { reportError(it, cleanData = false) },
    )

    private val pendingCustomConsents = PendingCallbacks<SPConsents>()
    private val languageUpdate = LanguageUpdateGate()
    // A failed update keeps Didomi's language, which is no reason to block the notice for good
    private val languageTimeout = Runnable { languageUpdateDone() }

    private var isClearingData = false

    // The consent UI handed to a client, and the Back handling that goes with it
    private val session = ConsentUiSession<View, DidomiClientBinding>()
    private var unregisterBack: (() -> Unit)? = null
    private var requestedUi = UiKind.NOTICE

    // Opt-in (DidomiConfig.messageInactivityTimeoutMillis): of the displayed UI only
    private var inactivity: InactivityWatch? = null

    // Holds onSpFinished until Didomi reported that it saved the choice the user made
    private val savedConsent = SavedConsentGate()
    private val savedConsentTimeout = Runnable { savedConsent.release() }

    // Android TV: Didomi shows its own native screens, no View is handed out (see DidomiTelevision.kt)
    private var television = false
    private var tvUiShown = false
    private var tvOwner: DidomiClientBinding? = null
    private val tvFinishCheck = Runnable { checkTvConsentUiFinished() }

    // Of the displayed UI: whether an action was reported, and the user's choice when it was displayed
    private var actionReported = false
    private var choiceAtUiReady: String? = null

    // Sent along with every action of the user, as given to the last load that was not ignored
    private var pubData: JSONObject? = null
    private var initialized = false
    private var application: Application? = null
    private var initParams: DidomiInitializeParameters? = null
    private var appliedLanguage: String? = null

    // The integration lives as long as the process: only its clients come and go
    override val isDisposed: Boolean get() = false
    private var isReady = false

    // Set by clearLocalData: consent events and flow completions that come in afterwards belong to the wiped consent.
    // Cleared by the next load or rejectAll, which start a new consent flow.
    private var consentWasReset = false

    // Set when Didomi failed to initialize. The next load tries again: the failure may have been the network.
    private var initError: String? = null

    // Incremented by every load, so that late events (Didomi ready, timeout) of a superseded load are ignored
    private var loadId = 0
    private var pendingLoad: PendingLoad? = null
    private var isDecidingMessage = false
    private var timeoutRunnable: Runnable? = null

    // Didomi shows one UI at a time: a request replaced by one of another kind (or client) is reported, not dropped silently
    private val arbiter = RequestArbiter<DidomiClientBinding>()

    private class PendingLoad(
        val loadId: Int,
        val binding: DidomiClientBinding,
        val activity: Activity,
        val showsPreferences: Boolean = false,
        val authId: String? = null,
    )

    // authId -> Didomi's organization user id, synced before deciding whether a message is needed
    private val userSync = DidomiUserSync(RealDidomiUserSyncGateway(didomi), post = ::onMain)

    init {
        setupEventCallbacks()
    }

    /**
     * Makes [binding] the client of the integration and initializes Didomi the first time. Safe to call more than once.
     * Must be called from Application.onCreate() or Activity.onCreate().
     */
    fun attach(binding: DidomiClientBinding, application: Application) = onMain {
        if (!binding.guard.allows("attach")) return@onMain
        clients.activate(binding)
        DidomiLocalData.activeIntegration = WeakReference(this)
        DidomiLocalData.rememberContext(application)
        if (!initialized) {
            initialized = true
            this.application = application
            consentSource.attach(application)
            initializeDidomi(application, binding)
        } else {
            updateLanguage(binding.languageCode)
        }
    }

    private fun initializeDidomi(application: Application, binding: DidomiClientBinding) {
        val config = binding.config
        television = isTelevision(application)
        val params = didomiInitializeParameters(config, binding.languageCode, television)
        initParams = params

        // Listener first, so that no event emitted during initialization is missed
        didomi.addEventListener(eventAdapter)

        // Initializing again would reset an already ready Didomi (e.g. when the Activity is recreated)
        if (!didomi.isReady) {
            didomi.initialize(application, params)
            appliedLanguage = binding.languageCode
        } else {
            // Initialization parameters do not apply to a Didomi that is already ready
            updateLanguage(binding.languageCode)
        }

        // Called right away when Didomi is already ready
        didomi.onReady { onMain { didomiReady() } }
    }

    private fun updateLanguage(code: String?) {
        if (code == null || code == appliedLanguage || !didomi.isReady) return
        appliedLanguage = code
        if (languageUpdate.begin { didomi.updateSelectedLanguage(code) }) {
            mainHandler.postDelayed(languageTimeout, LANGUAGE_UPDATE_TIMEOUT_MILLIS)
        }
    }

    /**
     * Release [binding] when [activity] is destroyed, so that host apps don't have to dispose the library.
     * Activities that are not lifecycle owners (i.e. not a ComponentActivity) are not supported by Didomi's UI anyway.
     */
    fun disposeWith(binding: DidomiClientBinding, activity: Activity) = onMain {
        (activity as? LifecycleOwner)?.lifecycle?.doOnDestroy { release(binding) }
    }

    /**
     * [binding] is done: its callbacks stop and nothing of it is kept. A consent UI displayed for it is dismissed (it holds
     * its Activity) and shown again to the next client that loads a message. The integration itself stays, as Didomi does.
     */
    fun release(binding: DidomiClientBinding) = onMain {
        if (binding.isReleased) return@onMain
        binding.guard.dispose()
        clients.release(binding)
        if (pendingLoad?.binding === binding) pendingLoad = null
        if (arbiterOwner === binding) {
            arbiterOwner = null
            invalidateLoad()
        }
        if (tvOwner === binding) {
            // Didomi's TV screens are not tied to the Activity, but their flow is: it ends with its owner
            resetTvFlow()
            dismissUi().forEach { Log.w(TAG, it) }
        }
        session.discardOwnedBy(binding)?.let { view ->
            savedConsent.cancel()
            mainHandler.removeCallbacks(savedConsentTimeout)
            dropBackHandling()
            dismissUi().forEach { Log.w(TAG, it) }
            // Nobody is going to receive the view, so nobody else cleans it up
            cleanUpView(view)
        }
    }

    /** What the binding's calls must pass through: a released binding is told, not obeyed. */
    private fun act(binding: DidomiClientBinding, action: String, block: () -> Unit) = onMain {
        if (!binding.guard.allows(action)) return@onMain
        clients.activate(binding)
        block()
    }

    /**
     * Load consent message if needed.
     * Should be called from Activity.onResume().
     */
    fun loadMessage(binding: DidomiClientBinding, activity: Activity, authId: String? = null, pubData: JSONObject? = null) =
        act(binding, "loadMessage") {
            // Typically called from onResume: don't restart the load (and its timeout) while the UI is on screen
            if (isConsentUIDisplayed()) return@act
            this.pubData = pubData?.let { JSONObject(it.toString()) }
            retryInitializationIfFailed()
            val load = startLoad(binding, activity, RequestKind.LOAD_MESSAGE, authId)
            initError?.let { return@act failLoad(load.loadId, it) }
            if (isReady) {
                syncUserAndLoadMessage(load)
            } else {
                pendingLoad = load
            }
        }

    /**
     * Show privacy manager (Didomi's preferences).
     * Which privacy manager, tab or campaign is shown is up to the Didomi notice configuration.
     */
    fun showPrivacyManager(binding: DidomiClientBinding, activity: Activity) = act(binding, "loadPrivacyManager") {
        if (isReady && session.delivered != null) {
            // Didomi shows the preferences in the view that is displayed, it hands no new one over
            val fragmentActivity = activity as? FragmentActivity
                ?: return@act reportError("Didomi integration requires a FragmentActivity (e.g. AppCompatActivity)")
            requestedUi = UiKind.PREFERENCES
            runCatching { didomi.showPreferences(fragmentActivity) }
                .onFailure { reportError("Unable to show Didomi preferences: ${it.message}") }
            return@act
        }
        retryInitializationIfFailed()
        val load = startLoad(binding, activity, RequestKind.PRIVACY_MANAGER)
        initError?.let { return@act failLoad(load.loadId, it) }
        if (isReady) {
            showPreferences(load)
        } else {
            pendingLoad = load.copyForPreferences()
        }
    }

    /**
     * Dismiss whichever Didomi consent UI is currently displayed.
     */
    fun dismissMessage(binding: DidomiClientBinding) = act(binding, "dismissMessage") {
        if (!isReady) return@act
        dismissUi().forEach { reportError(it) }
    }

    /** @return a message for each Didomi call that failed, nothing is reported here. */
    private fun dismissUi(): List<String> {
        // On its way out: the user can no longer be inactive on it
        inactivity?.stop()
        // The notice's WebView can be on screen before Didomi reports it as visible, so don't gate on the visibility flags
        return listOfNotNull(
            runCatching { didomi.hidePreferences() }.exceptionOrNull()
                ?.let { "Unable to dismiss Didomi preferences: ${it.message}" },
            runCatching { didomi.hideNotice() }.exceptionOrNull()
                ?.let { "Unable to dismiss Didomi notice: ${it.message}" },
        )
    }

    /**
     * Reject all purposes and vendors through Didomi. The UI, if any, is left alone.
     * The client hears back through [SpClient.onConsentReady], from Didomi's consent changed event (or right away when
     * the consent was already rejected). Reports an error when Didomi is not ready, nothing is queued.
     */
    fun rejectAll(binding: DidomiClientBinding) = act(binding, "rejectAll") {
        startRejectAll(false, clearReset = { consentWasReset = false }, rejectAll = consentActions::rejectAll)
    }

    /**
     * Grants consent to Sourcepoint vendor and purpose ids on top of the current consent. [success] is called once, on the
     * main thread, with the resulting consent: after Didomi saved it, or right away when nothing changed. That change is
     * reported only through [success], [SpClient.onConsentReady] is not called for it. Unknown ids are skipped and
     * reported in one [SpClient.onError] while the known ones are applied and [success] is called; when none is known,
     * or when Didomi is not ready, [SpClient.onError] is called, nothing is changed and [success] is not called.
     */
    fun customConsentGDPR(
        binding: DidomiClientBinding,
        vendors: List<String>,
        categories: List<String>,
        legIntCategories: List<String>,
        success: (SPConsents?) -> Unit
    ) = updateCustomConsent(binding, true, vendors, categories, legIntCategories, success)

    /** Same as [customConsentGDPR], to revoke consent. */
    fun deleteCustomConsentTo(
        binding: DidomiClientBinding,
        vendors: List<String>,
        categories: List<String>,
        legIntCategories: List<String>,
        success: (SPConsents?) -> Unit
    ) = updateCustomConsent(binding, false, vendors, categories, legIntCategories, success)

    private fun updateCustomConsent(
        binding: DidomiClientBinding,
        grant: Boolean,
        vendors: List<String>,
        categories: List<String>,
        legIntCategories: List<String>,
        success: (SPConsents?) -> Unit,
    ) = act(binding, if (grant) "customConsentGDPR" else "deleteCustomConsentTo") {
        consentWasReset = false
        val changed = consentActions.updateCustomConsent(grant, vendors, categories, legIntCategories) ?: return@act
        if (!changed) return@act success(getUserConsents())

        val entry = pendingCustomConsents.add { success(it) }
        // Didomi emits its consent changed event once saved: if it never comes, the consent is reported anyway
        val timeout = Runnable { pendingCustomConsents.complete(entry, getUserConsents()) }
        entry.onDone = { mainHandler.removeCallbacks(timeout) }
        mainHandler.postDelayed(timeout, CUSTOM_CONSENT_TIMEOUT_MILLIS)
    }

    /**
     * Remove all consent and user data from Didomi. Safe at any time: when Didomi is not ready yet the reset is applied
     * by Didomi during its initialization. Didomi stays ready (no re-initialization), so the next [loadMessage] asks
     * for consent again. A displayed consent UI is dismissed first, as it would show stale data.
     */
    fun clearLocalData(binding: DidomiClientBinding) = act(binding, "clearLocalData") { resetLocalData() }

    /** Must run on the main thread. False when nothing was reset (already resetting or Didomi refused). */
    override fun resetLocalData(): Boolean {
        if (isClearingData) return false
        isClearingData = true
        try {
            if (isReady) {
                // The dismissal's UI finished event must not complete the flow with the consent that is about to be wiped
                consentWasReset = true
                // The UI is on its way out: still reported to its client when Didomi says so, but no longer displayed
                session.beginEnd()
                dropBackHandling()
                dismissUi().forEach { Log.w(TAG, it) }
            }
            consentWasReset = true
            resetTvFlow()
            savedConsent.cancel()
            // Their change is wiped with the rest, there is no consent to report for it
            pendingCustomConsents.drain().forEach { reportError("Consent was cleared before the custom consent change was reported", cleanData = false) }
            val reset = consentActions.reset()
            if (!reset) Log.w(TAG, "Unable to reset Didomi")
            return reset
        } finally {
            isClearingData = false
        }
    }

    /**
     * Get current consent data.
     */
    fun getUserConsents(): SPConsents {
        return consentMapper.mapToSourcepoint()
    }

    private val webViewSharing = WebViewConsentSharing(
        shouldCollectConsent = { consentSource.shouldCollect() },
        javaScript = { didomi.getJavaScriptForWebView() },
        scripts = WebKitDocumentStartScripts(),
    )

    /**
     * Shares the consent of the app with the page of [webView], which runs the Didomi Web SDK (`WebView.preloadConsent`).
     * Waits for Didomi when it is not ready yet.
     */
    fun shareConsentWithWebView(webView: WebView, allowedOrigins: Set<String>?) {
        didomi.onReady { onMain { webViewSharing.share(webView, allowedOrigins) } }
    }

    /**
     * Check if consent should be collected.
     */
    fun shouldCollectConsent(): Boolean {
        return consentSource.shouldCollect()
    }

    private fun setupEventCallbacks() {
        eventAdapter.onConsentUIReady = { view -> onMain { consentUiReady(view) } }

        eventAdapter.onConsentUIFinished = { view -> onMain { consentUiFinished(view) } }

        eventAdapter.onNativeUiShown = { onMain { onTvUiShown() } }

        // The notice hides before the preferences show when the user opens them: wait for things to settle
        eventAdapter.onNativeUiHidden = {
            onMain {
                if (television && tvUiShown) {
                    mainHandler.removeCallbacks(tvFinishCheck)
                    mainHandler.postDelayed(tvFinishCheck, TV_UI_SETTLE_MILLIS)
                }
            }
        }

        eventAdapter.onAction = { type ->
            onMain {
                val owner = session.owner
                if (session.delivered != null) actionReported = true
                inactivity?.interaction()
                reportUserAction(
                    type = type,
                    view = session.delivered,
                    pubData = pubData,
                    languageCode = owner?.languageCode,
                    isActive = owner != null && !consentWasReset,
                ) { view, action ->
                    // What the client returns is not used: Didomi has already applied the user's choice
                    owner?.spClient?.onAction(view, action)
                }
            }
        }

        eventAdapter.onConsentChanged = {
            // Changes that happen while deciding the message (e.g. sync or migration) are not user actions
            onMain {
                if (isReady && !consentWasReset) {
                    savedConsent.consentSaved()
                    routeConsentChange(isDecidingMessage, session.delivered != null || tvUiShown, pendingCustomConsents, getUserConsents()) {
                        // On a TV the flow's owner hears it, whatever binding acted last
                        val target = if (tvUiShown) tvOwner?.takeUnless { o -> o.isReleased } else client
                        target?.spClient?.onConsentReady(it)
                    }
                }
            }
        }

        eventAdapter.onLanguageUpdateDone = { onMain { languageUpdateDone() } }

        eventAdapter.onError = { type, message -> onMain { didomiError(type, message) } }
    }

    /**
     * Didomi showed its own TV notice or preferences. They belong to the client whose request brought them up, else to
     * the one they already belonged to (the preferences the user opens from the notice), else to the one that acted last.
     */
    private fun onTvUiShown() {
        if (!television) return
        mainHandler.removeCallbacks(tvFinishCheck)
        val owner = (arbiter.owner ?: tvOwner ?: client)?.takeUnless { it.isReleased }
        if (owner == null) {
            // Nobody to report to: nobody is going to dismiss it either
            resetTvFlow()
            dismissUi().forEach { Log.w(TAG, it) }
            return
        }
        cancelTimeout()
        arbiter.end()
        tvOwner = owner
        tvUiShown = true
    }

    /**
     * Android TV: the counterpart of Didomi's UI finished event, which a native UI does not emit. Reports to the binding
     * that owns the TV flow, whatever binding acted last.
     */
    private fun checkTvConsentUiFinished() {
        if (!television) return
        val noticeVisible = runCatching { didomi.isNoticeVisible() }.getOrDefault(false)
        val preferencesVisible = runCatching { didomi.isPreferencesVisible() }.getOrDefault(false)
        if (!tvConsentUiFinished(tvUiShown, noticeVisible, preferencesVisible)) return
        val owner = tvOwner
        resetTvFlow()
        if (consentWasReset || owner == null || owner.isReleased) return
        owner.spClient.onSpFinished(getUserConsents())
    }

    /** The TV flow is over, or its owner is gone: nothing of it may be reported afterwards. */
    private fun resetTvFlow() {
        mainHandler.removeCallbacks(tvFinishCheck)
        tvUiShown = false
        tvOwner = null
    }

    /**
     * Didomi emits this for the notice and for the preferences that [showPrivacyManager] opens (own WebView, no notice
     * underneath): the view goes to the client that asked, which is the one that acted last.
     */
    private fun consentUiReady(view: View) {
        val owner = client
        if (owner == null || owner.isReleased) {
            // Nobody to hand the view to: it would sit on screen with nobody to remove it
            dismissUi().forEach { Log.w(TAG, it) }
            cleanUpView(view)
            return
        }
        cancelTimeout()
        arbiter.end()
        session.deliver(view, owner, requestedUi)
        requestedUi = UiKind.NOTICE
        actionReported = false
        choiceAtUiReady = consentSource.snapshot()?.choiceSignature()
        savedConsent.uiShown()
        mainHandler.removeCallbacks(savedConsentTimeout)
        view.handleBackPress()
        view.reportClientCallbacks()
        owner.spClient.onUIReady(view)
        startInactivityWatch(view, owner)
        view.post { view.requestFocus() }
    }

    /** Only for a view that was delivered to a client, and to that client: Didomi may finish a UI that was dismissed meanwhile. */
    private fun consentUiFinished(view: View) {
        // The watch belongs to the displayed UI: the end of one already on its way out must not stop the next one's
        val wasDisplayed = session.delivered === view
        val owner = session.finish(view)
        if (wasDisplayed) inactivity?.stop()
        if (owner == null) {
            // Didomi hands the view over once finished: nobody else is going to clean it up
            cleanUpView(view)
            return
        }
        dropBackHandling()
        if (owner.isReleased) return
        reportInferredAction(owner, view)
        owner.spClient.onUIFinished(view)
        if (consentWasReset) return
        // Didomi saves the choice asynchronously and tells afterwards: don't report a consent from before the choice
        val choiceChanged = consentSource.snapshot()?.choiceSignature() != choiceAtUiReady
        val held = savedConsent.whenSaved(choiceChanged) {
            if (!owner.isReleased && !consentWasReset) owner.spClient.onSpFinished(getUserConsents())
        }
        if (held) mainHandler.postDelayed(savedConsentTimeout, SAVED_CONSENT_TIMEOUT_MILLIS)
    }

    private fun startLoad(binding: DidomiClientBinding, activity: Activity, kind: RequestKind, authId: String? = null): PendingLoad {
        arbiter.begin(kind, binding)?.let { lost ->
            val what = if (lost.kind == RequestKind.LOAD_MESSAGE) "loadMessage" else "loadPrivacyManager"
            val by = if (kind == RequestKind.LOAD_MESSAGE) "loadMessage" else "loadPrivacyManager"
            if (!lost.owner.isReleased) {
                lost.owner.spClient.onError(errorFor("$what was replaced by a newer $by before it could be shown", offline = false))
            }
        }
        arbiterOwner = binding
        consentWasReset = false
        savedConsent.cancel()
        mainHandler.removeCallbacks(savedConsentTimeout)
        loadId++
        isDecidingMessage = true
        pendingLoad = null
        startTimeout(binding, loadId)
        return PendingLoad(loadId, binding, activity, authId = authId)
    }

    // The client the request in flight belongs to
    private var arbiterOwner: DidomiClientBinding? = null

    /** The request in flight is over (or its owner is gone): whatever comes in for it later is ignored. */
    private fun invalidateLoad() {
        loadId++
        userSync.cancel()
        arbiter.end()
        finishLoad()
    }

    /** Failed initializations are tried again by the next load: the cause may have been temporary, like the network. */
    private fun retryInitializationIfFailed() {
        if (initError == null || isReady) return
        val app = application ?: return
        val params = initParams ?: return
        initError = null
        runCatching {
            didomi.initialize(app, params)
            didomi.onReady { onMain { didomiReady() } }
        }.onFailure { initError = "Unable to initialize Didomi: ${it.message}" }
    }

    private fun languageUpdateDone() {
        mainHandler.removeCallbacks(languageTimeout)
        if (languageUpdate.end()) didomiReady()
    }

    private fun didomiReady() {
        if (languageUpdate.isPending) return
        isReady = true
        initError = null
        val load = pendingLoad ?: return
        pendingLoad = null
        if (load.loadId != loadId) return
        if (load.showsPreferences) showPreferences(load) else syncUserAndLoadMessage(load)
    }

    private fun didomiError(type: ErrorType, message: String) {
        val failsInitialization = !isReady && type in INITIALIZATION_ERRORS
        if (!failsInitialization) return reportError(message, networkRelated = true)

        // Didomi will not be ready until the next load tries again: fail the pending load (which reports the error), or just report it
        initError = message
        val load = pendingLoad ?: return reportError(message, networkRelated = true)
        failLoad(load.loadId, message)
    }

    /**
     * Back on the consent UI dismisses it (reporting the action) or is swallowed, see [DidomiClientBinding.dismissMessageOnBackPress].
     * With a ComponentActivity Back goes through its OnBackPressedDispatcher, which is the only path of the system's
     * predictive back; the key listener on the view stays for what the dispatcher does not reach.
     */
    private fun View.handleBackPress() {
        isFocusableInTouchMode = true
        setOnKeyListener { _, keyCode, event ->
            inactivity?.interaction()
            if (keyCode != KeyEvent.KEYCODE_BACK) return@setOnKeyListener false
            if (event.action == KeyEvent.ACTION_DOWN) onBackPressed()
            true
        }
        dropBackHandling()
        val activity = uiActivity?.get() ?: return
        unregisterBack = registerBackHandler(activity) { onBackPressed() }
    }

    /**
     * What the client hears about the displayed [View] that Didomi does not tell: a link that no app can open
     * ([SpClient.onNoIntentActivitiesFound], needs API 26), reported to the client the view was delivered to.
     */
    private fun View.reportClientCallbacks() {
        val view = this
        reportUnopenableLinks(view) { url ->
            // Didomi's client runs on the main thread, as does everything here
            val owner = session.ownerOf(view)?.takeUnless { it.isReleased }
            if (owner != null) owner.spClient.onNoIntentActivitiesFound(url) else Log.w(TAG, "No app can open $url")
        }
    }

    private fun startInactivityWatch(view: View, owner: DidomiClientBinding) {
        inactivity?.stop()
        val watch = InactivityWatch(owner.config.messageInactivityTimeoutMillis, scheduler) {
            // Once per displayed UI: only for the view still displayed to its client
            if (session.delivered !== view) return@InactivityWatch
            session.owner?.takeUnless { it.isReleased }?.spClient?.onMessageInactivityTimeout()
        }
        inactivity = watch
        if (!watch.enabled) return
        watchInteraction(view) { watch.interaction() }
        watch.start()
    }

    // The Activity the displayed UI was asked for
    private var uiActivity: WeakReference<Activity>? = null

    private fun dropBackHandling() {
        unregisterBack?.invoke()
        unregisterBack = null
    }

    private fun onBackPressed() {
        val view = session.delivered ?: return
        val owner = session.owner ?: return
        val preferencesDisplayed = runCatching { didomi.isPreferencesVisible() }.getOrDefault(false)
        val type = backPressAction(owner.dismissMessageOnBackPress, preferencesDisplayed) ?: return
        inactivity?.interaction()
        actionReported = true
        reportUserAction(
            type = type,
            view = view,
            pubData = pubData,
            languageCode = owner.languageCode,
            isActive = !consentWasReset,
        ) { actionView, action ->
            owner.spClient.onAction(actionView, action)
        }
        dismissUi().forEach { Log.w(TAG, it) }
    }

    /** The US notices apply the user's choice without any click event: the action is inferred from the choice. */
    private fun reportInferredAction(owner: DidomiClientBinding, view: View) {
        val snapshot = consentSource.snapshot()?.takeIf { it.mixed } ?: return
        val type = inferredChoiceAction(
            choiceChanged = snapshot.choiceSignature() != choiceAtUiReady,
            actionReported = actionReported,
            purposes = snapshot.purposes.values,
        ) ?: return
        actionReported = true
        reportUserAction(
            type = type,
            view = view,
            pubData = pubData,
            languageCode = owner.languageCode,
            isActive = !consentWasReset,
        ) { actionView, action ->
            owner.spClient.onAction(actionView, action)
        }
    }

    private fun isConsentUIDisplayed(): Boolean =
        session.delivered != null || (isReady && runCatching { didomi.isNoticeVisible() || didomi.isPreferencesVisible() }.getOrDefault(false))

    /**
     * The consent that Didomi has for the user may come from another device, so [PendingLoad.authId] is synced first.
     * The load goes on whatever the outcome of the sync.
     */
    private fun syncUserAndLoadMessage(load: PendingLoad) {
        if (load.loadId != loadId) return
        val waiting = runCatching { userSync.sync(load.authId) { checkAndLoadMessage(load) } }.getOrElse {
            userSync.cancel()
            return failLoad(load.loadId, "Unable to set Didomi user: ${it.message}")
        }
        if (!waiting) checkAndLoadMessage(load)
    }

    private fun checkAndLoadMessage(load: PendingLoad) {
        if (load.loadId != loadId) return
        // What was displayed when its Activity went away comes back with the next load, if it is still needed
        val interrupted = session.takeInterrupted()
        val shouldCollect = runCatching { shouldCollectConsent() }.getOrElse {
            return failLoad(load.loadId, "Didomi SDK is not ready: ${it.message}")
        }
        if (!shouldCollect) {
            if (interrupted == UiKind.PREFERENCES) return showPreferences(load)
            // Consent already collected, no UI to show
            finishLoad()
            arbiter.end()
            // Android TV: a load that comes in while a TV flow is pending (the host resumed when Didomi's TV activity closed)
            // is not a second flow: the consent change was delivered and the settle delivers onSpFinished
            if (tvDefersAlreadyCollectedCallbacks(television, tvUiShown)) return
            val consents = getUserConsents()
            load.binding.spClient.onConsentReady(consents)
            load.binding.spClient.onSpFinished(consents)
            return
        }

        val fragmentActivity = load.fragmentActivityOrFail() ?: return
        // From here on, consent changes come from the user interacting with the UI
        isDecidingMessage = false
        requestedUi = UiKind.NOTICE
        uiActivity = WeakReference(fragmentActivity)
        // Didomi emits ConsentUIReadyEvent once the notice is created (manual UI mode)
        runCatching { didomi.setupUI(fragmentActivity) }
            .onFailure { failLoad(load.loadId, "Unable to set up Didomi consent UI: ${it.message}") }
    }

    private fun showPreferences(load: PendingLoad) {
        if (load.loadId != loadId) return
        val fragmentActivity = load.fragmentActivityOrFail() ?: return
        // Not a decision about a notice: the user is going to act on the preferences
        isDecidingMessage = false
        requestedUi = UiKind.PREFERENCES
        uiActivity = WeakReference(fragmentActivity)
        // Didomi creates the preferences in their own WebView and emits ConsentUIReadyEvent for it, like for the notice:
        // the timeout stays until then
        runCatching { didomi.showPreferences(fragmentActivity) }
            .onFailure { failLoad(load.loadId, "Unable to show Didomi preferences: ${it.message}", networkRelated = false) }
    }

    private fun PendingLoad.fragmentActivityOrFail(): FragmentActivity? =
        (activity as? FragmentActivity) ?: run {
            failLoad(loadId, "Didomi integration requires a FragmentActivity (e.g. AppCompatActivity)", networkRelated = false)
            null
        }

    private fun PendingLoad.copyForPreferences() = PendingLoad(loadId, binding, activity, showsPreferences = true)

    private fun finishLoad() {
        cancelTimeout()
        isDecidingMessage = false
    }

    private fun failLoad(failedLoadId: Int, message: String, networkRelated: Boolean = true) {
        if (failedLoadId != loadId) return
        // The load is over: anything that comes in for it later is ignored
        pendingLoad = null
        invalidateLoad()
        reportError(message, networkRelated = networkRelated)
    }

    /**
     * [networkRelated] errors are reported as `NoInternetConnectionException` when the device is offline. They are
     * transient, so they never wipe the user's consent, whatever `cleanUserDataOnError` says.
     */
    private fun reportError(message: String, cleanData: Boolean = true, networkRelated: Boolean = false) {
        val owner = client ?: run {
            Log.w(TAG, message)
            return
        }
        if (cleanData && cleansUserDataOnError(owner.cleanUserDataOnError(), networkRelated)) resetLocalData()
        owner.spClient.onError(errorFor(message, offline = networkRelated && owner.isOffline()))
    }

    private fun startTimeout(binding: DidomiClientBinding, forLoadId: Int) {
        cancelTimeout()
        val timeoutMillis = binding.messageTimeoutMillis
        if (timeoutMillis <= 0) return
        val runnable = Runnable {
            timeoutRunnable = null
            failLoad(forLoadId, "Didomi consent UI was not ready within $timeoutMillis ms")
        }
        timeoutRunnable = runnable
        mainHandler.postDelayed(runnable, timeoutMillis)
    }

    private fun cancelTimeout() {
        timeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        timeoutRunnable = null
    }

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post(block)
    }

    companion object {
        private const val CUSTOM_CONSENT_TIMEOUT_MILLIS = 5000L
        private const val LANGUAGE_UPDATE_TIMEOUT_MILLIS = 2000L

        // Didomi reports the save right after the choice: this only keeps onSpFinished from waiting for good
        private const val SAVED_CONSENT_TIMEOUT_MILLIS = 2000L

        // Android TV: the notice hides before the preferences show when the user opens them
        private const val TV_UI_SETTLE_MILLIS = 500L
        private const val TAG = "DidomiIntegration"
        private val INITIALIZATION_ERRORS = setOf(
            ErrorType.NULL_PROPERTY,
            ErrorType.CONFIG_FILE_ERROR,
            ErrorType.INVALID_API_KEY,
            ErrorType.INITIALIZATION_ERROR,
        )

        @Volatile
        private var instance: DidomiIntegration? = null

        /** The one integration of the process: Didomi is a singleton, so there is only one thing to drive it. */
        @JvmStatic
        fun obtain(): DidomiIntegration = instance ?: synchronized(this) {
            instance ?: DidomiIntegration().also { instance = it }
        }
    }
}

/**
 * Back on the Activity's OnBackPressedDispatcher while the consent UI is displayed. Activities that are not a
 * ComponentActivity have no dispatcher: the key listener of the view is all there is for them.
 * @return what removes the callback again.
 */
// Public only so that the instrumented tests of another module can reach it: not part of the SDK API
fun registerBackHandler(activity: Activity, onBack: () -> Unit): () -> Unit {
    val componentActivity = activity as? ComponentActivity ?: return {}
    val callback = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() = onBack()
    }
    componentActivity.onBackPressedDispatcher.addCallback(componentActivity, callback)
    return { callback.remove() }
}

/**
 * Didomi hands its WebView over once its UI is finished and expects `DidomiConsentWebView.cleanup()` from whoever ends
 * up owning it. Called by name: the view is a plain [View] for the event and `cleanup` is not part of every Didomi release.
 */
internal fun cleanUpView(view: View) {
    runCatching { view.javaClass.getMethod("cleanup").invoke(view) }
}
