package com.sourcepoint.cmplibrary.integrations.didomi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DidomiLifecycleTest {
    private class View(val name: String)
    private class Owner(val name: String)

    // 1. A second library must not kill the first: the integration is shared, the client is the one that acted last

    @Test
    fun `the client that acted last is the active one and the older one can take over again`() {
        val clients = ActiveClient<Owner>()
        val first = Owner("first")
        val second = Owner("second")
        assertTrue(clients.activate(first))
        assertTrue(clients.activate(second))
        assertSame(second, clients.active)
        assertTrue("the first library is not dead: acting makes it active again", clients.activate(first))
        assertSame(first, clients.active)
        assertFalse("already active", clients.activate(first))
    }

    @Test
    fun `releasing a client that is not the active one keeps the active one`() {
        val clients = ActiveClient<Owner>()
        val first = Owner("first")
        val second = Owner("second")
        clients.activate(first)
        clients.activate(second)
        assertFalse(clients.release(first))
        assertSame(second, clients.active)
        assertTrue(clients.release(second))
        assertNull("nothing holds on to the released client", clients.active)
    }

    // 2. The Activity of the displayed UI goes away (rotation): the UI is taken from it and comes back for the next client

    @Test
    fun `a UI displayed to a destroyed owner is discarded and comes back for the next one`() {
        val session = ConsentUiSession<View, Owner>()
        val old = Owner("old activity")
        val view = View("notice")
        session.deliver(view, old, UiKind.NOTICE)

        assertSame(view, session.discardOwnedBy(old))
        assertNull(session.delivered)
        assertNull(session.owner)
        assertNull("the destroyed owner is not told about the end of the view", session.finish(view))
        assertEquals(UiKind.NOTICE, session.takeInterrupted())
        assertNull("taken once", session.takeInterrupted())

        val next = Owner("new activity")
        val newView = View("notice again")
        session.deliver(newView, next, UiKind.NOTICE)
        assertSame(next, session.finish(newView))
    }

    @Test
    fun `an interrupted preferences screen is remembered as such`() {
        val session = ConsentUiSession<View, Owner>()
        val owner = Owner("a")
        session.deliver(View("pm"), owner, UiKind.PREFERENCES)
        session.discardOwnedBy(owner)
        assertEquals(UiKind.PREFERENCES, session.takeInterrupted())
    }

    @Test
    fun `a UI of another owner is not discarded`() {
        val session = ConsentUiSession<View, Owner>()
        val shown = Owner("shown")
        val view = View("notice")
        session.deliver(view, shown, UiKind.NOTICE)
        assertNull(session.discardOwnedBy(Owner("other")))
        assertSame(view, session.delivered)
        assertNull(session.takeInterrupted())
    }

    // 3. Only a view that was delivered is finished, and only to the owner it was delivered to

    @Test
    fun `finishing a view that was never delivered tells nobody`() {
        val session = ConsentUiSession<View, Owner>()
        assertNull(session.finish(View("stranger")))

        val owner = Owner("a")
        session.deliver(View("delivered"), owner, UiKind.NOTICE)
        assertNull("another view than the delivered one", session.finish(View("stranger")))
        assertTrue("the delivered one is still displayed", session.delivered != null)
    }

    @Test
    fun `a delivered view is finished once, to its owner`() {
        val session = ConsentUiSession<View, Owner>()
        val owner = Owner("a")
        val view = View("notice")
        session.deliver(view, owner, UiKind.NOTICE)
        assertSame(owner, session.finish(view))
        assertNull(session.delivered)
        assertNull("a second finished event is ignored", session.finish(view))
    }

    @Test
    fun `a UI that is being dismissed is not displayed any more but is still finished to its owner`() {
        val session = ConsentUiSession<View, Owner>()
        val owner = Owner("a")
        val view = View("notice")
        session.deliver(view, owner, UiKind.NOTICE)
        session.beginEnd()
        assertNull("a load right after clearLocalData must not take it for a displayed UI", session.delivered)
        assertSame(owner, session.finish(view))
        assertNull(session.finish(view))
    }

    @Test
    fun `a UI that is being dismissed is discarded with its destroyed owner`() {
        val session = ConsentUiSession<View, Owner>()
        val owner = Owner("a")
        val view = View("notice")
        session.deliver(view, owner, UiKind.NOTICE)
        session.beginEnd()
        assertSame(view, session.discardOwnedBy(owner))
        assertNull(session.finish(view))
    }

    // 4. dispose: calls on a disposed library are reported, not silent

    @Test
    fun `calls after dispose are reported and not allowed`() {
        val reports = mutableListOf<String>()
        val guard = DisposeGuard { reports += it }
        assertTrue(guard.allows("loadMessage"))
        assertTrue(reports.isEmpty())

        guard.dispose()
        assertFalse(guard.allows("loadMessage"))
        assertFalse(guard.allows("rejectAll"))
        assertEquals(2, reports.size)
        assertTrue(reports[0].contains("loadMessage"))
        assertTrue(reports[1].contains("rejectAll"))
    }

    // 5. A load and a privacy manager request replace each other: the lost one is reported

    @Test
    fun `a request of another kind replaces the one in flight and the lost one is reported`() {
        val arbiter = RequestArbiter<Owner>()
        val owner = Owner("a")
        assertNull(arbiter.begin(RequestKind.LOAD_MESSAGE, owner))
        val lost = arbiter.begin(RequestKind.PRIVACY_MANAGER, owner)
        assertEquals(RequestKind.LOAD_MESSAGE, lost?.kind)
        assertSame(owner, lost?.owner)
        val lostAgain = arbiter.begin(RequestKind.LOAD_MESSAGE, owner)
        assertEquals(RequestKind.PRIVACY_MANAGER, lostAgain?.kind)
    }

    @Test
    fun `a newer request of the same kind of the same owner replaces silently`() {
        val arbiter = RequestArbiter<Owner>()
        val owner = Owner("a")
        arbiter.begin(RequestKind.LOAD_MESSAGE, owner)
        assertNull(arbiter.begin(RequestKind.LOAD_MESSAGE, owner))
    }

    @Test
    fun `a request replaced by another client is reported to its owner`() {
        val arbiter = RequestArbiter<Owner>()
        val first = Owner("first")
        arbiter.begin(RequestKind.LOAD_MESSAGE, first)
        val lost = arbiter.begin(RequestKind.LOAD_MESSAGE, Owner("second"))
        assertSame(first, lost?.owner)
    }

    @Test
    fun `a request that is over is not lost`() {
        val arbiter = RequestArbiter<Owner>()
        val owner = Owner("a")
        arbiter.begin(RequestKind.LOAD_MESSAGE, owner)
        arbiter.end()
        assertNull(arbiter.begin(RequestKind.PRIVACY_MANAGER, owner))
    }

    @Test
    fun `the arbiter knows who the request in flight belongs to`() {
        val arbiter = RequestArbiter<Owner>()
        val owner = Owner("a")
        assertNull(arbiter.owner)
        arbiter.begin(RequestKind.LOAD_MESSAGE, owner)
        assertSame(owner, arbiter.owner)
        arbiter.end()
        assertNull(arbiter.owner)
    }

    // 6. cleanUserDataOnError must not wipe a valid consent for a network problem

    @Test
    fun `network errors never wipe the consent`() {
        assertFalse(cleansUserDataOnError(cleanUserDataOnError = true, networkRelated = true))
        assertTrue(cleansUserDataOnError(cleanUserDataOnError = true, networkRelated = false))
        assertFalse(cleansUserDataOnError(cleanUserDataOnError = false, networkRelated = false))
    }

    // 8. onSpFinished carries the consent Didomi saved, not the one from before the choice

    @Test
    fun `finishing after a choice waits for the save`() {
        val gate = SavedConsentGate()
        gate.uiShown()
        var completed = 0
        assertTrue(gate.whenSaved(choiceChanged = true) { completed++ })
        assertEquals(0, completed)
        gate.consentSaved()
        assertEquals(1, completed)
        gate.consentSaved()
        assertEquals("only once", 1, completed)
    }

    @Test
    fun `finishing completes at once when the save was reported before or nothing was chosen`() {
        val gate = SavedConsentGate()
        gate.uiShown()
        var completed = 0
        assertFalse(gate.whenSaved(choiceChanged = false) { completed++ })
        assertEquals(1, completed)

        gate.uiShown()
        gate.consentSaved()
        assertFalse(gate.whenSaved(choiceChanged = true) { completed++ })
        assertEquals(2, completed)
    }

    @Test
    fun `a save reported for an earlier UI does not count for the next one`() {
        val gate = SavedConsentGate()
        gate.uiShown()
        gate.consentSaved()
        gate.uiShown()
        var completed = 0
        assertTrue(gate.whenSaved(choiceChanged = true) { completed++ })
        assertEquals(0, completed)
    }

    @Test
    fun `the timeout releases a finish that waits for a save that never comes`() {
        val gate = SavedConsentGate()
        gate.uiShown()
        var completed = 0
        gate.whenSaved(choiceChanged = true) { completed++ }
        gate.release()
        assertEquals(1, completed)
        gate.release()
        assertEquals(1, completed)
    }

    @Test
    fun `a cancelled finish never completes`() {
        val gate = SavedConsentGate()
        gate.uiShown()
        var completed = 0
        gate.whenSaved(choiceChanged = true) { completed++ }
        gate.cancel()
        gate.consentSaved()
        gate.release()
        assertEquals(0, completed)
    }
}
