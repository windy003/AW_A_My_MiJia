package com.mymijia.phone.data

import com.mymijia.phone.model.BulbBinding
import com.mymijia.phone.model.HomeDevice
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import miwu.miot.model.MiotUser

class NotLoggedInException : Exception("Not logged in")
class NotBoundException : Exception("No bulb bound")

/**
 * Coordinates the session, the bound bulb and all cloud calls, so the phone
 * activity and the quick settings tile never toggle the same bulb at once.
 */
class BulbManager(
    private val repository: MiHomeRepository,
    private val sessionStore: SessionStore,
    private val bindingStore: BindingStore,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val opLock = Mutex()

    fun session(): MiotUser? = sessionStore.read()

    fun binding(): BulbBinding? = bindingStore.read()

    fun cachedDevices(): List<HomeDevice>? =
        sessionStore.read()?.let { bindingStore.readDevices(it.userId) }

    fun logout() {
        repository.close()
        sessionStore.clear()
        bindingStore.clear()
    }

    suspend fun loadDevices(): Result<MiHomeRepository.DeviceLoad> = withContext(io) {
        val user = sessionStore.read() ?: return@withContext Result.failure(NotLoggedInException())
        repository.loadDevices(user).fold(
            onSuccess = { auth ->
                opLock.withLock {
                    sessionStore.write(auth.user)
                    bindingStore.writeDevices(auth.user.userId, auth.value.devices)
                    mergeBinding(auth.value.devices)
                }
                Result.success(auth.value)
            },
            onFailure = { error ->
                if (error.isAuthFailure()) sessionStore.clear()
                Result.failure(error)
            },
        )
    }

    /** Binds [device] to the tile, resolving its on/off property first. */
    suspend fun bind(device: HomeDevice): Result<BulbBinding> = withContext(io) {
        val binding = createBinding(device)
        opLock.withLock { bindingStore.write(binding) }
        Result.success(binding)
    }

    suspend fun togglePower(): Result<Boolean> = withContext(io) {
        opLock.withLock {
            val user = sessionStore.read() ?: return@withLock Result.failure(NotLoggedInException())
            val binding = bindingStore.read() ?: return@withLock Result.failure(NotBoundException())
            val prepared = ensureSpecResolved(binding)
            if (prepared != binding) bindingStore.write(prepared)
            val startedAt = System.currentTimeMillis()
            // While the previous write is still settling, the cloud may report its
            // old state; flip from what we just wrote instead of that stale value.
            val settling = prepared.lastSetAt > 0 &&
                startedAt - prepared.lastSetAt < SETTLE_GRACE_MS
            val trustedCurrent = if (settling) prepared.lastOn else null
            repository.togglePower(user, prepared, trustedCurrent).fold(
                onSuccess = { auth ->
                    sessionStore.write(auth.user)
                    val now = System.currentTimeMillis()
                    bindingStore.write(
                        prepared.copy(lastOn = auth.value, lastSyncAt = now, lastSetAt = now)
                    )
                    Result.success(auth.value)
                },
                onFailure = { error ->
                    if (error.isAuthFailure()) sessionStore.clear()
                    Result.failure(error)
                },
            )
        }
    }

    /** Refreshes the cached on/off state without toggling. */
    suspend fun refreshPower(): Result<Boolean> = withContext(io) {
        opLock.withLock {
            val user = sessionStore.read() ?: return@withLock Result.failure(NotLoggedInException())
            val binding = bindingStore.read() ?: return@withLock Result.failure(NotBoundException())
            val prepared = ensureSpecResolved(binding)
            if (prepared != binding) bindingStore.write(prepared)
            repository.getPower(user, prepared).fold(
                onSuccess = { auth ->
                    sessionStore.write(auth.user)
                    val now = System.currentTimeMillis()
                    val reported = auth.value
                    // A write answered with code 1 is applied asynchronously, so a read
                    // right after it can still report the old state; keep what we wrote
                    // until the device has had time to settle.
                    val settling = prepared.lastSetAt > 0 &&
                        now - prepared.lastSetAt < SETTLE_GRACE_MS
                    val effective = if (settling && prepared.lastOn != null && reported != prepared.lastOn) {
                        prepared.lastOn!!
                    } else {
                        reported
                    }
                    bindingStore.write(
                        prepared.copy(lastOn = effective, lastSyncAt = now)
                    )
                    Result.success(effective)
                },
                onFailure = { error ->
                    if (error.isAuthFailure()) sessionStore.clear()
                    Result.failure(error)
                },
            )
        }
    }

    private suspend fun createBinding(device: HomeDevice): BulbBinding {
        val att = repository.resolvePowerAtt(device.device).getOrNull()
        return BulbBinding(
            device = device.device,
            homeId = device.homeId,
            ownerUid = device.ownerUid,
            homeName = device.homeName,
            siid = att?.siid ?: DEFAULT_SIID,
            piid = att?.piid ?: DEFAULT_PIID,
            specResolved = att?.resolved ?: false,
        )
    }

    private suspend fun ensureSpecResolved(binding: BulbBinding): BulbBinding {
        if (binding.specResolved) return binding
        val att = repository.resolvePowerAtt(binding.device).getOrNull() ?: return binding
        return binding.copy(siid = att.siid, piid = att.piid, specResolved = att.resolved)
    }

    /** Updates the bound device snapshot (name / online state) from a fresh list. */
    private fun mergeBinding(devices: List<HomeDevice>) {
        val current = bindingStore.read() ?: return
        val fresh = devices.firstOrNull { it.device.did == current.device.did } ?: return
        val merged = current.copy(
            device = fresh.device,
            homeId = fresh.homeId,
            ownerUid = fresh.ownerUid,
            homeName = fresh.homeName,
        )
        if (merged != current) bindingStore.write(merged)
    }

    private companion object {
        const val DEFAULT_SIID = 2
        const val DEFAULT_PIID = 1

        /** How long after a write to distrust a contradictory cloud read. */
        const val SETTLE_GRACE_MS = 5_000L
    }
}
