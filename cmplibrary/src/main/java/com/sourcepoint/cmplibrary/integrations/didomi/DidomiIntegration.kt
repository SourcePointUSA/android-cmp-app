package com.sourcepoint.cmplibrary.integrations.didomi

import android.app.Activity
import android.app.Application
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import android.view.View
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.LifecycleOwner
import com.sourcepoint.cmplibrary.SpClient
import com.sourcepoint.cmplibrary.model.MessageLanguage
import com.sourcepoint.cmplibrary.model.exposed.SPConsents
import io.didomi.sdk.Didomi
import io.didomi.sdk.events.ErrorType
import org.json.JSONObject
import java.lang.ref.WeakReference

/**
 * Main orchestrator for Didomi SDK integration with Sourcepoint.
 *
 * Responsibilities:
 * - Initialize Didomi SDK with manual UI handling mode
 * - Bridge Didomi events to Sourcepoint callbacks
 * - Manage Didomi consent UI lifecycle
 * - Map consent data between SDKs
 *
 * All state is confined to the main thread. Public entry points can be called from any thread and hop to main.
 */
class DidomiIntegration(
    private val config: DidomiConfig,
    private val spClient: SpClient,
    private val messageTimeoutMillis: Long = DEFAULT_MESSAGE_TIMEOUT_MILLIS,
    messageLanguage: MessageLanguage = MessageLanguage.BROWSER_DEFAULT,
    private val isOffline: () -> Boolean = { false },
    private val dismissMessageOnBackPress: Boolean = true,
) : ResettableConsent {

    private val languageCode = resolveDidomiLanguage(config.languageCode, messageLanguage)

    private val didomi = Didomi.getInstance()
    private val consentSource = DidomiConsentSource(didomi)
    private val consentMapper = DidomiConsentMapper(consentSource)
    private val eventAdapter = DidomiEventAdapter()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val consentActions = DidomiConsentActions(
        didomi = RealDidomiGateway(didomi) { isReady },
        // Like consent changed events, not reported while a load is deciding: that load reports the result itself
        onConsentUnchanged = { reportUnchangedConsent(disposed, isDecidingMessage) { spClient.onConsentReady(getUserConsents()) } },
        onError = { reportError(it, cleanData = false) },
    )

    private val pendingCustomConsents = PendingCallbacks<SPConsents>()
    private val languageUpdate = LanguageUpdateGate()
    // A failed update keeps Didomi's language, which is no reason to block the notice for good
    private val languageTimeout = Runnable { languageUpdateDone() }

    /** Whether to wipe Didomi's data when an error is reported to the client (`SpConsentLib.cleanUserDataOnError`). */
    var cleanUserDataOnError: () -> Boolean = { false }
    private var isClearingData = false

    private var currentView: View? = null

    // Android TV: Didomi shows its own native screens, no View is handed out (see DidomiTelevision.kt)
    private var television = false
    private var tvUiShown = false
    private val tvFinishCheck = Runnable { checkTvConsentUiFinished() }

    // Of the displayed UI: whether an action was reported, and the user's choice when it was displayed
    private var actionReported = false
    private var choiceAtUiReady: String? = null

    // Sent along with every action of the user, as given to the last load that was not ignored
    private var pubData: JSONObject? = null
    private var initialized = false
    private var disposed = false
    override val isDisposed: Boolean get() = disposed
    private var isReady = false

    // Set by clearLocalData: consent events and flow completions that come in afterwards belong to the wiped consent.
    // Cleared by the next load or rejectAll, which start a new consent flow.
    private var consentWasReset = false
    private var initError: String? = null

    // Incremented by every load, so that late events (Didomi ready, timeout) of a superseded load are ignored
    private var loadId = 0
    private var pendingLoad: PendingLoad? = null
    private var isDecidingMessage = false
    private var timeoutRunnable: Runnable? = null

    private class PendingLoad(
        val loadId: Int,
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
     * Initialize Didomi SDK. Safe to call more than once, only the first call has an effect.
     * Must be called from Application.onCreate() or Activity.onCreate().
     */
    fun initialize(application: Application) = onMain {
        if (initialized || disposed) return@onMain
        initialized = true
        consentSource.attach(application)

        // Didomi is a process-wide singleton: only the latest integration may listen to its events
        DidomiLocalData.activeIntegration?.get()?.takeIf { it !== this }?.dispose()
        DidomiLocalData.activeIntegration = WeakReference(this)
        DidomiLocalData.rememberContext(application)

        television = isTelevision(application)
        val params = didomiInitializeParameters(config, languageCode, television)

        // Listener first, so that no event emitted during initialization is missed
        didomi.addEventListener(eventAdapter)

        // Initializing again would reset an already ready Didomi (e.g. when the Activity is recreated)
        if (!didomi.isReady) {
            didomi.initialize(application, params)
        } else {
            // Initialization parameters do not apply to a Didomi that is already ready
            languageCode?.let { code ->
                if (languageUpdate.begin { didomi.updateSelectedLanguage(code) }) {
                    mainHandler.postDelayed(languageTimeout, LANGUAGE_UPDATE_TIMEOUT_MILLIS)
                }
            }
        }

        // Called right away when Didomi is already ready
        didomi.onReady { onMain { didomiReady() } }
    }

    /**
     * Dispose this integration when [activity] is destroyed, so that host apps don't have to.
     * Activities that are not lifecycle owners (i.e. not a ComponentActivity) are not supported by Didomi's UI anyway.
     */
    fun disposeWith(activity: Activity) = onMain {
        (activity as? LifecycleOwner)?.lifecycle?.doOnDestroy { dispose() }
    }

    /**
     * Load consent message if needed.
     * Should be called from Activity.onResume().
     */
    fun loadMessage(activity: Activity, authId: String? = null, pubData: JSONObject? = null) = onMain {
        if (disposed) return@onMain
        // Typically called from onResume: don't restart the load (and its timeout) while the UI is on screen
        if (isConsentUIDisplayed()) return@onMain
        this.pubData = pubData?.let { JSONObject(it.toString()) }
        val load = startLoad(activity, authId)
        initError?.let { return@onMain failLoad(load.loadId, it) }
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
    fun showPrivacyManager(activity: Activity) = onMain {
        if (disposed) return@onMain
        val load = startLoad(activity)
        initError?.let { return@onMain failLoad(load.loadId, it) }
        if (isReady) {
            showPreferences(load)
        } else {
            pendingLoad = load.copyForPreferences()
        }
    }

    /**
     * Dismiss whichever Didomi consent UI is currently displayed.
     */
    fun dismissMessage() = onMain {
        if (disposed || !isReady) return@onMain
        dismissUi().forEach { reportError(it) }
    }

    /** @return a message for each Didomi call that failed, nothing is reported here. */
    private fun dismissUi(): List<String> {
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
    fun rejectAll() = onMain {
        startRejectAll(disposed, clearReset = { consentWasReset = false }, rejectAll = consentActions::rejectAll)
    }

    /**
     * Grants consent to Sourcepoint vendor and purpose ids on top of the current consent. [success] is called once, on the
     * main thread, with the resulting consent: after Didomi saved it, or right away when nothing changed. That change is
     * reported only through [success], [SpClient.onConsentReady] is not called for it. Unknown ids are skipped and
     * reported in one [SpClient.onError] while the known ones are applied and [success] is called; when none is known,
     * or when Didomi is not ready, [SpClient.onError] is called, nothing is changed and [success] is not called.
     */
    fun customConsentGDPR(
        vendors: List<String>,
        categories: List<String>,
        legIntCategories: List<String>,
        success: (SPConsents?) -> Unit
    ) = updateCustomConsent(true, vendors, categories, legIntCategories, success)

    /** Same as [customConsentGDPR], to revoke consent. */
    fun deleteCustomConsentTo(
        vendors: List<String>,
        categories: List<String>,
        legIntCategories: List<String>,
        success: (SPConsents?) -> Unit
    ) = updateCustomConsent(false, vendors, categories, legIntCategories, success)

    private fun updateCustomConsent(
        grant: Boolean,
        vendors: List<String>,
        categories: List<String>,
        legIntCategories: List<String>,
        success: (SPConsents?) -> Unit,
    ) = onMain {
        if (disposed) return@onMain
        consentWasReset = false
        val changed = consentActions.updateCustomConsent(grant, vendors, categories, legIntCategories) ?: return@onMain
        if (!changed) return@onMain success(getUserConsents())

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
    fun clearLocalData() = onMain { resetLocalData() }

    /** Must run on the main thread. False when nothing was reset (disposed, already resetting or Didomi refused). */
    override fun resetLocalData(): Boolean {
        if (disposed || isClearingData) return false
        isClearingData = true
        try {
            if (isReady) {
                // The dismissal's UI finished event must not complete the flow with the consent that is about to be wiped
                consentWasReset = true
                dismissUi().forEach { Log.w(TAG, it) }
                currentView = null
            }
            consentWasReset = true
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

    /**
     * Check if consent should be collected.
     */
    fun shouldCollectConsent(): Boolean {
        return consentSource.shouldCollect()
    }

    /**
     * Clean up resources. The integration can't be used afterwards.
     */
    fun dispose() = onMain {
        if (disposed) return@onMain
        disposed = true
        DidomiLocalData.release(this)
        cancelTimeout()
        mainHandler.removeCallbacks(languageTimeout)
        loadId++
        pendingLoad = null
        isDecidingMessage = false
        currentView = null
        pubData = null
        mainHandler.removeCallbacks(tvFinishCheck)
        eventAdapter.onNativeUiShown = null
        eventAdapter.onNativeUiHidden = null
        eventAdapter.onAction = null
        eventAdapter.onConsentUIReady = null
        eventAdapter.onConsentUIFinished = null
        eventAdapter.onConsentChanged = null
        eventAdapter.onError = null
        eventAdapter.onLanguageUpdateDone = null
        userSync.cancel()
        pendingCustomConsents.drain()
        runCatching { didomi.removeEventListener(eventAdapter) }
    }

    private fun setupEventCallbacks() {
        eventAdapter.onConsentUIReady = { view ->
            onMain {
                if (!disposed) {
                    cancelTimeout()
                    currentView = view
                    actionReported = false
                    choiceAtUiReady = consentSource.snapshot()?.choiceSignature()
                    view.handleBackPress()
                    spClient.onUIReady(view)
                    view.post { view.requestFocus() }
                }
            }
        }

        eventAdapter.onConsentUIFinished = { view ->
            onMain {
                if (!disposed) {
                    reportInferredAction(view)
                    spClient.onUIFinished(view)
                    if (currentView === view) currentView = null
                    if (!consentWasReset) spClient.onSpFinished(getUserConsents())
                }
            }
        }

        eventAdapter.onNativeUiShown = {
            onMain {
                if (!disposed && television) {
                    mainHandler.removeCallbacks(tvFinishCheck)
                    tvUiShown = true
                    cancelTimeout()
                }
            }
        }

        // The notice hides before the preferences show when the user opens them: wait for things to settle
        eventAdapter.onNativeUiHidden = {
            onMain {
                if (!disposed && television && tvUiShown) {
                    mainHandler.removeCallbacks(tvFinishCheck)
                    mainHandler.postDelayed(tvFinishCheck, TV_UI_SETTLE_MILLIS)
                }
            }
        }

        eventAdapter.onAction = { type ->
            onMain {
                if (currentView != null) actionReported = true
                reportUserAction(
                    type = type,
                    view = currentView,
                    pubData = pubData,
                    languageCode = languageCode,
                    isActive = !disposed && !consentWasReset,
                ) { view, action ->
                    // What the client returns is not used: Didomi has already applied the user's choice
                    spClient.onAction(view, action)
                }
            }
        }

        eventAdapter.onConsentChanged = {
            // Changes that happen while deciding the message (e.g. sync or migration) are not user actions
            onMain {
                if (!disposed && isReady && !consentWasReset) {
                    routeConsentChange(isDecidingMessage, currentView != null, pendingCustomConsents, getUserConsents()) {
                        spClient.onConsentReady(it)
                    }
                }
            }
        }

        eventAdapter.onLanguageUpdateDone = { onMain { if (!disposed) languageUpdateDone() } }

        eventAdapter.onError = { type, message -> onMain { if (!disposed) didomiError(type, message) } }
    }

    /** Android TV: the counterpart of Didomi's UI finished event, which a native UI does not emit. */
    private fun checkTvConsentUiFinished() {
        if (disposed || !television) return
        val noticeVisible = runCatching { didomi.isNoticeVisible() }.getOrDefault(false)
        val preferencesVisible = runCatching { didomi.isPreferencesVisible() }.getOrDefault(false)
        if (!tvConsentUiFinished(tvUiShown, noticeVisible, preferencesVisible)) return
        tvUiShown = false
        if (!consentWasReset) spClient.onSpFinished(getUserConsents())
    }

    private fun startLoad(activity: Activity, authId: String? = null): PendingLoad {
        consentWasReset = false
        loadId++
        isDecidingMessage = true
        pendingLoad = null
        startTimeout(loadId)
        return PendingLoad(loadId, activity, authId = authId)
    }

    private fun languageUpdateDone() {
        mainHandler.removeCallbacks(languageTimeout)
        if (languageUpdate.end()) didomiReady()
    }

    private fun didomiReady() {
        if (disposed || languageUpdate.isPending) return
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

        // Didomi will never be ready: fail the pending load (which reports the error), or just report it
        initError = message
        val load = pendingLoad ?: return reportError(message, networkRelated = true)
        failLoad(load.loadId, message)
    }

    /** Back on the consent UI dismisses it (reporting the action) or is swallowed, see [dismissMessageOnBackPress]. */
    private fun View.handleBackPress() {
        isFocusableInTouchMode = true
        setOnKeyListener { _, keyCode, event ->
            if (keyCode != KeyEvent.KEYCODE_BACK) return@setOnKeyListener false
            if (event.action == KeyEvent.ACTION_DOWN) onBackPressed()
            true
        }
    }

    private fun onBackPressed() {
        val preferencesDisplayed = runCatching { didomi.isPreferencesVisible() }.getOrDefault(false)
        val type = backPressAction(dismissMessageOnBackPress, preferencesDisplayed) ?: return
        actionReported = true
        reportUserAction(
            type = type,
            view = currentView,
            pubData = pubData,
            languageCode = languageCode,
            isActive = !disposed && !consentWasReset,
        ) { view, action ->
            spClient.onAction(view, action)
        }
        dismissUi().forEach { Log.w(TAG, it) }
    }

    /** The US notices apply the user's choice without any click event: the action is inferred from the choice. */
    private fun reportInferredAction(view: View) {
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
            languageCode = languageCode,
            isActive = !disposed && !consentWasReset,
        ) { actionView, action ->
            spClient.onAction(actionView, action)
        }
    }

    private fun isConsentUIDisplayed(): Boolean =
        currentView != null || (isReady && runCatching { didomi.isNoticeVisible() || didomi.isPreferencesVisible() }.getOrDefault(false))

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
        val shouldCollect = runCatching { shouldCollectConsent() }.getOrElse {
            return failLoad(load.loadId, "Didomi SDK is not ready: ${it.message}")
        }
        if (!shouldCollect) {
            // Consent already collected, no UI to show
            finishLoad()
            // Android TV: a load that comes in while a TV flow is pending (the host resumed when Didomi's TV activity closed)
            // is not a second flow: the consent change was delivered and the settle delivers onSpFinished
            if (tvDefersAlreadyCollectedCallbacks(television, tvUiShown)) return
            val consents = getUserConsents()
            spClient.onConsentReady(consents)
            spClient.onSpFinished(consents)
            return
        }

        val fragmentActivity = load.fragmentActivityOrFail() ?: return
        // From here on, consent changes come from the user interacting with the UI
        isDecidingMessage = false
        // Didomi emits ConsentUIReadyEvent once the notice is created (manual UI mode)
        runCatching { didomi.setupUI(fragmentActivity) }
            .onFailure { failLoad(load.loadId, "Unable to set up Didomi consent UI: ${it.message}") }
    }

    private fun showPreferences(load: PendingLoad) {
        if (load.loadId != loadId) return
        val fragmentActivity = load.fragmentActivityOrFail() ?: return
        // Preferences are created synchronously and do not emit ConsentUIReadyEvent, so there is nothing to wait for
        finishLoad()
        runCatching { didomi.showPreferences(fragmentActivity) }
            .onFailure { reportError("Unable to show Didomi preferences: ${it.message}") }
    }

    private fun PendingLoad.fragmentActivityOrFail(): FragmentActivity? =
        (activity as? FragmentActivity) ?: run {
            failLoad(loadId, "Didomi integration requires a FragmentActivity (e.g. AppCompatActivity)", networkRelated = false)
            null
        }

    private fun PendingLoad.copyForPreferences() = PendingLoad(loadId, activity, showsPreferences = true)

    private fun finishLoad() {
        cancelTimeout()
        isDecidingMessage = false
    }

    private fun failLoad(failedLoadId: Int, message: String, networkRelated: Boolean = true) {
        if (failedLoadId != loadId) return
        // The load is over: anything that comes in for it later is ignored
        loadId++
        pendingLoad = null
        userSync.cancel()
        finishLoad()
        reportError(message, networkRelated = networkRelated)
    }

    /** [networkRelated] errors are reported as `NoInternetConnectionException` when the device is offline. */
    private fun reportError(message: String, cleanData: Boolean = true, networkRelated: Boolean = false) {
        if (cleanData && cleanUserDataOnError()) clearLocalData()
        spClient.onError(errorFor(message, offline = networkRelated && isOffline()))
    }

    private fun startTimeout(forLoadId: Int) {
        cancelTimeout()
        if (messageTimeoutMillis <= 0) return
        val runnable = Runnable {
            timeoutRunnable = null
            failLoad(forLoadId, "Didomi consent UI was not ready within $messageTimeoutMillis ms")
        }
        timeoutRunnable = runnable
        mainHandler.postDelayed(runnable, messageTimeoutMillis)
    }

    private fun cancelTimeout() {
        timeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        timeoutRunnable = null
    }

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post(block)
    }

    private companion object {
        const val DEFAULT_MESSAGE_TIMEOUT_MILLIS = 5000L
        const val CUSTOM_CONSENT_TIMEOUT_MILLIS = 5000L
        const val LANGUAGE_UPDATE_TIMEOUT_MILLIS = 2000L
        const val TV_UI_SETTLE_MILLIS = 500L
        const val TAG = "DidomiIntegration"
        val INITIALIZATION_ERRORS = setOf(
            ErrorType.NULL_PROPERTY,
            ErrorType.CONFIG_FILE_ERROR,
            ErrorType.INVALID_API_KEY,
            ErrorType.INITIALIZATION_ERROR,
        )
    }
}
