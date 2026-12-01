package com.example.security

import com.example.data.remote.*
import com.example.data.repository.AuthRepository
import java.io.IOException
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Assert.*
import org.junit.Test

class AuthRepositoryTest {
    private val principal = AccountPrincipal("11111111-1111-4111-8111-111111111111", "Alice")
    private class MemoryStore : AuthTokenStore {
        var value = TokenState()
        override fun read() = value
        override fun write(state: TokenState) { value = state }
    }
    private inner class FakeApi : AuthApiService {
        var offline = false
        var logoutCalls = 0
        var refreshCalls = 0
        var accessExpiry = "2099-01-01T00:00:00.000Z"
        private fun response(): AuthTokens {
            if (offline) throw IOException("offline")
            return AuthTokens(principal, "a".repeat(43), "r".repeat(43), accessExpiry, "2099-01-08T00:00:00.000Z")
        }
        override suspend fun register(body: Credentials) = AuthUserResponse(principal)
        override suspend fun login(body: Credentials) = response()
        override suspend fun refresh(body: RefreshRequest): AuthTokens { refreshCalls++; return response() }
        override suspend fun logout(body: RefreshRequest) { if (offline) throw IOException(); logoutCalls++ }
    }
    @Test fun loginUsesBackendIdentityAndPersistsOnlyRefreshCredentials() = runTest {
        val manager = SessionManager(); val store = MemoryStore()
        AuthRepository(FakeApi(), manager, store).login("input-name", "never-store-this")
        assertEquals(principal, manager.state.value)
        assertEquals("r".repeat(43), store.value.current!!.refreshToken)
        assertFalse(store.value.toString().contains("never-store-this"))
        assertFalse(store.value.toString().contains("a".repeat(43)))
    }
    @Test fun offlineLogoutImmediatelyLocksLocalDataAndQueuesOnlyRevocation() = runTest {
        val manager = SessionManager(); val store = MemoryStore(); val api = FakeApi()
        val repo = AuthRepository(api, manager, store)
        repo.login("Alice", "password")
        api.offline = true
        repo.logout()
        assertNull(manager.state.value)
        assertNull(store.value.current)
        assertEquals(1, store.value.pendingRevocations.size)
        api.offline = false
        repo.restore()
        assertNull(manager.state.value)
        assertTrue(store.value.pendingRevocations.isEmpty())
        assertEquals(1, api.logoutCalls)
    }
    @Test fun restoreDoesNotTreatAUsernamePreferenceAsAuthentication() = runTest {
        val manager = SessionManager()
        AuthRepository(FakeApi(), manager, MemoryStore()).restore()
        assertNull(manager.state.value)
    }
    @Test fun refreshingAnAccessTokenDoesNotInvalidateTheLocalOwnerLeaseOrRefreshTwice() = runTest {
        val manager = SessionManager(); val store = MemoryStore(); val api = FakeApi()
        api.accessExpiry = "2020-01-01T00:00:00.000Z"
        val repo = AuthRepository(api, manager, store)
        repo.login("Alice", "password")
        val lease = manager.captureOwner()
        api.accessExpiry = "2099-01-01T00:00:00.000Z"
        awaitAll(async { repo.apiAccessToken() }, async { repo.apiAccessToken() })
        assertEquals(1, api.refreshCalls)
        assertTrue(manager.isCurrent(lease))
    }
    @Test fun successfulBackendLoginCanReplaceAnUnreadableOldTokenBlob() = runTest {
        val manager = SessionManager()
        val store = object : AuthTokenStore {
            var state: TokenState? = null
            override fun read(): TokenState = state ?: throw java.security.GeneralSecurityException("old key unavailable")
            override fun write(state: TokenState) { this.state = state }
        }
        AuthRepository(FakeApi(), manager, store).login("Alice", "password")
        assertEquals(principal, manager.state.value)
        assertEquals(principal, store.read().current!!.principal)
    }
    @Test fun cancellationAfterLocalSignOutCannotLeaveARefreshCredentialToRestore() = runTest {
        val manager = SessionManager(); val store = MemoryStore(); val api = FakeApi()
        val repo = AuthRepository(api, manager, store, StandardTestDispatcher(testScheduler))
        repo.login("Alice", "password")
        val logout = launch(start = CoroutineStart.UNDISPATCHED) { repo.logout() }
        logout.cancel(); logout.join()
        assertNull(manager.state.value)
        assertNull(store.value.current)
        repo.restore()
        assertNull(manager.state.value)
    }
}
