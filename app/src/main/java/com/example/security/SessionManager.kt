package com.example.security

import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class AccountPrincipal(val id: String, val username: String)
data class OwnerLease(val ownerId: String, val generation: Long)
class DataAccessException : IllegalStateException("Không tìm thấy dữ liệu hoặc phiên không có quyền truy cập.")

class SessionManager {
    private val gate = Mutex()
    private val mutableState = MutableStateFlow<AccountPrincipal?>(null)
    val state: StateFlow<AccountPrincipal?> = mutableState.asStateFlow()
    private val mutableRevision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = mutableRevision.asStateFlow()
    @Volatile var generation: Long = 0
        private set

    suspend fun signIn(principal: AccountPrincipal, expectedGeneration: Long? = null, persist: () -> Unit = {}) = gate.withLock {
        require(principal.id.matches(UUID_PATTERN)) { "Backend account ID must be a UUID." }
        if (expectedGeneration != null && generation != expectedGeneration) throw DataAccessException()
        persist()
        generation++
        mutableState.value = principal
        mutableRevision.value = generation
    }
    suspend fun signOut(expectedGeneration: Long? = null) = gate.withLock {
        if (expectedGeneration != null && generation != expectedGeneration) return@withLock
        generation++
        mutableState.value = null
        mutableRevision.value = generation
    }
    fun captureOwner(): OwnerLease = state.value?.let { OwnerLease(it.id, generation) } ?: throw DataAccessException()
    fun isCurrent(lease: OwnerLease): Boolean = lease.generation == generation && state.value?.id == lease.ownerId
    suspend fun <T> withOwnerWrite(lease: OwnerLease, block: suspend (String) -> T): T = gate.withLock {
        if (!isCurrent(lease)) throw DataAccessException()
        block(lease.ownerId)
    }
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun <T> observe(empty: T, query: (String) -> Flow<T>): Flow<T> = revision.flatMapLatest {
        val principal = state.value
        if (principal == null) flowOf(empty) else {
            val lease = captureOwner()
            flow { emit(empty); emitAll(query(lease.ownerId).map { if (isCurrent(lease)) it else empty }) }
        }
    }
    companion object {
        val UUID_PATTERN = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")
    }
}
