package com.example.data.repository

import com.example.data.remote.*
import com.example.security.*
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import retrofit2.HttpException

class AuthRepository(private val api: AuthApiService, val session: SessionManager, private val store: AuthTokenStore,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO) {
    private val mutex = Mutex()
    private var accessToken: String? = null
    private var accessExpiresAt = 0L
    private fun expiry(value: String): Long = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
        .apply { timeZone = TimeZone.getTimeZone("UTC"); isLenient = false }.parse(value)?.time ?: 0

    suspend fun register(username: String, password: String) { api.register(Credentials(username, password)) }
    suspend fun login(username: String, password: String) = withContext(ioDispatcher) { mutex.withLock {
        val generation = session.generation
        val result = api.login(Credentials(username, password))
        accept(result, generation)
        drainRevocations()
    } }
    private suspend fun accept(result: AuthTokens, generation: Long, newSession: Boolean = true) {
        require(result.refreshToken.matches(Regex("[A-Za-z0-9_-]{43}")) && result.accessToken.matches(Regex("[A-Za-z0-9_-]{43}")))
        val stored = StoredAuth(result.user, result.refreshToken, result.refreshExpiresAt)
        val accessExpiry = expiry(result.accessExpiresAt)
        require(expiry(result.refreshExpiresAt) > 0 && accessExpiry > 0)
        val persist = {
            val previous = try { store.read() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { TokenState() }
            store.write(previous.copy(current = stored))
        }
        if (newSession) session.signIn(result.user, generation, persist)
        else session.withOwnerWrite(OwnerLease(result.user.id, generation)) { persist() }
        accessToken = result.accessToken
        accessExpiresAt = accessExpiry
    }
    suspend fun restore() = withContext(ioDispatcher) { mutex.withLock {
        drainRevocations()
        val current = store.read().current ?: return@withLock
        val generation = session.generation
        if (expiry(current.refreshExpiresAt) <= System.currentTimeMillis()) { store.write(store.read().copy(current = null)); session.signOut(); return@withLock }
        try {
            val result = api.refresh(RefreshRequest(current.refreshToken))
            require(result.user.id == current.principal.id)
            accept(result, generation)
        }
        catch (_: IOException) { session.signIn(current.principal, generation) }
        catch (error: HttpException) {
            if (error.code() == 401) { store.write(store.read().copy(current = null)); session.signOut() }
            else throw error
        }
    } }
    suspend fun logout() {
        // The UI's owner scope is destroyed by signOut. Persist revocation before publishing that transition.
        withContext(NonCancellable + ioDispatcher) { mutex.withLock {
            val state = store.read()
            store.write(TokenState(pendingRevocations = state.pendingRevocations + listOfNotNull(state.current)))
            accessToken = null; accessExpiresAt = 0
            session.signOut()
        } }
        withContext(ioDispatcher) { mutex.withLock { drainRevocations() } }
    }
    private suspend fun drainRevocations() {
        val state = store.read()
        val remaining = state.pendingRevocations.toMutableList()
        for (entry in state.pendingRevocations) {
            try {
                if (expiry(entry.refreshExpiresAt) > System.currentTimeMillis()) api.logout(RefreshRequest(entry.refreshToken))
                remaining.remove(entry)
            } catch (_: IOException) { break }
            catch (error: HttpException) { if (error.code() == 401) remaining.remove(entry) else break }
        }
        if (remaining != state.pendingRevocations) store.write(store.read().copy(pendingRevocations = remaining))
    }
    suspend fun apiAccessToken(): String = withContext(ioDispatcher) { mutex.withLock {
        val lease = session.captureOwner()
        if (accessToken != null && accessExpiresAt > System.currentTimeMillis()) return@withLock accessToken!!
        val current = store.read().current ?: throw DataAccessException()
        require(current.principal.id == lease.ownerId)
        val result = api.refresh(RefreshRequest(current.refreshToken))
        require(result.user.id == lease.ownerId)
        accept(result, lease.generation, newSession = false)
        result.accessToken
    } }
}
