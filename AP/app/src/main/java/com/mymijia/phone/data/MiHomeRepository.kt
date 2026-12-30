package com.mymijia.phone.data

import com.mymijia.phone.model.BulbBinding
import com.mymijia.phone.model.HomeDevice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import miwu.miot.att.set.SetAtt
import miwu.miot.client.MiotClientSession
import miwu.miot.exception.MiotAuthException
import miwu.miot.impl.client.MiotClientSessionImpl
import miwu.miot.impl.provider.MiotLoginProviderImpl
import miwu.miot.impl.provider.MiotSpecAttrProviderImpl
import miwu.miot.model.MiotUser
import miwu.miot.model.miot.MiotDevice
import miwu.miot.model.spec.SpecAtt
import miwu.miot.provider.MiotLoginProvider
import miwu.miot.provider.MiotSpecAttrProvider

/**
 * Minimal Mi Home client: QR login, list the devices in every home and
 * read / write the on/off property of a bulb.
 */
class MiHomeRepository(
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {

    private val loginProvider: MiotLoginProvider = MiotLoginProviderImpl(io)
    private val specProvider: MiotSpecAttrProvider = MiotSpecAttrProviderImpl(io)

    private val sessionLock = Any()
    private var session: MiotClientSession? = null
    private var sessionUserId: String? = null

    /** Serializes serviceToken renewals; several requests can hit 401 at once. */
    private val renewLock = Mutex()

    data class QrLogin(val content: String, val loginUrl: String)
    data class AuthResult<T>(val user: MiotUser, val value: T)
    data class PowerAtt(val siid: Int, val piid: Int, val resolved: Boolean)
    data class DeviceLoad(val devices: List<HomeDevice>, val failedHomes: Int)

    suspend fun generateLoginQrCode(): Result<QrLogin> = withContext(io) {
        loginProvider.generateLoginQrCode().mapCatching { response ->
            val qrCode = response.toQrCode()
                ?: throw IllegalStateException("invalid login qrcode response")
            QrLogin(qrCode.data, qrCode.loginUrl)
        }
    }

    suspend fun loginByQrCode(loginUrl: String): Result<MiotUser> =
        withContext(io) { loginProvider.loginByQrCode(loginUrl) }

    /** Loads the devices of every home (own and shared). */
    suspend fun loadDevices(user: MiotUser): Result<AuthResult<DeviceLoad>> = withContext(io) {
        withAuthRetry(user) { current -> fetchDevices(current) }
    }

    /**
     * Finds the MIoT switch property ("on") of a device from its spec.
     * Falls back to the common siid=2 / piid=1 switch when the spec is not
     * available; [PowerAtt.resolved] tells whether the spec was actually read.
     */
    suspend fun resolvePowerAtt(device: MiotDevice): Result<PowerAtt> = withContext(io) {
        val specType = device.specType
        if (specType.isNullOrBlank()) {
            return@withContext Result.success(PowerAtt(DEFAULT_SIID, DEFAULT_PIID, resolved = false))
        }
        val spec = specProvider.getSpecAtt(specType).getOrElse { error ->
            return@withContext Result.failure(error)
        }
        Result.success(findPowerAtt(spec))
    }

    /** Reads the current on/off state of the bound bulb. */
    suspend fun getPower(user: MiotUser, binding: BulbBinding): Result<AuthResult<Boolean>> =
        withContext(io) { withAuthRetry(user) { current -> readPower(current, binding) } }

    /**
     * Reads the current state from the cloud and flips it. Returns the new
     * state together with the (possibly refreshed) user.
     *
     * [trustedCurrent] skips the cloud read and flips from that state instead;
     * used right after a write whose cloud state may not have caught up yet.
     */
    suspend fun togglePower(
        user: MiotUser,
        binding: BulbBinding,
        trustedCurrent: Boolean? = null,
    ): Result<AuthResult<Boolean>> = withContext(io) {
        withAuthRetry(user) { current ->
            val target = !(trustedCurrent ?: readPower(current, binding))
            writePower(current, binding, target)
            target
        }
    }

    private suspend fun readPower(user: MiotUser, binding: BulbBinding): Boolean {
        val response = sessionFor(user).deviceClient
            .get(binding.device, arrayOf(binding.siid to binding.piid))
            .getOrThrow()
        val property = response.result.firstOrNull {
            it.siid == binding.siid && it.piid == binding.piid
        } ?: throw IllegalStateException("property not found: siid=${binding.siid}, piid=${binding.piid}")
        return property.value.asPowerOn()
            ?: throw IllegalStateException("unexpected power value: ${property.value}")
    }

    private suspend fun writePower(user: MiotUser, binding: BulbBinding, on: Boolean) {
        val att: SetAtt = (binding.siid to binding.piid) to on
        sessionFor(user).deviceClient
            .set(binding.device, arrayOf<SetAtt>(att))
            .getOrThrow()
    }

    private fun Any?.asPowerOn(): Boolean? = when (this) {
        is Boolean -> this
        is Number -> toInt() != 0
        is String -> when (lowercase()) {
            "true", "1", "on" -> true
            "false", "0", "off" -> false
            else -> null
        }
        else -> null
    }

    private fun findPowerAtt(spec: SpecAtt): PowerAtt {
        var best: Pair<Int, Int>? = null
        var bestScore = Int.MIN_VALUE
        for (service in spec.services) {
            val serviceName = runCatching { service.name }.getOrNull().orEmpty()
            for (property in service.properties.orEmpty()) {
                val propertyName = runCatching { property.name }.getOrNull().orEmpty()
                val isOn = propertyName == "on" || property.type.contains(":property:on:")
                if (!isOn) continue
                var score = 0
                if (serviceName == "switch") score += 10
                if (property.type.contains(":property:on:")) score += 5
                if (property.access.contains("write")) score += 3
                if (property.access.contains("read")) score += 3
                if (property.format == "bool") score += 2
                if (score > bestScore) {
                    bestScore = score
                    best = service.iid to property.iid
                }
            }
        }
        return best?.let { PowerAtt(it.first, it.second, resolved = true) }
            ?: PowerAtt(DEFAULT_SIID, DEFAULT_PIID, resolved = true)
    }

    /**
     * Runs [block] with [user]; when the service token has expired it is
     * renewed once and the block is retried with the refreshed user.
     */
    private suspend fun <T> withAuthRetry(
        user: MiotUser,
        block: suspend (MiotUser) -> T,
    ): Result<AuthResult<T>> {
        try {
            return Result.success(AuthResult(user, block(user)))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            if (!e.isAuthFailure()) return Result.failure(e)
            val renewal = renew(user)
            if (renewal.isFailure) {
                return Result.failure(renewal.exceptionOrNull()!!)
            }
            val refreshed = renewal.getOrThrow()
            return try {
                Result.success(AuthResult(refreshed, block(refreshed)))
            } catch (retry: CancellationException) {
                throw retry
            } catch (retry: Throwable) {
                Result.failure(retry)
            }
        }
    }

    private suspend fun fetchDevices(user: MiotUser): DeviceLoad {
        val client = sessionFor(user)
        val homeResult = client.homeClient.getHomes().getOrThrow().result
        val homes = (homeResult.homes + homeResult.shareHomes.orEmpty())
            .distinctBy { it.id }
            .mapNotNull { home -> home.id.toLongOrNull()?.let { home to it } }

        val responses = coroutineScope {
            homes.map { (home, homeId) ->
                async { Triple(home, homeId, client.homeClient.getDevices(homeId, home.uid)) }
            }.awaitAll()
        }

        val devices = ArrayList<HomeDevice>()
        val seen = HashSet<String>()
        var successCount = 0
        var failedHomes = 0
        var lastError: Throwable? = null

        for ((home, homeId, result) in responses) {
            result.onSuccess { response ->
                successCount++
                response.result.deviceInfo.orEmpty().forEach { device ->
                    if (seen.add(device.did)) {
                        devices.add(HomeDevice(homeId, home.uid, home.name, device))
                    }
                }
            }.onFailure { error ->
                failedHomes++
                lastError = error
            }
        }
        if (homes.isNotEmpty() && successCount == 0) {
            throw lastError ?: IllegalStateException("no devices loaded")
        }
        return DeviceLoad(devices, failedHomes)
    }

    /**
     * Exchanges the stored passToken for a fresh serviceToken.
     *
     * If Xiaomi rejects the passToken the session is dead and only a new QR
     * login can fix it, so the failure is reported as an auth error. Network
     * failures are passed through untouched: being offline must not lose
     * the login.
     */
    private suspend fun renew(user: MiotUser): Result<MiotUser> = renewLock.withLock {
        try {
            val refreshed = loginProvider.refreshServiceToken(user).getOrThrow()
            close()
            Result.success(refreshed)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Result.failure(if (e.isNetworkFailure()) e else MiotAuthException.tokenExpired(e))
        }
    }

    fun close() {
        synchronized(sessionLock) {
            session?.close()
            session = null
            sessionUserId = null
        }
    }

    private fun sessionFor(user: MiotUser): MiotClientSession = synchronized(sessionLock) {
        val cached = session
        if (cached != null && sessionUserId == user.userId) return cached
        cached?.close()
        MiotClientSessionImpl(user).also {
            session = it
            sessionUserId = user.userId
        }
    }

    private companion object {
        const val DEFAULT_SIID = 2
        const val DEFAULT_PIID = 1
    }
}
