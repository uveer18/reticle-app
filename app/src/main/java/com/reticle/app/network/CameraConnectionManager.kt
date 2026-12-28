package com.reticle.app.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSpecifier
import com.reticle.app.diagnostics.DiagnosticLog
import com.reticle.app.model.ConnectionSnapshot
import com.reticle.app.model.ConnectionState
import com.reticle.app.model.LeaseOwner
import com.reticle.app.model.PairingCredentials
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.Inet4Address
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Abstraction over Android [ConnectivityManager] and [WifiManager.MulticastLock]
 * so the network lifecycle state machine is 100% deterministically testable on JVM.
 */
interface PlatformNetworkAdapter {
    fun requestCameraWifi(
        ssid: String,
        password: String,
        timeoutMs: Long,
        callback: PlatformNetworkCallback,
    ): PlatformNetworkHandle

    fun unregisterCallback(handle: PlatformNetworkHandle)
    fun bindProcessToNetwork(networkToken: Any?): Boolean
    fun extractLocalIpv4(networkToken: Any): String?
    fun acquireMulticastLock(): Boolean
    fun releaseMulticastLock()
}

interface PlatformNetworkHandle

interface PlatformNetworkCallback {
    fun onAvailable(networkToken: Any)
    fun onLost(networkToken: Any)
    fun onUnavailable()
}

interface ConnectionEventListener {
    fun onNetworkBound(generation: Long, localIpv4: String?)
    fun onNetworkLost(generation: Long)
}

/**
 * Implements Diagram 10 (Network Connection Lifecycle) and Section 7:
 *
 *   DISCONNECTED -> CONNECTING -> BOUND -> LOST / RELEASING -> DISCONNECTED
 *                                  ^        |
 *                                  |        v
 *                                  +--- CONNECTING (only under engine recovery authorization)
 *
 * Invariants:
 * - Explicit monotonic [requestGeneration] rejects all delayed, duplicate, or stale callbacks.
 * - Initial pairing lease is transferred cleanly to the Foreground Service via
 *   [transferLeaseToService] without disconnecting/reconnecting.
 * - Never binds to cellular or requires NET_CAPABILITY_INTERNET.
 * - Releases network binding, callback, and multicast lock exactly once.
 */
class CameraConnectionManager(
    private val adapter: PlatformNetworkAdapter,
    private val diagnosticLog: DiagnosticLog,
) {
    private val lock = Any()
    private val _snapshot = MutableStateFlow(ConnectionSnapshot())
    val snapshot: StateFlow<ConnectionSnapshot> = _snapshot.asStateFlow()

    private var activeGeneration: Long = 0L
    private var activeHandle: PlatformNetworkHandle? = null
    private var boundNetworkToken: Any? = null
    private var activeCredentials: PairingCredentials? = null
    private var inRecoveryAttempt: Boolean = false
    private var multicastHeld: Boolean = false
    private var pendingAttemptLatch: CountDownLatch? = null
    private var listener: ConnectionEventListener? = null

    fun setEventListener(eventListener: ConnectionEventListener?) {
        synchronized(lock) {
            listener = eventListener
        }
    }

    fun hasStoredCredentials(): Boolean = synchronized(lock) { activeCredentials != null }

    fun currentLocalIpv4(): String? = _snapshot.value.localIpv4

    fun isBound(): Boolean = _snapshot.value.state == ConnectionState.BOUND

    /**
     * Begin pairing from DISCONNECTED (or replace a prior abandoned pairing).
     * Uses Android's native WifiNetworkSpecifier approval dialog.
     */
    fun connectForPairing(
        credentials: PairingCredentials,
        timeoutMs: Long = DEFAULT_CONNECT_TIMEOUT_MS,
    ): Long {
        val gen: Long
        val handleToRelease: PlatformNetworkHandle?
        val hadMulticast: Boolean
        synchronized(lock) {
            val current = _snapshot.value
            if (current.owner == LeaseOwner.SERVICE && current.state != ConnectionState.DISCONNECTED) {
                diagnosticLog.warn(TAG, "Rejected pairing request while foreground service owns active lease")
                return activeGeneration
            }
            handleToRelease = activeHandle
            activeHandle = null
            boundNetworkToken = null
            hadMulticast = multicastHeld
            multicastHeld = false
            pendingAttemptLatch?.countDown()
            pendingAttemptLatch = null

            activeGeneration += 1L
            gen = activeGeneration
            activeCredentials = credentials
            inRecoveryAttempt = false
            _snapshot.value = ConnectionSnapshot(
                state = ConnectionState.CONNECTING,
                generation = gen,
                owner = LeaseOwner.PAIRING,
                ssid = credentials.ssid,
                localIpv4 = null,
                lastError = null,
                awaitingUserApproval = true,
            )
        }

        // Release any previous request outside lock before issuing the new request.
        if (hadMulticast) adapter.releaseMulticastLock()
        if (handleToRelease != null) {
            adapter.bindProcessToNetwork(null)
            adapter.unregisterCallback(handleToRelease)
        }

        diagnosticLog.info(TAG, "Requesting camera Wi-Fi '${credentials.ssid}' (gen=$gen, source=${credentials.source})")
        issuePlatformRequest(gen, credentials, timeoutMs)
        return gen
    }

    /**
     * Transfer an already-BOUND pairing lease to the Foreground Service without
     * disconnecting or reconnecting (Diagram 09 / Diagram 10).
     */
    fun transferLeaseToService(): Boolean {
        synchronized(lock) {
            val current = _snapshot.value
            if (current.state != ConnectionState.BOUND) {
                diagnosticLog.warn(TAG, "Cannot transfer lease to service from state ${current.state}")
                return false
            }
            _snapshot.value = current.copy(owner = LeaseOwner.SERVICE)
            diagnosticLog.info(TAG, "Transferred camera Wi-Fi lease (gen=${current.generation}) to ForegroundService without reconnect")
            return true
        }
    }

    /**
     * Return a healthy BOUND lease from Foreground Service back to PAIRING so the
     * user can configure and start another session without re-pairing, until they
     * explicitly tap Release. If the lease is not BOUND (e.g., LOST), releases it.
     */
    fun returnLeaseToPairingOrRelease(reason: String) {
        val shouldRelease: Boolean
        synchronized(lock) {
            val current = _snapshot.value
            if (current.state == ConnectionState.BOUND && current.owner == LeaseOwner.SERVICE) {
                _snapshot.value = current.copy(owner = LeaseOwner.PAIRING)
                diagnosticLog.info(TAG, "Returned healthy camera Wi-Fi lease (gen=${current.generation}) to PAIRING ($reason)")
                shouldRelease = false
            } else {
                shouldRelease = current.owner == LeaseOwner.SERVICE
            }
        }
        if (shouldRelease) {
            release(reason)
        }
    }

    /**
     * Engine-authorized recovery attempt: transitions LOST -> CONNECTING once
     * and blocks synchronously up to [timeoutMs] on the Python worker thread.
     *
     * Does NOT implement an independent retry loop; Python RecoveryManager owns
     * the 3-attempt / 60-second recovery policy.
     */
    fun attemptRecoveryReconnectBlocking(timeoutMs: Long): Boolean {
        val gen: Long
        val creds: PairingCredentials
        val latch = CountDownLatch(1)
        val oldHandle: PlatformNetworkHandle?

        synchronized(lock) {
            val current = _snapshot.value
            if (current.state == ConnectionState.BOUND) {
                return true
            }
            if (current.state != ConnectionState.LOST) {
                diagnosticLog.warn(TAG, "Recovery reconnect refused in state ${current.state}")
                return false
            }
            creds = activeCredentials ?: run {
                diagnosticLog.warn(TAG, "Recovery reconnect unavailable: no stored camera credentials")
                return false
            }
            oldHandle = activeHandle
            activeHandle = null
            boundNetworkToken = null

            activeGeneration += 1L
            gen = activeGeneration
            inRecoveryAttempt = true
            pendingAttemptLatch = latch
            _snapshot.value = current.copy(
                state = ConnectionState.CONNECTING,
                generation = gen,
                localIpv4 = null,
                lastError = null,
                awaitingUserApproval = true,
            )
        }

        if (oldHandle != null) {
            adapter.bindProcessToNetwork(null)
            adapter.unregisterCallback(oldHandle)
        }

        diagnosticLog.info(TAG, "Engine-authorized Wi-Fi recovery attempt (gen=$gen, ssid='${creds.ssid}')")
        issuePlatformRequest(gen, creds, timeoutMs)

        val completed = try {
            latch.await(timeoutMs + 500L, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }

        synchronized(lock) {
            if (pendingAttemptLatch === latch) {
                pendingAttemptLatch = null
            }
            if (_snapshot.value.generation == gen && _snapshot.value.state == ConnectionState.CONNECTING) {
                // Timed out waiting for callback -> transition CONNECTING -> LOST (Diagram 10).
                val handle = activeHandle
                activeHandle = null
                _snapshot.value = _snapshot.value.copy(
                    state = ConnectionState.LOST,
                    lastError = "Camera Wi-Fi recovery attempt timed out",
                    awaitingUserApproval = false,
                )
                if (handle != null) {
                    adapter.bindProcessToNetwork(null)
                    adapter.unregisterCallback(handle)
                }
                return false
            }
            return completed && _snapshot.value.state == ConnectionState.BOUND
        }
    }

    /**
     * Scoped multicast lock acquisition for SSDP discovery only (Section 7 & 12).
     */
    fun acquireMulticastLock(): Boolean {
        synchronized(lock) {
            if (_snapshot.value.state != ConnectionState.BOUND) return false
            if (multicastHeld) return true
            val ok = adapter.acquireMulticastLock()
            multicastHeld = ok
            if (ok) diagnosticLog.info(TAG, "Acquired scoped Wi-Fi MulticastLock for SSDP")
            return ok
        }
    }

    fun releaseMulticastLock() {
        val shouldRelease: Boolean
        synchronized(lock) {
            shouldRelease = multicastHeld
            multicastHeld = false
        }
        if (shouldRelease) {
            adapter.releaseMulticastLock()
            diagnosticLog.info(TAG, "Released Wi-Fi MulticastLock")
        }
    }

    /**
     * Idempotent, exactly-once teardown: transitions to RELEASING -> DISCONNECTED.
     */
    fun release(reason: String = "released", clearCredentials: Boolean = false) {
        val handleToRelease: PlatformNetworkHandle?
        val hadMulticast: Boolean
        val previousState: ConnectionState
        synchronized(lock) {
            val current = _snapshot.value
            previousState = current.state
            if (previousState == ConnectionState.DISCONNECTED && activeHandle == null) {
                if (clearCredentials) activeCredentials = null
                return
            }
            // Bump generation so any in-flight Android callback becomes stale immediately.
            activeGeneration += 1L
            handleToRelease = activeHandle
            activeHandle = null
            boundNetworkToken = null
            inRecoveryAttempt = false
            hadMulticast = multicastHeld
            multicastHeld = false
            if (clearCredentials) {
                activeCredentials = null
            }
            pendingAttemptLatch?.countDown()
            pendingAttemptLatch = null

            _snapshot.value = current.copy(
                state = ConnectionState.RELEASING,
                generation = activeGeneration,
                awaitingUserApproval = false,
            )
        }

        if (hadMulticast) {
            adapter.releaseMulticastLock()
        }
        adapter.bindProcessToNetwork(null)
        if (handleToRelease != null) {
            adapter.unregisterCallback(handleToRelease)
        }

        synchronized(lock) {
            _snapshot.value = ConnectionSnapshot(
                state = ConnectionState.DISCONNECTED,
                generation = activeGeneration,
                owner = LeaseOwner.NONE,
                ssid = if (clearCredentials) null else activeCredentials?.ssid,
                localIpv4 = null,
                lastError = null,
                awaitingUserApproval = false,
            )
        }
        diagnosticLog.info(TAG, "Released camera network lease from $previousState ($reason)")
    }

    /**
     * User-initiated manual reconnect from the Activity UI during SUSPENDED / AWAITING_USER.
     * Reuses stored credentials and presents Android's legitimate user-visible approval dialog.
     */
    fun reconnectFromUserAction(timeoutMs: Long = DEFAULT_CONNECT_TIMEOUT_MS): Boolean {
        val creds = synchronized(lock) { activeCredentials } ?: return false
        val gen: Long
        val oldHandle: PlatformNetworkHandle?
        synchronized(lock) {
            oldHandle = activeHandle
            activeHandle = null
            boundNetworkToken = null
            activeGeneration += 1L
            gen = activeGeneration
            inRecoveryAttempt = true
            _snapshot.value = _snapshot.value.copy(
                state = ConnectionState.CONNECTING,
                generation = gen,
                localIpv4 = null,
                lastError = null,
                awaitingUserApproval = true,
            )
        }
        if (oldHandle != null) {
            adapter.bindProcessToNetwork(null)
            adapter.unregisterCallback(oldHandle)
        }
        diagnosticLog.info(TAG, "User-authorized reconnect requested from UI (gen=$gen, ssid='${creds.ssid}')")
        issuePlatformRequest(gen, creds, timeoutMs)
        return true
    }

    private fun issuePlatformRequest(gen: Long, credentials: PairingCredentials, timeoutMs: Long) {
        val callback = object : PlatformNetworkCallback {
            override fun onAvailable(networkToken: Any) = handleAvailable(gen, networkToken)
            override fun onLost(networkToken: Any) = handleLost(gen, networkToken)
            override fun onUnavailable() = handleUnavailable(gen)
        }
        val handle = try {
            adapter.requestCameraWifi(credentials.ssid, credentials.password, timeoutMs, callback)
        } catch (t: Throwable) {
            diagnosticLog.error(TAG, "requestCameraWifi threw ${t.javaClass.simpleName}: ${t.message}")
            handleUnavailable(gen, errorMessage = "Wi-Fi request failed: ${t.message}")
            return
        }
        synchronized(lock) {
            if (activeGeneration != gen) {
                // Request was superseded or cancelled before requestNetwork returned.
                adapter.unregisterCallback(handle)
                return
            }
            activeHandle = handle
        }
    }

    private fun handleAvailable(gen: Long, networkToken: Any) {
        val boundOk: Boolean
        val ipv4: String?
        val eventListener: ConnectionEventListener?

        synchronized(lock) {
            if (gen != activeGeneration) {
                diagnosticLog.info(TAG, "Ignored stale onAvailable callback (callbackGen=$gen, activeGen=$activeGeneration)")
                return
            }
            val current = _snapshot.value
            if (current.state == ConnectionState.BOUND && boundNetworkToken == networkToken) {
                diagnosticLog.info(TAG, "Ignored duplicate onAvailable callback for gen=$gen")
                return
            }
            if (current.state != ConnectionState.CONNECTING && current.state != ConnectionState.LOST) {
                diagnosticLog.info(TAG, "Ignored unexpected onAvailable in state ${current.state} (gen=$gen)")
                return
            }
            boundOk = adapter.bindProcessToNetwork(networkToken)
            if (!boundOk) {
                diagnosticLog.error(TAG, "bindProcessToNetwork failed for gen=$gen; refusing fallback routing")
                _snapshot.value = current.copy(
                    state = if (inRecoveryAttempt) ConnectionState.LOST else ConnectionState.RELEASING,
                    lastError = "Failed to bind process sockets to camera Wi-Fi network",
                    awaitingUserApproval = false,
                )
                pendingAttemptLatch?.countDown()
                if (!inRecoveryAttempt) {
                    val h = activeHandle
                    activeHandle = null
                    if (h != null) adapter.unregisterCallback(h)
                    _snapshot.value = ConnectionSnapshot(
                        state = ConnectionState.DISCONNECTED,
                        generation = activeGeneration,
                        lastError = "Failed to bind process sockets to camera Wi-Fi network",
                    )
                }
                return
            }
            ipv4 = adapter.extractLocalIpv4(networkToken)
            boundNetworkToken = networkToken
            inRecoveryAttempt = false
            _snapshot.value = current.copy(
                state = ConnectionState.BOUND,
                generation = gen,
                localIpv4 = ipv4,
                lastError = null,
                awaitingUserApproval = false,
            )
            pendingAttemptLatch?.countDown()
            eventListener = listener
        }

        diagnosticLog.info(TAG, "Bound to camera Wi-Fi (gen=$gen, localIpv4=${ipv4 ?: "unknown"})")
        eventListener?.onNetworkBound(gen, ipv4)
    }

    private fun handleLost(gen: Long, networkToken: Any) {
        val eventListener: ConnectionEventListener?
        val hadMulticast: Boolean
        synchronized(lock) {
            if (gen != activeGeneration) {
                diagnosticLog.info(TAG, "Ignored stale onLost callback (callbackGen=$gen, activeGen=$activeGeneration)")
                return
            }
            val current = _snapshot.value
            if (current.state != ConnectionState.BOUND || (boundNetworkToken != null && boundNetworkToken != networkToken)) {
                diagnosticLog.info(TAG, "Ignored duplicate/non-matching onLost in state ${current.state} (gen=$gen)")
                return
            }
            boundNetworkToken = null
            hadMulticast = multicastHeld
            multicastHeld = false
            _snapshot.value = current.copy(
                state = ConnectionState.LOST,
                localIpv4 = null,
                lastError = "Camera Wi-Fi connection lost",
                awaitingUserApproval = false,
            )
            eventListener = listener
        }

        // Notify Python bridge to gate new sockets & close active pools BEFORE clearing
        // process network binding, narrowing the binding-transition window alongside
        // per-socket camera-interface source-IP binding.
        eventListener?.onNetworkLost(gen)
        adapter.bindProcessToNetwork(null)
        if (hadMulticast) {
            adapter.releaseMulticastLock()
        }
        diagnosticLog.warn(TAG, "Camera Wi-Fi lost (gen=$gen); process unbound and capture admissions gated")
    }

    private fun handleUnavailable(gen: Long, errorMessage: String = "Camera Wi-Fi approval rejected or timed out") {
        val handleToRelease: PlatformNetworkHandle?
        val wasRecovery: Boolean
        synchronized(lock) {
            if (gen != activeGeneration) {
                diagnosticLog.info(TAG, "Ignored stale onUnavailable callback (callbackGen=$gen, activeGen=$activeGeneration)")
                return
            }
            val current = _snapshot.value
            if (current.state != ConnectionState.CONNECTING) {
                diagnosticLog.info(TAG, "Ignored duplicate onUnavailable in state ${current.state} (gen=$gen)")
                return
            }
            wasRecovery = inRecoveryAttempt
            handleToRelease = activeHandle
            activeHandle = null
            boundNetworkToken = null
            pendingAttemptLatch?.countDown()

            if (wasRecovery) {
                // Diagram 10: CONNECTING -> LOST when recovery attempt fails.
                _snapshot.value = current.copy(
                    state = ConnectionState.LOST,
                    localIpv4 = null,
                    lastError = errorMessage,
                    awaitingUserApproval = false,
                )
            } else {
                // Diagram 10: CONNECTING -> RELEASING -> DISCONNECTED on initial rejection/cancel.
                _snapshot.value = current.copy(
                    state = ConnectionState.RELEASING,
                    localIpv4 = null,
                    lastError = errorMessage,
                    awaitingUserApproval = false,
                )
            }
        }

        adapter.bindProcessToNetwork(null)
        if (handleToRelease != null) {
            adapter.unregisterCallback(handleToRelease)
        }

        if (!wasRecovery) {
            synchronized(lock) {
                if (activeGeneration == gen) {
                    _snapshot.value = ConnectionSnapshot(
                        state = ConnectionState.DISCONNECTED,
                        generation = gen,
                        owner = LeaseOwner.NONE,
                        ssid = activeCredentials?.ssid,
                        localIpv4 = null,
                        lastError = errorMessage,
                        awaitingUserApproval = false,
                    )
                }
            }
            diagnosticLog.warn(TAG, "Pairing unavailable (gen=$gen): $errorMessage")
        } else {
            diagnosticLog.warn(TAG, "Recovery Wi-Fi attempt unavailable (gen=$gen): $errorMessage")
        }
    }

    companion object {
        private const val TAG = "ConnectionMgr"
        const val DEFAULT_CONNECT_TIMEOUT_MS = 30_000L
    }
}

/**
 * Real Android ConnectivityManager + WifiManager.MulticastLock adapter.
 */
class AndroidPlatformNetworkAdapter(
    context: Context,
) : PlatformNetworkAdapter {

    private val appContext = context.applicationContext
    private val connectivityManager =
        appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val wifiManager =
        appContext.getSystemService(Context.WIFI_SERVICE) as WifiManager

    private val lock = Any()
    private var multicastLock: WifiManager.MulticastLock? = null

    private data class CallbackHandle(
        val callback: ConnectivityManager.NetworkCallback,
    ) : PlatformNetworkHandle

    override fun requestCameraWifi(
        ssid: String,
        password: String,
        timeoutMs: Long,
        callback: PlatformNetworkCallback,
    ): PlatformNetworkHandle {
        val specifier = WifiNetworkSpecifier.Builder()
            .setSsid(ssid)
            .setWpa2Passphrase(password)
            .build()

        // Local-only camera AP: explicitly remove NET_CAPABILITY_INTERNET so Android
        // never requires internet validation and leaves cellular internet untouched.
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .setNetworkSpecifier(specifier)
            .build()

        val androidCallback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                callback.onAvailable(network)
            }

            override fun onLost(network: Network) {
                callback.onLost(network)
            }

            override fun onUnavailable() {
                callback.onUnavailable()
            }
        }

        connectivityManager.requestNetwork(request, androidCallback, timeoutMs.toInt())
        return CallbackHandle(androidCallback)
    }

    override fun unregisterCallback(handle: PlatformNetworkHandle) {
        val cb = (handle as? CallbackHandle)?.callback ?: return
        try {
            connectivityManager.unregisterNetworkCallback(cb)
        } catch (_: IllegalArgumentException) {
            // Already unregistered.
        }
    }

    override fun bindProcessToNetwork(networkToken: Any?): Boolean {
        val network = networkToken as? Network
        return connectivityManager.bindProcessToNetwork(network)
    }

    override fun extractLocalIpv4(networkToken: Any): String? {
        val network = networkToken as? Network ?: return null
        val linkProps: LinkProperties = connectivityManager.getLinkProperties(network) ?: return null
        return linkProps.linkAddresses
            .mapNotNull { it.address as? Inet4Address }
            .firstOrNull { !it.isLoopbackAddress && !it.isLinkLocalAddress }
            ?.hostAddress
    }

    override fun acquireMulticastLock(): Boolean {
        synchronized(lock) {
            return try {
                val existing = multicastLock
                if (existing != null && existing.isHeld) return true
                val created = wifiManager.createMulticastLock("Reticle:SSDP").apply {
                    setReferenceCounted(false)
                    acquire()
                }
                multicastLock = created
                created.isHeld
            } catch (_: Throwable) {
                false
            }
        }
    }

    override fun releaseMulticastLock() {
        synchronized(lock) {
            val existing = multicastLock
            multicastLock = null
            if (existing != null && existing.isHeld) {
                try {
                    existing.release()
                } catch (_: Throwable) {
                }
            }
        }
    }
}
