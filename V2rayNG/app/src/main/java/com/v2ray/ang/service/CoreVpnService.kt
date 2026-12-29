package com.v2ray.ang.service

import android.annotation.SuppressLint
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Network
import android.net.ProxyInfo
import android.net.VpnService
import android.os.ParcelFileDescriptor
import android.os.StrictMode
import com.v2ray.ang.AppConfig
import com.v2ray.ang.AppConfig.LOOPBACK
import com.v2ray.ang.BuildConfig
import com.v2ray.ang.contracts.ServiceControl
import com.v2ray.ang.contracts.Tun2SocksControl
import com.v2ray.ang.core.CoreServiceManager
import com.v2ray.ang.handler.AppLocaleManager
import com.v2ray.ang.handler.MmkvManager
import com.v2ray.ang.handler.NotificationManager
import com.v2ray.ang.handler.SettingsManager
import com.v2ray.ang.helper.MessageHelper
import com.v2ray.ang.root.RootLanSharing
import com.v2ray.ang.util.LogUtil
import com.v2ray.ang.util.Utils
import java.lang.ref.SoftReference
import java.util.concurrent.atomic.AtomicBoolean

@SuppressLint("VpnServicePolicy")
class CoreVpnService : VpnService(), ServiceControl {
    private lateinit var mInterface: ParcelFileDescriptor
    private var isRunning = false
    private var tun2SocksService: Tun2SocksControl? = null
    private val isStartingLock = AtomicBoolean(false)
    // SaeidPG 2.4.9-Spg9: guards the tun descriptor against a double close and lets onDestroy close it
    // even when a failed teardown step had already set isRunning = false.
    private var interfaceClosed = false

    override fun onCreate() {
        super.onCreate()
        LogUtil.i(AppConfig.TAG, "StartCore-VPN: Service created")
        val policy = StrictMode.ThreadPolicy.Builder().permitAll().build()
        StrictMode.setThreadPolicy(policy)
        CoreServiceManager.serviceControl = SoftReference(this)
    }

    override fun onRevoke() {
        LogUtil.w(AppConfig.TAG, "StartCore-VPN: Permission revoked")
        stopAllService()
    }

//    override fun onLowMemory() {
//        stopV2Ray()
//        super.onLowMemory()
//    }

    override fun onDestroy() {
        super.onDestroy()
        LogUtil.i(AppConfig.TAG, "StartCore-VPN: Service destroyed")

        // SaeidPG 2.4.9-Spg9: the interface is ALWAYS closed when the service is destroyed, not only
        // when isRunning is still true. A teardown step that failed after isRunning = false used to
        // leave the tun open, which kept the VPN key icon up and blackholed the phone's internet.
        if (isRunning) {
            // The interface is not all that would outlive the service then: tun2socks, Xray and the
            // Aether core run on in this process, as the other two services stop them in onDestroy.
            // The service is going down already, so this is the teardown without stopSelf().
            stopAllService(isForced = false)
        }
        closeVpnInterface("onDestroy")

        unlockStart()
        runCatching { NotificationManager.cancelNotification() }.onFailure {
            LogUtil.e(AppConfig.TAG, "StartCore-VPN: cancelling the notification on destroy failed", it)
        }
    }

    /** Closes the tun descriptor once; a repeated call (stop + onDestroy) is a no-op. */
    private fun closeVpnInterface(reason: String) {
        if (interfaceClosed || !::mInterface.isInitialized) return
        interfaceClosed = true
        try {
            mInterface.close()
            LogUtil.i(AppConfig.TAG, "StartCore-VPN: VPN interface closed ($reason)")
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "StartCore-VPN: Failed to close interface ($reason)", e)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        NotificationManager.ensureForeground()
        // Always-on VPN restarts from OS deliver intent.action == SERVICE_INTERFACE or null intent.
        // Reset any stuck start lock left by a killed process to allow setupVpnService() to run.
        val isSystemVpnStart = intent == null || intent.action == SERVICE_INTERFACE
        if (isSystemVpnStart) {
            unlockStart()
        }
        if (!tryLockStart()) {
            LogUtil.w(AppConfig.TAG, "StartCore-VPN: Start already in progress")
            return START_NOT_STICKY
        }
        LogUtil.i(AppConfig.TAG, "StartCore-VPN: Service command received, systemVpnStart=$isSystemVpnStart")
        if (!setupVpnService()) {
            unlockStart()
            // Stop service if setup fails to avoid infinite restart loops (START_STICKY)
            stopSelf()
            return START_NOT_STICKY
        }
        startService()
        return START_STICKY
    }

    override fun getService(): Service {
        return this
    }

    override fun startService() {
        if (!::mInterface.isInitialized) {
            LogUtil.e(AppConfig.TAG, "StartCore-VPN: Interface not initialized")
            return
        }
        if (!CoreServiceManager.startCoreLoop(mInterface)) {
            LogUtil.e(AppConfig.TAG, "StartCore-VPN: Failed to start core loop")
            stopAllService()
            return
        }
        // tun2socks sets itself up on its own thread while Xray starts and ends without a word when
        // that fails. This one look, at the end of the start, is what tells; nothing looks again.
        if (!Tun2SocksControl.startMayGoOn(tun2SocksService) { it.isTun2SocksRunning() }) {
            failTun2Socks("gave up while setting itself up")
            return
        }

        // Start LAN sharing if enabled in settings
        RootLanSharing.startClientSharing(this)
    }

    override fun stopService() {
        stopAllService(true)
    }

    override fun vpnProtect(socket: Int): Boolean {
        return protect(socket)
    }

    override fun setUnderlyingNetworks(networks: Array<Network>?): Boolean {
        return super<VpnService>.setUnderlyingNetworks(networks)
    }

    /**
     * SaeidPG 2.4.9-Spg8: fail-closed in-place reload for Own List / routing / config changes. The
     * tun fd ([mInterface]) is kept open untouched; only the core restarts on it, so packets keep
     * going into the open tun (held/dropped) and can never escape raw during the reload.
     */
    override fun reloadInPlace(): Boolean {
        if (!isRunning || !::mInterface.isInitialized) return false
        return CoreServiceManager.reloadCoreInPlace("service control")
    }

    /**
     * SaeidPG 2.4.9-Spg8: zero-leak per-app TUN rebuild.
     *
     * Order matters and is enforced here:
     *  1. build and [Builder.establish] the NEW interface while the old one is still open (the VPN
     *     stays active; Android atomically swaps the interface to the new fd);
     *  2. restart the core on the new fd;
     *  3. only then close the old fd.
     * The old interface is never closed before the new one is ready. If step 1 fails, nothing is
     * touched (old interface + core keep running).
     */
    @Synchronized
    override fun rebuildVpnInterfaceAtomically(): Boolean {
        if (!isRunning || !::mInterface.isInitialized) return false
        val ipv6 = MmkvManager.decodeSettingsBool(AppConfig.PREF_IPV6_ENABLED, AppConfig.DEFAULT_IPV6_ENABLED)
        fun establishFresh(useIpv6: Boolean): ParcelFileDescriptor {
            val builder = Builder()
            configureNetworkSettings(builder, useIpv6)
            configurePerAppProxy(builder)
            configurePlatformFeatures(builder)
            return builder.establish()!!
        }
        val fresh: ParcelFileDescriptor = try {
            try {
                establishFresh(ipv6)
            } catch (e: Exception) {
                LogUtil.w(AppConfig.TAG, "StartCore-VPN: per-app rebuild establish with IPv6 failed, retrying without it, guid=${MmkvManager.getSelectServer()}", e)
                if (!ipv6) throw e
                establishFresh(false)
            }
        } catch (e: Exception) {
            // Old interface and core are untouched: fail closed on the existing tunnel.
            LogUtil.e(AppConfig.TAG, "StartCore-VPN: per-app rebuild could not establish the new interface; keeping the old one, guid=${MmkvManager.getSelectServer()}", e)
            return false
        }
        val old = mInterface
        // New interface is live now; old fd stays open until the core has been restarted on the new one.
        mInterface = fresh
        interfaceClosed = false
        isRunning = true
        if (SettingsManager.isUsingHevTun()) {
            try {
                tun2SocksService?.stopTun2Socks()
            } catch (e: Exception) {
                LogUtil.w(AppConfig.TAG, "StartCore-VPN: stopping tun2socks for per-app rebuild failed", e)
            }
            runTun2socks()
        }
        val restarted = CoreServiceManager.reloadOnNewVpnInterface(this, fresh, null)
        // Close the old descriptor only after the new interface is ready and the core was retried on it.
        runCatching { old.close() }
        return restarted
    }

    override fun attachBaseContext(newBase: Context?) {
        val context = newBase?.let(AppLocaleManager::localizedContext)
        super.attachBaseContext(context)
    }

    /**
     * Sets up the VPN service.
     * Prepares the VPN and configures it if preparation is successful.
     */
    private fun setupVpnService(): Boolean {
        val prepare = prepare(this)
        if (prepare != null) {
            LogUtil.e(AppConfig.TAG, "StartCore-VPN: Permission not granted")
            return false
        }

        if (configureVpnService() != true) {
            LogUtil.e(AppConfig.TAG, "StartCore-VPN: Configuration failed")
            return false
        }

        if (!runTun2socks()) {
            failTun2Socks("could not be started")
            return false
        }
        return true
    }

    /**
     * Ends a start whose tun2socks is not there. The interface is up by then and takes every packet
     * of the device, so a start that went on would leave Xray, the Aether core and the main screen
     * connected over a tunnel nothing reads.
     */
    private fun failTun2Socks(what: String) {
        LogUtil.e(AppConfig.TAG, "StartCore-VPN: tun2socks $what, stopping the service, guid=${MmkvManager.getSelectServer()}")
        MessageHelper.sendMsg2UI(this, AppConfig.MSG_STATE_START_FAILURE, "")
        stopAllService()
    }

    /**
     * Configures the VPN service.
     * @return True if the VPN service was configured successfully, false otherwise.
     */
    private fun configureVpnService(): Boolean {
        // PattNG: the builder's set-up from the settings sits in the try too, so that a setting the builder refuses, or
        // one that cannot be read, ends the start like a failed establish rather than escaping onStartCommand and
        // ending the process.
        try {
            val ipv6 = MmkvManager.decodeSettingsBool(AppConfig.PREF_IPV6_ENABLED, AppConfig.DEFAULT_IPV6_ENABLED)
            val builder = Builder()

            // Configure network settings (addresses, routing and DNS)
            configureNetworkSettings(builder, ipv6)

            // Configure app-specific settings (session name and per-app proxy)
            configurePerAppProxy(builder)

            // Close the old interface since the parameters have been changed
            runCatching { closeVpnInterface("reconfigure") }.onFailure {
                LogUtil.w(AppConfig.TAG, "StartCore-VPN: closing the old VPN interface failed, guid=${MmkvManager.getSelectServer()}", it)
            }

            // Configure platform-specific features
            configurePlatformFeatures(builder)

            // Create a new interface using the builder and save the parameters
            mInterface = establishFallingBackToIpv4(ipv6, { builder.establish()!! }, ::establishWithoutIpv6) { e ->
                LogUtil.w(AppConfig.TAG, "StartCore-VPN: establishing the VPN interface with IPv6 failed, trying without IPv6, guid=${MmkvManager.getSelectServer()}", e)
            }
            interfaceClosed = false
            isRunning = true
            return true
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "StartCore-VPN: setting up the VPN interface failed, guid=${MmkvManager.getSelectServer()}", e)
            stopAllService()
        }
        return false
    }

    /**
     * The VPN interface once more, without IPv6, for a kernel that refuses it ([establishFallingBackToIpv4]).
     */
    private fun establishWithoutIpv6(): ParcelFileDescriptor {
        val builder = Builder()
        configureNetworkSettings(builder, ipv6 = false)
        configurePerAppProxy(builder)
        configurePlatformFeatures(builder)
        return builder.establish()!!
    }

    /**
     * Configures the basic network settings for the VPN.
     * This includes IP addresses, routing rules, and DNS servers.
     *
     * @param builder The VPN Builder to configure
     * @param ipv6 Whether the interface takes the IPv6 address, routes and DNS servers ([addVpnDnsServers])
     */
    private fun configureNetworkSettings(builder: Builder, ipv6: Boolean) {
        val vpnConfig = SettingsManager.getCurrentVpnInterfaceAddressConfig()
        val bypassLan = SettingsManager.routingRulesetsBypassLan()

        // Configure IPv4 settings
        builder.setMtu(SettingsManager.getVpnMtu())
        builder.addAddress(vpnConfig.ipv4Client, 30)

        // Configure routing rules (see vpnRoutes: no allowBypass() — every public IPv4 and,
        // with IPv6 on, every global IPv6 address is captured by the VPN interface)
        val routePlan = vpnRoutes(ipv6, bypassLan)
        routePlan.ipv4Routes.forEach { (address, prefix) -> builder.addRoute(address, prefix) }

        // Configure IPv6 if enabled: ::/0 (or 2000::/3 with LAN bypass) goes into the TUN, so
        // IPv6 can never leak out of the tunnel.
        if (ipv6) {
            builder.addAddress(vpnConfig.ipv6Client, 126)
        }
        routePlan.ipv6Routes.forEach { (address, prefix) -> builder.addRoute(address, prefix) }

        // Configure DNS servers
        //if (MmkvManager.decodeSettingsBool(AppConfig.PREF_LOCAL_DNS_ENABLED) == true) {
        //  builder.addDnsServer(PRIVATE_VLAN4_ROUTER)
        //} else {
        addVpnDnsServers(SettingsManager.getVpnDnsServers(), ipv6, { builder.addDnsServer(it) }) { server, e ->
            LogUtil.w(AppConfig.TAG, "StartCore-VPN: skipping the VPN DNS server $server, which Android refuses, guid=${MmkvManager.getSelectServer()}", e)
        }

        //builder.setSession(V2RayServiceManager.getRunningServerName())
    }

    /**
     * Configures the VPN's metering and HTTP proxy.
     *
     * @param builder The VPN Builder to configure
     */
    private fun configurePlatformFeatures(builder: Builder) {
        builder.setMetered(false)
        if (SettingsManager.isAppendingHttpProxy()) {
            builder.setHttpProxy(ProxyInfo.buildDirectProxy(LOOPBACK, SettingsManager.getHttpPort()))
        }
    }

    /**
     * Configures per-app proxy rules for the VPN builder.
     *
     * - If per-app proxy is not enabled, disallow the VPN service's own package.
     * - If no apps are selected, disallow the VPN service's own package.
     * - If bypass mode is enabled, disallow all selected apps (including self).
     * - If proxy mode is enabled, only allow the selected apps (excluding self).
     *
     * @param builder The VPN Builder to configure.
     */
    private fun configurePerAppProxy(builder: Builder) {
        val policy = vpnAppPolicy(
            selfPackageName = BuildConfig.APPLICATION_ID,
            perAppProxy = MmkvManager.decodeSettingsBool(AppConfig.PREF_PER_APP_PROXY),
            selectedApps = MmkvManager.decodeSettingsStringSet(AppConfig.PREF_PER_APP_PROXY_SET),
            bypassApps = MmkvManager.decodeSettingsBool(AppConfig.PREF_BYPASS_APPS),
        )
        policy.disallowed.forEach {
            try {
                builder.addDisallowedApplication(it)
            } catch (e: PackageManager.NameNotFoundException) {
                LogUtil.e(AppConfig.TAG, "StartCore-VPN: Failed to configure app", e)
            }
        }
        policy.allowed.forEach {
            try {
                builder.addAllowedApplication(it)
            } catch (e: PackageManager.NameNotFoundException) {
                LogUtil.e(AppConfig.TAG, "StartCore-VPN: Failed to configure app", e)
            }
        }
    }

    /**
     * Runs the tun2socks process.
     * Starts the tun2socks process with the appropriate parameters.
     */
    private fun runTun2socks(): Boolean {
        if (SettingsManager.isUsingHevTun()) {
            tun2SocksService = TProxyService(
                context = applicationContext,
                vpnInterface = mInterface,
                isRunningProvider = { isRunning },
                restartCallback = { runTun2socks() }
            )
        } else {
            tun2SocksService = null
        }

        return Tun2SocksControl.startMayGoOn(tun2SocksService) { it.startTun2Socks() }
    }

    private fun stopAllService(isForced: Boolean = true) {
//        val configName = defaultDPreference.getPrefString(PREF_CURR_CONFIG_GUID, "")
//        val emptyInfo = VpnNetworkInfo()
//        val info = loadVpnNetworkInfo(configName, emptyInfo)!! + (lastNetworkInfo ?: emptyInfo)
//        saveVpnNetworkInfo(configName, info)
        unlockStart()
        isRunning = false

        // SaeidPG 2.4.9-Spg9: every teardown step is isolated so a failure in one can never skip the
        // rest; the tun fd is closed in every path (the VPN key icon can no longer stay up with
        // nothing carrying traffic — dead internet).
        runCatching { tun2SocksService?.stopTun2Socks() }.onFailure {
            LogUtil.e(AppConfig.TAG, "StartCore-VPN: stopping tun2socks failed", it)
        }
        tun2SocksService = null

        runCatching { RootLanSharing.stopClientSharing(this) }.onFailure {
            LogUtil.e(AppConfig.TAG, "StartCore-VPN: stopping LAN sharing failed", it)
        }

        runCatching { CoreServiceManager.stopCoreLoop() }.onFailure {
            LogUtil.e(AppConfig.TAG, "StartCore-VPN: stopping the core loop failed", it)
        }

        if (isForced) {
            //stopSelf has to be called ahead of mInterface.close(). otherwise v2ray core cannot be stooped
            //It's strage but true.
            //This can be verified by putting stopself() behind and call stopLoop and startLoop
            //in a row for several times. You will find that later created v2ray core report port in use
            //which means the first v2ray core somehow failed to stop and release the port.
            runCatching { stopSelf() }.onFailure {
                LogUtil.e(AppConfig.TAG, "StartCore-VPN: stopSelf failed", it)
            }

            // Add a small delay to allow the async core stop operation to complete
            // before closing the VPN interface, preventing a race condition that can
            // leave the VPN icon in the status bar after stopping the service.
            try {
                Thread.sleep(100)
            } catch (e: InterruptedException) {
                LogUtil.w(AppConfig.TAG, "StartCore-VPN: Sleep interrupted", e)
                Thread.currentThread().interrupt()
            }
        }
        // Close ALWAYS (stop and destroy paths); the guard makes a repeated call harmless.
        closeVpnInterface(if (isForced) "stop" else "destroy")
    }

    fun tryLockStart(): Boolean {
        LogUtil.w(AppConfig.TAG, "StartCore-VPN: tryLockStart: ${isStartingLock.get()}")
        return isStartingLock.compareAndSet(false, true)
    }

    fun unlockStart() {
        isStartingLock.set(false)
        LogUtil.w(AppConfig.TAG, "StartCore-VPN: unlockStart")
    }
}

/**
 * PattNG: establishes the VPN interface through [establish], and when that fails while the interface takes IPv6,
 * once more through [establishWithoutIpv6]: a kernel with IPv6 turned off refuses the IPv6 address, and the VPN
 * then runs on IPv4 alone, its DNS servers included ([addVpnDnsServers]), which blocks IPv6 for the apps it covers.
 * A failure without IPv6 stays a failure. Needed for as long as the interface takes IPv6 by default.
 */
internal fun <T> establishFallingBackToIpv4(
    ipv6: Boolean,
    establish: () -> T,
    establishWithoutIpv6: () -> T,
    onIpv6Refused: (Exception) -> Unit,
): T {
    if (!ipv6) {
        return establish()
    }
    return try {
        establish()
    } catch (e: Exception) {
        onIpv6Refused(e)
        establishWithoutIpv6()
    }
}

/**
 * PattNG: adds the VPN interface's DNS servers, the addresses among [servers], through [add], which is
 * VpnService.Builder.addDnsServer: it refuses a loopback or wildcard (0.0.0.0, ::) address, or one it cannot read,
 * with an IllegalArgumentException, and such a server is skipped ([onRefused]) rather than ending the start. On an
 * interface without [ipv6], whether the user turned it off or the kernel refused it, IPv6 ones are left out: a DNS
 * server allows its address family on the VPN (addDnsServer, allowFamily), so Android would leave the VPN's IPv6
 * unblocked, and IPv6 would go around the VPN. When the servers given leave none, or none were given to an interface
 * without IPv6, [AppConfig.DNS_VPN], as the default network's servers would be used otherwise; none given with IPv6
 * stays none. Returns the servers added.
 */
internal fun addVpnDnsServers(
    servers: List<String>,
    ipv6: Boolean,
    add: (String) -> Unit,
    onRefused: (String, IllegalArgumentException) -> Unit,
): List<String> {
    val added = servers.filter { Utils.isPureIpAddress(it) && (ipv6 || !it.contains(':')) }.filter {
        try {
            add(it)
            true
        } catch (e: IllegalArgumentException) {
            onRefused(it, e)
            false
        }
    }
    if (added.isNotEmpty() || (ipv6 && servers.isEmpty())) {
        return added
    }
    add(AppConfig.DNS_VPN)
    return listOf(AppConfig.DNS_VPN)
}


/**
 * SaeidPG: the routes the VPN interface takes. Pure and testable so the leak
 * invariants stay guarded:
 *  - IPv4: every public address (the complement of LAN, [bypassLan]) or 0.0.0.0/0;
 *  - IPv6 (on by default): every global unicast address (::/0, or 2000::/3 with
 *    LAN bypass) goes into the TUN. With IPv6 turned off the VPN network carries
 *    no IPv6 at all, so apps cannot reach raw carrier IPv6 outside the tunnel.
 * The builder never calls allowBypass().
 */
internal data class VpnRoutePlan(
    val ipv4Routes: List<Pair<String, Int>>,
    val ipv6Routes: List<Pair<String, Int>>,
)

internal fun vpnRoutes(
    ipv6: Boolean,
    bypassLan: Boolean,
    routedIpList: List<String> = AppConfig.ROUTED_IP_LIST,
): VpnRoutePlan {
    val ipv4 = if (bypassLan) {
        routedIpList.mapNotNull { entry ->
            val parts = entry.split('/')
            val prefix = parts.getOrNull(1)?.toIntOrNull() ?: return@mapNotNull null
            parts[0] to prefix
        }
    } else {
        listOf("0.0.0.0" to 0)
    }
    val ipv6Routes = when {
        !ipv6 -> emptyList()
        bypassLan -> listOf("2000::" to 3) // all global unicast IPv6
        else -> listOf("::" to 0)
    }
    return VpnRoutePlan(ipv4, ipv6Routes)
}

/**
 * SaeidPG: which apps the VPN covers. By default only our own package
 * ([selfPackageName], com.saeid.saeidpg) is excluded so the core's own sockets
 * do not loop back into the TUN, while every other app stays inside the tunnel.
 * With per-app proxy on: in bypass mode the selected apps (plus self) are
 * excluded; in proxy mode only the selected apps (self excluded) are carried.
 */
internal data class VpnAppPolicy(
    val allowed: List<String>,
    val disallowed: List<String>,
)

internal fun vpnAppPolicy(
    selfPackageName: String,
    perAppProxy: Boolean,
    selectedApps: Set<String>?,
    bypassApps: Boolean,
): VpnAppPolicy {
    if (!perAppProxy || selectedApps.isNullOrEmpty()) {
        return VpnAppPolicy(allowed = emptyList(), disallowed = listOf(selfPackageName))
    }
    val apps = selectedApps.toMutableSet()
    if (bypassApps) apps.add(selfPackageName) else apps.remove(selfPackageName)
    return if (bypassApps) {
        VpnAppPolicy(allowed = emptyList(), disallowed = apps.toList())
    } else {
        VpnAppPolicy(allowed = apps.toList(), disallowed = listOf(selfPackageName))
    }
}
