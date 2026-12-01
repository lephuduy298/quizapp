package com.example.security

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class OwnerAccessTest {
    private val a = "11111111-1111-4111-8111-111111111111"
    private val b = "22222222-2222-4222-8222-222222222222"

    @Test fun signedOutCannotCaptureOwner() {
        assertThrows(DataAccessException::class.java) { SessionManager().captureOwner() }
    }
    @Test fun failedStartupRestoreCannotSignOutANewerLogin() = runTest {
        val manager = SessionManager()
        val startupGeneration = manager.generation
        manager.signIn(AccountPrincipal(a, "Alice"))
        manager.signOut(startupGeneration)
        assertEquals(a, manager.captureOwner().ownerId)
    }
    @Test fun usernameAndLegacyNamespaceCannotBecomePrincipal() = runTest {
        for (id in listOf("student", "legacy:shared", "1-1-1-1-1")) {
            try { SessionManager().signIn(AccountPrincipal(id, "name")); fail("Accepted $id") }
            catch (_: IllegalArgumentException) { }
        }
    }
    @Test fun oldLeaseRejectedAfterAtoBtoA() = runTest {
        val manager = SessionManager()
        manager.signIn(AccountPrincipal(a, "Alice"))
        val lease = manager.captureOwner()
        manager.signOut()
        manager.signIn(AccountPrincipal(b, "Bob"))
        manager.signIn(AccountPrincipal(a, "Alice"))
        try { manager.withOwnerWrite(lease) { fail("Stale write") }; fail("Accepted old lease") }
        catch (_: DataAccessException) { }
    }
    @Test fun sessionTransitionCannotOvertakeWriteCommit() = runTest {
        val manager = SessionManager()
        manager.signIn(AccountPrincipal(a, "Alice"))
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val write = async { manager.withOwnerWrite(manager.captureOwner()) { entered.complete(Unit); release.await(); "committed" } }
        entered.await()
        val transition = async { manager.signOut() }
        testScheduler.runCurrent()
        assertFalse(transition.isCompleted)
        release.complete(Unit)
        assertEquals("committed", write.await())
        transition.await()
        assertNull(manager.state.value)
    }
}
