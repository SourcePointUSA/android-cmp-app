package com.sourcepoint.cmplibrary.integrations.didomi

import android.app.Activity
import android.app.Application
import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.view.View
import androidx.fragment.app.FragmentActivity
import com.sourcepoint.cmplibrary.SpClient
import com.sourcepoint.cmplibrary.exception.NoInternetConnectionException
import com.sourcepoint.cmplibrary.exception.RenderingAppException
import com.sourcepoint.cmplibrary.model.ConsentAction
import com.sourcepoint.cmplibrary.model.MessageLanguage
import com.sourcepoint.cmplibrary.model.exposed.ActionType
import com.sourcepoint.cmplibrary.model.exposed.SPConsents
import io.didomi.sdk.Didomi
import io.didomi.sdk.DidomiInitializeParameters
import io.didomi.sdk.DidomiUserParameters
import io.didomi.sdk.Purpose
import io.didomi.sdk.Regulation
import io.didomi.sdk.Vendor
import io.didomi.sdk.consent.CurrentUserStatusTransaction
import io.didomi.sdk.events.ConsentChangedEvent
import io.didomi.sdk.events.ConsentUIFinishedEvent
import io.didomi.sdk.events.ConsentUIReadyEvent
import io.didomi.sdk.events.ErrorEvent
import io.didomi.sdk.events.ErrorType
import io.didomi.sdk.events.HideNoticeEvent
import io.didomi.sdk.events.LanguageUpdatedEvent
import io.didomi.sdk.events.NoticeClickAgreeEvent
import io.didomi.sdk.events.NoticeClickMoreInfoEvent
import io.didomi.sdk.events.PreferencesClickSaveChoicesEvent
import io.didomi.sdk.events.ShowNoticeEvent
import io.didomi.sdk.events.event.DidomiUIEvent
import io.didomi.sdk.functionalinterfaces.DidomiCallable
import io.didomi.sdk.models.CurrentUserStatus
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.Answers
import org.mockito.Mockito
import org.mockito.Mockito.`when`
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.times
import org.mockito.Mockito.verify

/**
 * Tests [DidomiIntegration] on the JVM without Robolectric: the final `Didomi` singleton is a Mockito inline mock
 * installed as `Didomi.currentInstance`, and the android.jar stubs return defaults (`unitTests.isReturnDefaultValues`).
 * With those stubs `Looper.myLooper()` and `Looper.getMainLooper()` are both null, so the integration's `onMain` runs
 * everything inline, and `Handler.postDelayed` does nothing (timeouts never fire here).
 */
class DidomiIntegrationTest {

    private lateinit var didomi: Didomi
    private lateinit var app: Application
    private val client = RecordingClient()
    private var offline = false
    private var integration: TestLib? = null

    private class RecordingClient : SpClient {
        val events = mutableListOf<String>()
        val errors = mutableListOf<Throwable>()
        val consents = mutableListOf<SPConsents>()
        val finished = mutableListOf<SPConsents>()
        val actions = mutableListOf<Pair<View, ConsentAction>>()
        val readyViews = mutableListOf<View>()
        val finishedViews = mutableListOf<View>()

        override fun onUIReady(view: View) {
            events += "uiReady"; readyViews += view
        }
        override fun onAction(view: View, consentAction: ConsentAction): ConsentAction {
            events += "action:${consentAction.actionType}"; actions += view to consentAction
            return consentAction
        }
        override fun onUIFinished(view: View) {
            events += "uiFinished"; finishedViews += view
        }
        override fun onConsentReady(consent: SPConsents) {
            events += "consentReady"; consents += consent
        }
        override fun onError(error: Throwable) {
            events += "error"; errors += error
        }
        override fun onSpFinished(sPConsents: SPConsents) {
            events += "spFinished"; finished += sPConsents
        }
        override fun onNoIntentActivitiesFound(url: String) = Unit
    }

    /**
     * What one `SpConsentLib` is to the process-wide integration: a binding and the calls made with it, under the names
     * the tests use.
     */
    private class TestLib(val binding: DidomiClientBinding) {
        val integration: DidomiIntegration = DidomiIntegration.obtain()

        var cleanUserDataOnError: () -> Boolean
            get() = binding.cleanUserDataOnError
            set(value) { binding.cleanUserDataOnError = value }

        fun initialize(app: Application) = integration.attach(binding, app)
        fun dispose() = integration.release(binding)
        fun loadMessage(activity: Activity, authId: String? = null, pubData: JSONObject? = null) =
            integration.loadMessage(binding, activity, authId, pubData)
        fun showPrivacyManager(activity: Activity) = integration.showPrivacyManager(binding, activity)
        fun dismissMessage() = integration.dismissMessage(binding)
        fun rejectAll() = integration.rejectAll(binding)
        fun clearLocalData() = integration.clearLocalData(binding)
        fun resetLocalData() = integration.resetLocalData()
        fun getUserConsents() = integration.getUserConsents()
        fun shouldCollectConsent() = integration.shouldCollectConsent()
        fun customConsentGDPR(v: List<String>, c: List<String>, l: List<String>, success: (SPConsents?) -> Unit) =
            integration.customConsentGDPR(binding, v, c, l, success)
        fun deleteCustomConsentTo(v: List<String>, c: List<String>, l: List<String>, success: (SPConsents?) -> Unit) =
            integration.deleteCustomConsentTo(binding, v, c, l, success)
    }

    // The integration is a process-wide singleton that captures Didomi's instance: every test starts with a fresh one
    private fun forgetIntegration() {
        DidomiIntegration::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
    }

    @Before
    fun setUp() {
        forgetIntegration()
        didomi = mock(Didomi::class.java)
        app = mock(Application::class.java)
        setDidomiInstance(didomi)
    }

    @After
    fun tearDown() {
        integration?.dispose()
        DidomiLocalData.activeIntegration = null
        Didomi.clearInstance()
        forgetIntegration()
    }

    // region helpers

    private fun setDidomiInstance(instance: Didomi) {
        Didomi::class.java.getDeclaredField("currentInstance").apply { isAccessible = true }.set(null, instance)
    }

    private fun create(
        config: DidomiConfig = DidomiConfig(apiKey = "key"),
        messageLanguage: MessageLanguage = MessageLanguage.BROWSER_DEFAULT,
        dismissOnBack: Boolean = true,
    ): TestLib = TestLib(
        DidomiClientBinding(
            config = config,
            spClient = client,
            messageLanguage = messageLanguage,
            isOffline = { offline },
            dismissMessageOnBackPress = dismissOnBack,
        )
    ).also { integration = it }

    private fun invocations(name: String) = Mockito.mockingDetails(didomi).invocations.filter { it.method.name == name }

    private fun adapter(): DidomiEventAdapter = invocations("addEventListener").map { it.arguments[0] }.filterIsInstance<DidomiEventAdapter>().last()

    private fun fireDidomiReady() {
        (invocations("onReady").last().arguments[0] as DidomiCallable).call()
    }

    // The public constructor is the deprecated one: it is the only one that takes the regulation
    @Suppress("DEPRECATION")
    private fun status(
        regulation: Regulation = Regulation.GDPR,
        purposes: Map<String, Boolean> = emptyMap(),
        updated: String = "u1",
    ) = CurrentUserStatus(
        purposes = purposes.mapValues { CurrentUserStatus.PurposeStatus(it.key, it.value) },
        vendors = emptyMap(),
        userId = "user-1",
        created = "c",
        updated = updated,
        regulationString = regulation.value,
    )

    private fun readyDidomi(shouldCollect: Boolean, status: CurrentUserStatus = status()) {
        `when`(didomi.isReady).thenReturn(true)
        `when`(didomi.shouldUserStatusBeCollected()).thenReturn(shouldCollect)
        `when`(didomi.currentUserStatus).thenReturn(status)
    }

    /** An initialized integration on a ready Didomi. */
    private fun readyIntegration(shouldCollect: Boolean, status: CurrentUserStatus = status(), cfg: DidomiConfig = DidomiConfig("key")): TestLib {
        readyDidomi(shouldCollect, status)
        return create(cfg).also {
            it.initialize(app)
            fireDidomiReady()
        }
    }

    /** Mockito's `any()` returns null, which Kotlin refuses for non-null parameters. */
    private fun <T> anyNonNull(): T {
        Mockito.any<T>()
        @Suppress("UNCHECKED_CAST")
        return null as T
    }

    private fun fragmentActivity(): FragmentActivity = mock(FragmentActivity::class.java).also {
        // Back handling registers on the Activity's dispatcher, which a mock does not have
        `when`(it.onBackPressedDispatcher).thenReturn(mock(androidx.activity.OnBackPressedDispatcher::class.java))
    }

    private fun uiEvent(view: View) = DidomiUIEvent(mock(FragmentActivity::class.java), view)

    private fun showNotice(view: View = mock(View::class.java)): View {
        adapter().consentUIReady(ConsentUIReadyEvent(uiEvent(view)))
        return view
    }

    // endregion

    // region initialize

    @Test
    fun `initialize hands the config to Didomi in manual UI mode`() {
        val config = DidomiConfig(
            apiKey = "api",
            noticeId = "notice",
            languageCode = "fr",
            localConfigurationPath = "cfg.json",
            remoteConfigurationUrl = "https://example.com/cfg.json",
            disableDidomiRemoteConfig = true,
        )
        create(config).initialize(app)

        val params = invocations("initialize").single().arguments[1] as DidomiInitializeParameters
        assertEquals(
            DidomiInitializeParameters(
                apiKey = "api",
                noticeId = "notice",
                languageCode = "fr",
                localConfigurationPath = "cfg.json",
                remoteConfigurationUrl = "https://example.com/cfg.json",
                disableDidomiRemoteConfig = true,
                androidTvEnabled = true,
                handleConsentUIAutomatically = false,
            ),
            params,
        )
        assertSame(app, invocations("initialize").single().arguments[0])
    }

    @Test
    fun `initialize listens before initializing Didomi`() {
        create().initialize(app)
        val names = Mockito.mockingDetails(didomi).invocations.map { it.method.name }
        assertTrue(names.indexOf("addEventListener") in 0 until names.indexOf("initialize"))
    }

    @Test
    fun `the message language is the fallback of the config language`() {
        create(messageLanguage = MessageLanguage.FRENCH).initialize(app)
        assertEquals("fr", (invocations("initialize").single().arguments[1] as DidomiInitializeParameters).languageCode)
    }

    @Test
    fun `the config language wins over the message language`() {
        create(DidomiConfig("key", languageCode = "de"), MessageLanguage.FRENCH).initialize(app)
        assertEquals("de", (invocations("initialize").single().arguments[1] as DidomiInitializeParameters).languageCode)
    }

    @Test
    fun `initialize only has an effect the first time`() {
        val integration = create()
        integration.initialize(app)
        integration.initialize(app)
        assertEquals(1, invocations("initialize").size)
        assertEquals(1, invocations("onReady").size)
    }

    @Test
    fun `an already ready Didomi is not initialized again`() {
        `when`(didomi.isReady).thenReturn(true)
        create().initialize(app)
        assertTrue(invocations("initialize").isEmpty())
    }

    @Test
    fun `an already ready Didomi gets the language updated and loads after it was`() {
        `when`(didomi.isReady).thenReturn(true)
        `when`(didomi.shouldUserStatusBeCollected()).thenReturn(false)
        `when`(didomi.currentUserStatus).thenReturn(status())
        val integration = create(DidomiConfig("key", languageCode = "es"))
        integration.initialize(app)
        verify(didomi).updateSelectedLanguage("es")

        // Didomi is ready right away but the integration waits for the language update
        fireDidomiReady()
        integration.loadMessage(fragmentActivity())
        assertTrue(client.events.isEmpty())

        adapter().languageUpdated(LanguageUpdatedEvent("es"))
        assertEquals(listOf("consentReady", "spFinished"), client.events)
    }

    @Test
    fun `no language update without a language for an already ready Didomi`() {
        `when`(didomi.isReady).thenReturn(true)
        create().initialize(app)
        assertTrue(invocations("updateSelectedLanguage").isEmpty())
    }

    @Test
    fun `initialize does nothing once disposed`() {
        val integration = create()
        integration.dispose()
        integration.initialize(app)
        assertTrue(invocations("initialize").isEmpty())
    }

    @Test
    fun `the latest initialized integration becomes the active one`() {
        val integration = create()
        integration.initialize(app)
        assertSame(integration.integration, DidomiLocalData.activeIntegration?.get())
    }

    // endregion

    // region loadMessage

    @Test
    fun `loadMessage waits for Didomi to be ready`() {
        val integration = create()
        integration.initialize(app)
        `when`(didomi.shouldUserStatusBeCollected()).thenReturn(false)
        `when`(didomi.currentUserStatus).thenReturn(status())

        integration.loadMessage(fragmentActivity())
        assertTrue(client.events.isEmpty())

        `when`(didomi.isReady).thenReturn(true)
        fireDidomiReady()
        assertEquals(listOf("consentReady", "spFinished"), client.events)
    }

    @Test
    fun `consent already collected reports it without showing a UI`() {
        val integration = readyIntegration(shouldCollect = false)
        integration.loadMessage(fragmentActivity())

        assertEquals(listOf("consentReady", "spFinished"), client.events)
        assertNotNull(client.consents.single().gdpr)
        assertEquals(client.consents.single().gdpr?.consent?.applies, client.finished.single().gdpr?.consent?.applies)
        assertTrue(invocations("setupUI").isEmpty())
    }

    @Test
    fun `consent to collect sets up Didomi's UI with the activity`() {
        val integration = readyIntegration(shouldCollect = true)
        val activity = fragmentActivity()
        integration.loadMessage(activity)

        verify(didomi).setupUI(activity)
        // Nothing is reported until Didomi's UI is ready
        assertTrue(client.events.isEmpty())
    }

    @Test
    fun `a plain Activity is reported as an error`() {
        val integration = readyIntegration(shouldCollect = true)
        integration.loadMessage(mock(Activity::class.java))

        val error = client.errors.single()
        assertTrue(error is RenderingAppException)
        assertTrue(error.message!!.contains("FragmentActivity"))
        assertTrue(invocations("setupUI").isEmpty())
    }

    @Test
    fun `a plain Activity error is not turned into an offline error`() {
        offline = true
        val integration = readyIntegration(shouldCollect = true)
        integration.loadMessage(mock(Activity::class.java))
        assertTrue(client.errors.single() is RenderingAppException)
    }

    @Test
    fun `a failing setupUI is reported`() {
        val integration = readyIntegration(shouldCollect = true)
        val activity = fragmentActivity()
        Mockito.doThrow(IllegalStateException("boom")).`when`(didomi).setupUI(activity)
        integration.loadMessage(activity)

        val error = client.errors.single()
        assertTrue(error is RenderingAppException)
        assertTrue(error.message!!.contains("Unable to set up Didomi consent UI: boom"))
    }

    @Test
    fun `a failing offline setupUI is reported as no internet`() {
        offline = true
        val integration = readyIntegration(shouldCollect = true)
        val activity = fragmentActivity()
        Mockito.doThrow(IllegalStateException("boom")).`when`(didomi).setupUI(activity)
        integration.loadMessage(activity)
        assertTrue(client.errors.single() is NoInternetConnectionException)
    }

    @Test
    fun `a Didomi that throws while checking is reported as not ready`() {
        val integration = readyIntegration(shouldCollect = true)
        `when`(didomi.shouldUserStatusBeCollected()).thenThrow(IllegalStateException("not ready"))
        integration.loadMessage(fragmentActivity())
        assertTrue(client.errors.single().message!!.contains("Didomi SDK is not ready: not ready"))
    }

    @Test
    fun `loadMessage is ignored once disposed, with an error to its client`() {
        val integration = readyIntegration(shouldCollect = false)
        integration.dispose()
        integration.loadMessage(fragmentActivity())
        assertEquals(listOf("error"), client.events)
        assertTrue(client.errors.single().message!!.contains("disposed"))
    }

    @Test
    fun `loadMessage is not restarted while the UI is displayed`() {
        val integration = readyIntegration(shouldCollect = true)
        val activity = fragmentActivity()
        integration.loadMessage(activity)
        showNotice()
        integration.loadMessage(activity)
        verify(didomi, times(1)).setupUI(activity)
    }

    @Test
    fun `loadMessage with an authId syncs the user before deciding`() {
        val integration = readyIntegration(shouldCollect = false)
        integration.loadMessage(fragmentActivity(), authId = "user")

        // Waiting for Didomi's sync outcome
        assertEquals(1, invocations("setUser").size)
        assertTrue(client.events.isEmpty())
    }

    @Test
    fun `a failing setUser is reported and the load is over`() {
        val integration = readyIntegration(shouldCollect = false)
        Mockito.doThrow(IllegalStateException("nope")).`when`(didomi).setUser(anyNonNull<DidomiUserParameters>())
        integration.loadMessage(fragmentActivity(), authId = "user")
        assertTrue(client.errors.single().message!!.contains("Unable to set Didomi user: nope"))
    }

    // endregion

    // region showPrivacyManager

    @Test
    fun `showPrivacyManager shows the preferences when ready`() {
        val integration = readyIntegration(shouldCollect = false)
        val activity = fragmentActivity()
        integration.showPrivacyManager(activity)
        verify(didomi).showPreferences(activity)
        assertTrue(client.events.isEmpty())
    }

    @Test
    fun `showPrivacyManager waits for Didomi to be ready`() {
        val integration = create()
        integration.initialize(app)
        val activity = fragmentActivity()
        integration.showPrivacyManager(activity)
        assertTrue(invocations("showPreferences").isEmpty())

        `when`(didomi.isReady).thenReturn(true)
        fireDidomiReady()
        verify(didomi).showPreferences(activity)
    }

    @Test
    fun `showPrivacyManager needs a FragmentActivity`() {
        val integration = readyIntegration(shouldCollect = false)
        integration.showPrivacyManager(mock(Activity::class.java))
        assertTrue(client.errors.single() is RenderingAppException)
    }

    @Test
    fun `a failing showPreferences is reported`() {
        val integration = readyIntegration(shouldCollect = false)
        val activity = fragmentActivity()
        Mockito.doThrow(IllegalStateException("x")).`when`(didomi).showPreferences(activity)
        integration.showPrivacyManager(activity)
        assertTrue(client.errors.single().message!!.contains("Unable to show Didomi preferences: x"))
    }

    // endregion

    // region UI events

    @Test
    fun `Didomi's UI ready is handed to the client`() {
        readyIntegration(shouldCollect = true)
        val view = showNotice()
        assertEquals(listOf("uiReady"), client.events)
        assertSame(view, client.readyViews.single())
    }

    @Test
    fun `a UI ready event without a view is ignored`() {
        readyIntegration(shouldCollect = true)
        adapter().consentUIReady(ConsentUIReadyEvent(DidomiUIEvent(mock(FragmentActivity::class.java), null)))
        assertTrue(client.events.isEmpty())
    }

    @Test
    fun `UI finished reports the view and the consent`() {
        readyIntegration(shouldCollect = false)
        val view = showNotice()
        adapter().consentUIFinished(ConsentUIFinishedEvent(uiEvent(view)))

        assertEquals(listOf("uiReady", "uiFinished", "spFinished"), client.events)
        assertSame(view, client.finishedViews.single())
    }

    @Test
    fun `UI events are ignored once disposed`() {
        val integration = readyIntegration(shouldCollect = true)
        val events = adapter()
        integration.dispose()
        events.consentUIReady(ConsentUIReadyEvent(uiEvent(mock(View::class.java))))
        events.consentUIFinished(ConsentUIFinishedEvent(uiEvent(mock(View::class.java))))
        assertTrue(client.events.isEmpty())
    }

    @Test
    fun `no flow completion after the local data was cleared`() {
        val integration = readyIntegration(shouldCollect = false)
        val view = showNotice()
        integration.clearLocalData()
        adapter().consentUIFinished(ConsentUIFinishedEvent(uiEvent(view)))

        assertEquals(listOf("uiReady", "uiFinished"), client.events)
    }

    // endregion

    // region actions

    @Test
    fun `a click while the UI is displayed is reported as an action`() {
        readyIntegration(shouldCollect = true)
        val view = showNotice()
        adapter().noticeClickAgree(NoticeClickAgreeEvent())

        val (actionView, action) = client.actions.single()
        assertSame(view, actionView)
        assertEquals(ActionType.ACCEPT_ALL, action.actionType)
        assertEquals("", action.messageId)
    }

    @Test
    fun `clicks map to Sourcepoint action types`() {
        readyIntegration(shouldCollect = true)
        showNotice()
        adapter().noticeClickMoreInfo(NoticeClickMoreInfoEvent())
        adapter().preferencesClickSaveChoices(PreferencesClickSaveChoicesEvent())
        assertEquals(listOf(ActionType.SHOW_OPTIONS, ActionType.SAVE_AND_EXIT), client.actions.map { it.second.actionType })
    }

    @Test
    fun `a click without a displayed UI is not reported`() {
        readyIntegration(shouldCollect = true)
        adapter().noticeClickAgree(NoticeClickAgreeEvent())
        assertTrue(client.actions.isEmpty())
    }

    @Test
    fun `an action carries the pubData of the load and the language`() {
        val integration = readyIntegration(shouldCollect = true, cfg = DidomiConfig("key", languageCode = "it"))
        val pubData = JSONObject().put("k", "v")
        integration.loadMessage(fragmentActivity(), pubData = pubData)
        showNotice()
        // The client changing its object afterwards does not change what was given to the load
        pubData.put("k", "changed")
        adapter().noticeClickAgree(NoticeClickAgreeEvent())

        val action = client.actions.single().second
        assertEquals("v", action.pubData.getString("k"))
        assertEquals("it", action.consentLanguage)
    }

    @Test
    fun `an action is not reported once the data was cleared`() {
        val integration = readyIntegration(shouldCollect = true)
        showNotice()
        integration.clearLocalData()
        adapter().noticeClickAgree(NoticeClickAgreeEvent())
        assertTrue(client.actions.isEmpty())
    }

    @Test
    fun `a US choice without a click is inferred as an action when the UI finishes`() {
        // US notices apply the choice without any click event
        readyIntegration(shouldCollect = false, status = status(Regulation.CPRA, mapOf("p1" to false), updated = "u1"))
        val view = showNotice()
        `when`(didomi.currentUserStatus).thenReturn(status(Regulation.CPRA, mapOf("p1" to true), updated = "u2"))
        adapter().consentUIFinished(ConsentUIFinishedEvent(uiEvent(view)))

        // The choice changed: onSpFinished waits for Didomi to report that it saved it
        assertEquals(listOf("uiReady", "action:ACCEPT_ALL", "uiFinished"), client.events)
        adapter().consentChanged(ConsentChangedEvent())
        assertTrue("spFinished" in client.events)
    }

    @Test
    fun `an unchanged US choice is not inferred as an action`() {
        readyIntegration(shouldCollect = false, status = status(Regulation.CPRA, mapOf("p1" to true)))
        val view = showNotice()
        adapter().consentUIFinished(ConsentUIFinishedEvent(uiEvent(view)))
        assertTrue(client.actions.isEmpty())
    }

    @Test
    fun `a US choice is not inferred when a click was already reported`() {
        readyIntegration(shouldCollect = false, status = status(Regulation.CPRA, mapOf("p1" to false)))
        val view = showNotice()
        adapter().noticeClickMoreInfo(NoticeClickMoreInfoEvent())
        `when`(didomi.currentUserStatus).thenReturn(status(Regulation.CPRA, mapOf("p1" to true), updated = "u2"))
        adapter().consentUIFinished(ConsentUIFinishedEvent(uiEvent(view)))
        assertEquals(listOf(ActionType.SHOW_OPTIONS), client.actions.map { it.second.actionType })
    }

    @Test
    fun `GDPR choices are never inferred`() {
        readyIntegration(shouldCollect = false, status = status(Regulation.GDPR, mapOf("p1" to false)))
        val view = showNotice()
        `when`(didomi.currentUserStatus).thenReturn(status(Regulation.GDPR, mapOf("p1" to true), updated = "u2"))
        adapter().consentUIFinished(ConsentUIFinishedEvent(uiEvent(view)))
        assertTrue(client.actions.isEmpty())
    }

    // endregion

    // region consent changes

    @Test
    fun `a consent change while the UI is displayed is reported`() {
        readyIntegration(shouldCollect = false)
        showNotice()
        adapter().consentChanged(ConsentChangedEvent())
        assertEquals(listOf("uiReady", "consentReady"), client.events)
    }

    @Test
    fun `a consent change without a UI is reported`() {
        readyIntegration(shouldCollect = false)
        adapter().consentChanged(ConsentChangedEvent())
        assertEquals(listOf("consentReady"), client.events)
    }

    @Test
    fun `a consent change while a load is deciding is silent`() {
        val integration = readyIntegration(shouldCollect = false)
        val activity = fragmentActivity()
        integration.loadMessage(activity, authId = "user") // waits for the sync: still deciding
        adapter().consentChanged(ConsentChangedEvent())
        assertTrue(client.events.isEmpty())
    }

    @Test
    fun `a consent change before the integration is ready is dropped`() {
        create().initialize(app)
        adapter().consentChanged(ConsentChangedEvent())
        assertTrue(client.events.isEmpty())
    }

    @Test
    fun `a consent change after the local data was cleared is dropped`() {
        val integration = readyIntegration(shouldCollect = false)
        integration.clearLocalData()
        adapter().consentChanged(ConsentChangedEvent())
        assertTrue(client.events.isEmpty())
    }

    // endregion

    // region errors

    @Test
    fun `a Didomi error after initialization is reported`() {
        readyIntegration(shouldCollect = false)
        adapter().error(ErrorEvent("something broke", ErrorType.WEB_SDK_ERROR, null))
        val error = client.errors.single()
        assertTrue(error is RenderingAppException)
        assertTrue(error.message!!.contains("something broke"))
    }

    @Test
    fun `a Didomi error is reported as no internet when offline`() {
        offline = true
        readyIntegration(shouldCollect = false)
        adapter().error(ErrorEvent("something broke", ErrorType.WEB_SDK_ERROR, null))
        assertTrue(client.errors.single() is NoInternetConnectionException)
    }

    @Test
    fun `a Didomi error is ignored once disposed`() {
        val integration = readyIntegration(shouldCollect = false)
        val events = adapter()
        integration.dispose()
        events.error(ErrorEvent("late", ErrorType.WEB_SDK_ERROR, null))
        assertTrue(client.errors.isEmpty())
    }

    @Test
    fun `the user data is wiped on an error only when asked to`() {
        val integration = readyIntegration(shouldCollect = true)
        // Not a network problem: a Activity Didomi cannot use
        integration.loadMessage(mock(Activity::class.java))
        verify(didomi, never()).reset()

        integration.cleanUserDataOnError = { true }
        integration.loadMessage(mock(Activity::class.java))
        verify(didomi).reset()
        assertEquals(2, client.errors.size)
    }

    // endregion

    // region rejectAll

    @Test
    fun `rejectAll rejects through Didomi and the change is reported by its event`() {
        val integration = readyIntegration(shouldCollect = false)
        `when`(didomi.setUserDisagreeToAll()).thenReturn(true)
        integration.rejectAll()
        assertTrue(client.events.isEmpty())

        adapter().consentChanged(ConsentChangedEvent())
        assertEquals(listOf("consentReady"), client.events)
    }

    @Test
    fun `rejectAll that changes nothing reports the consent right away`() {
        val integration = readyIntegration(shouldCollect = false)
        `when`(didomi.setUserDisagreeToAll()).thenReturn(false)
        integration.rejectAll()
        assertEquals(listOf("consentReady"), client.events)
    }

    @Test
    fun `rejectAll reports an error when Didomi is not ready`() {
        val integration = create()
        integration.initialize(app)
        integration.rejectAll()
        assertTrue(client.errors.single().message!!.contains("rejectAll was ignored"))
        verify(didomi, never()).setUserDisagreeToAll()
    }

    @Test
    fun `rejectAll reports a failing Didomi`() {
        val integration = readyIntegration(shouldCollect = false)
        `when`(didomi.setUserDisagreeToAll()).thenThrow(IllegalStateException("bad"))
        integration.rejectAll()
        assertTrue(client.errors.single().message!!.contains("Unable to reject all with Didomi: bad"))
    }

    @Test
    fun `rejectAll does nothing once disposed`() {
        val integration = readyIntegration(shouldCollect = false)
        integration.dispose()
        integration.rejectAll()
        verify(didomi, never()).setUserDisagreeToAll()
    }

    @Test
    fun `rejectAll starts a new flow after a reset`() {
        val integration = readyIntegration(shouldCollect = false)
        integration.clearLocalData()
        `when`(didomi.setUserDisagreeToAll()).thenReturn(true)
        integration.rejectAll()
        adapter().consentChanged(ConsentChangedEvent())
        assertEquals(listOf("consentReady"), client.events)
    }

    // endregion

    // region custom consent

    private fun knownEntities() {
        val vendor = mock(Vendor::class.java)
        `when`(vendor.id).thenReturn("v1")
        `when`(didomi.requiredVendors).thenReturn(setOf(vendor))
        `when`(didomi.requiredPurposes).thenReturn(setOf(Purpose(id = "c1")))
    }

    private fun transaction(commits: Boolean): CurrentUserStatusTransaction {
        val transaction = mock(CurrentUserStatusTransaction::class.java, Answers.RETURNS_SELF)
        `when`(transaction.commit()).thenReturn(commits)
        `when`(didomi.openCurrentUserStatusTransaction()).thenReturn(transaction)
        knownEntities()
        return transaction
    }

    @Test
    fun `a custom consent that changed is reported through success once Didomi saved it`() {
        val integration = readyIntegration(shouldCollect = false)
        val transaction = transaction(commits = true)
        var result: SPConsents? = null
        var calls = 0
        integration.customConsentGDPR(listOf("v1"), listOf("c1"), emptyList()) { result = it; calls++ }
        assertEquals(0, calls)

        adapter().consentChanged(ConsentChangedEvent())
        assertEquals(1, calls)
        assertNotNull(result)
        // Reported through success only
        assertTrue(client.events.isEmpty())
        verify(transaction).enableVendors("v1")
        verify(transaction).enablePurposes("c1")
    }

    @Test
    fun `a custom consent that changed nothing calls success right away`() {
        val integration = readyIntegration(shouldCollect = false)
        transaction(commits = false)
        var calls = 0
        integration.customConsentGDPR(listOf("v1"), emptyList(), emptyList()) { calls++ }
        assertEquals(1, calls)
    }

    @Test
    fun `revoking a custom consent disables the entities`() {
        val integration = readyIntegration(shouldCollect = false)
        val transaction = transaction(commits = false)
        integration.deleteCustomConsentTo(listOf("v1"), listOf("c1"), emptyList()) { }
        verify(transaction).disableVendors("v1")
        verify(transaction).disablePurposes("c1")
    }

    @Test
    fun `a custom consent reports an error and no success when Didomi is not ready`() {
        val integration = create()
        integration.initialize(app)
        var calls = 0
        integration.customConsentGDPR(listOf("v"), emptyList(), emptyList()) { calls++ }
        assertEquals(0, calls)
        assertTrue(client.errors.single().message!!.contains("customConsentGDPR was ignored"))
    }

    @Test
    fun `a custom consent for ids unknown to Didomi reports an error and no success`() {
        val integration = readyIntegration(shouldCollect = false)
        transaction(commits = true)
        var calls = 0
        integration.customConsentGDPR(listOf("nope"), emptyList(), emptyList()) { calls++ }
        assertEquals(0, calls)
        assertTrue(client.errors.single().message!!.contains("unknown to Didomi, nothing was changed: vendor nope"))
    }

    @Test
    fun `a custom consent is not called once disposed`() {
        val integration = readyIntegration(shouldCollect = false)
        integration.dispose()
        var calls = 0
        integration.customConsentGDPR(listOf("v"), emptyList(), emptyList()) { calls++ }
        assertEquals(0, calls)
        assertEquals(1, client.errors.size)
    }

    @Test
    fun `clearing the data drops a pending custom consent with an error`() {
        val integration = readyIntegration(shouldCollect = false)
        transaction(commits = true)
        var calls = 0
        integration.customConsentGDPR(listOf("v1"), emptyList(), emptyList()) { calls++ }
        integration.clearLocalData()
        assertEquals(0, calls)
        assertTrue(client.errors.single().message!!.contains("Consent was cleared before the custom consent change was reported"))
    }

    // endregion

    // region dismiss and reset

    @Test
    fun `dismissMessage hides the preferences and the notice`() {
        val integration = readyIntegration(shouldCollect = false)
        integration.dismissMessage()
        verify(didomi).hidePreferences()
        verify(didomi).hideNotice()
        assertTrue(client.errors.isEmpty())
    }

    @Test
    fun `dismissMessage does nothing before Didomi is ready`() {
        val integration = create()
        integration.initialize(app)
        integration.dismissMessage()
        verify(didomi, never()).hideNotice()
    }

    @Test
    fun `dismissMessage reports each failing call`() {
        val integration = readyIntegration(shouldCollect = false)
        `when`(didomi.hidePreferences()).thenThrow(IllegalStateException("p"))
        `when`(didomi.hideNotice()).thenThrow(IllegalStateException("n"))
        integration.dismissMessage()
        assertEquals(
            listOf("Unable to dismiss Didomi preferences: p", "Unable to dismiss Didomi notice: n"),
            client.errors.map { it.message },
        )
    }

    @Test
    fun `clearLocalData dismisses the UI and resets Didomi`() {
        val integration = readyIntegration(shouldCollect = false)
        integration.clearLocalData()
        verify(didomi).hidePreferences()
        verify(didomi).hideNotice()
        verify(didomi).reset()
    }

    @Test
    fun `clearLocalData before Didomi is ready only resets it`() {
        val integration = create()
        integration.initialize(app)
        integration.clearLocalData()
        verify(didomi).reset()
        verify(didomi, never()).hideNotice()
    }

    @Test
    fun `resetLocalData tells whether Didomi was reset`() {
        val integration = readyIntegration(shouldCollect = false)
        assertTrue(integration.resetLocalData())
        Mockito.doThrow(IllegalStateException("x")).`when`(didomi).reset()
        assertFalse(integration.resetLocalData())
    }

    @Test
    fun `clearLocalData does nothing once disposed`() {
        val integration = readyIntegration(shouldCollect = false)
        integration.dispose()
        integration.clearLocalData()
        verify(didomi, never()).reset()
        assertEquals(1, client.errors.size)
    }

    // endregion

    // region consent accessors

    @Test
    fun `getUserConsents maps Didomi's state`() {
        val integration = readyIntegration(shouldCollect = false, status = status(Regulation.GDPR))
        val consents = integration.getUserConsents()
        assertNotNull(consents.gdpr)
        assertNull(consents.usNat)
    }

    @Test
    fun `getUserConsents is empty before Didomi is ready`() {
        val consents = create().getUserConsents()
        assertNull(consents.gdpr)
        assertNull(consents.usNat)
    }

    @Test
    fun `getUserConsents maps US regulations to usNat`() {
        val integration = readyIntegration(shouldCollect = false, status = status(Regulation.VCDPA))
        assertNotNull(integration.getUserConsents().usNat)
        assertNull(integration.getUserConsents().gdpr)
    }

    @Test
    fun `shouldCollectConsent follows Didomi`() {
        val integration = readyIntegration(shouldCollect = true)
        assertTrue(integration.shouldCollectConsent())
        `when`(didomi.shouldUserStatusBeCollected()).thenReturn(false)
        assertFalse(integration.shouldCollectConsent())
    }

    // endregion

    // region Android TV

    private fun television() {
        val uiMode = mock(UiModeManager::class.java)
        `when`(uiMode.currentModeType).thenReturn(Configuration.UI_MODE_TYPE_TELEVISION)
        `when`(app.getSystemService(Context.UI_MODE_SERVICE)).thenReturn(uiMode)
    }

    /** The settle of the TV flow runs on a Handler, which the android.jar stubs never run. */
    private fun settleTv(lib: TestLib) {
        DidomiIntegration::class.java.getDeclaredMethod("checkTvConsentUiFinished")
            .apply { isAccessible = true }.invoke(lib.integration)
    }

    @Test
    fun `on a TV Didomi presents its own UI`() {
        television()
        create().initialize(app)
        assertTrue((invocations("initialize").single().arguments[1] as DidomiInitializeParameters).handleConsentUIAutomatically)
    }

    @Test
    fun `a TV flow is finished for the client that started it, not the one that acted last`() {
        television()
        val owner = readyIntegration(shouldCollect = true)
        owner.loadMessage(fragmentActivity())
        val other = RecordingClient()
        val otherLib = TestLib(DidomiClientBinding(DidomiConfig("key"), other))
        otherLib.initialize(app)

        adapter().showNotice(ShowNoticeEvent())
        // Another library acts while the TV notice is displayed: it becomes the active one
        otherLib.rejectAll()
        `when`(didomi.isNoticeVisible()).thenReturn(false)
        `when`(didomi.isPreferencesVisible()).thenReturn(false)
        adapter().hideNotice(HideNoticeEvent())
        settleTv(owner)

        assertEquals(listOf("spFinished"), client.events)
        assertFalse("spFinished" in other.events)
        // Once is enough
        settleTv(owner)
        assertEquals(1, client.finished.size)
    }

    @Test
    fun `a TV flow of a released client is dismissed and reports nothing`() {
        television()
        val owner = readyIntegration(shouldCollect = true)
        owner.loadMessage(fragmentActivity())
        adapter().showNotice(ShowNoticeEvent())
        owner.dispose()
        verify(didomi).hideNotice()
        `when`(didomi.isNoticeVisible()).thenReturn(false)
        adapter().hideNotice(HideNoticeEvent())
        settleTv(owner)
        assertTrue(client.finished.isEmpty())
    }

    @Test
    fun `a TV notice is dismissed when nobody is left to report to`() {
        television()
        val owner = readyIntegration(shouldCollect = true)
        owner.dispose()
        adapter().showNotice(ShowNoticeEvent())
        verify(didomi).hideNotice()
    }

    @Test
    fun `on a phone Didomi's native screen events change nothing`() {
        val owner = readyIntegration(shouldCollect = true)
        owner.loadMessage(fragmentActivity())
        adapter().showNotice(ShowNoticeEvent())
        verify(didomi, never()).hideNotice()
        settleTv(owner)
        assertTrue(client.finished.isEmpty())
    }

    // endregion

    // region dispose

    @Test
    fun `dispose releases the binding while the process-wide integration keeps listening`() {
        val integration = readyIntegration(shouldCollect = false)
        integration.dispose()
        assertTrue(integration.binding.isReleased)
        assertFalse(integration.integration.isDisposed)
        verify(didomi, never()).removeEventListener(adapter())
    }

    @Test
    fun `actions and consent changes are ignored once disposed`() {
        val integration = readyIntegration(shouldCollect = false)
        showNotice()
        val events = adapter()
        integration.dispose()
        events.noticeClickAgree(NoticeClickAgreeEvent())
        events.consentChanged(ConsentChangedEvent())
        assertEquals(listOf("uiReady"), client.events)
    }

    // endregion
}
