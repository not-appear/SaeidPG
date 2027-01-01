package com.v2ray.ang.ui.mobile.main

import android.graphics.Bitmap
import com.v2ray.ang.dto.ConnectionTestResult
import com.v2ray.ang.dto.GroupMapItem
import com.v2ray.ang.dto.LocateTarget
import com.v2ray.ang.dto.RealPingResult
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.handler.NetworkMemoryHint
import com.v2ray.ang.handler.NetworkMemoryHistoryEntry
import java.util.UUID

/** Locale-neutral state formatted only when it reaches the main UI. */
sealed interface MainStatus {
    data object Disconnected : MainStatus
    data object Connected : MainStatus

    /** Running, but the profile is still bringing its tunnel up; the daemon supplies the text. */
    data class Connecting(val message: String) : MainStatus
    data object Testing : MainStatus
    data class TestProgress(val progress: String) : MainStatus
    data class ConnectionTest(val result: ConnectionTestResult) : MainStatus
}

/**
 * Main UI state
 */
data class MainUiState(
    val groups: List<GroupMapItem> = emptyList(),
    val selectedGroupId: String = "",
    val selectedGuid: String? = null,
    /**
     * SaeidPG: the selected config's name and its subscription's name, for the
     * always-visible active-config bar. The selected config may live in a group
     * other than the one on screen, where its blue checkmark cannot be seen, so
     * the bar names it from here; null when nothing is selected.
     */
    val selectedServerRemarks: String? = null,
    val selectedSubscriptionRemarks: String? = null,
    /**
     * SaeidPG 2.4.9-Spg12: the config that last connected cleanly on this network type (Wi-Fi / Mobile), when it is
     * not the selected one and the hint is on — shown as a subtle chip under the active-config bar. A hint only:
     * nothing is switched automatically.
     */
    val networkMemoryHint: NetworkMemoryHint? = null,
    /**
     * SaeidPG 2.4.9-Spg13: the Network Memory history for the clock button beside the hint chip — the last successful
     * connections, newest first, each marked with whether its config is still in the server list. A removed config's
     * record stays visible, shown disabled.
     */
    val networkHistory: List<NetworkHistoryItem> = emptyList(),
    /**
     * SaeidPG: the favorite (starred) configs' guids in starred order, for the
     * star on each row and the Favorites tab's count. The configs themselves
     * stay in their own groups; Favorites is a virtual view of these guids.
     */
    val favoriteGuids: List<String> = emptyList(),
    val isRunning: Boolean = false,
    val isTesting: Boolean = false,
    val status: MainStatus = MainStatus.Disconnected,
    val searchQuery: String = "",
    val locateTarget: LocateTarget? = null,
    val confirmRemove: Boolean = false,
    val doubleColumnDisplay: Boolean = false,
    val shareQRCodeBitmap: Bitmap? = null,
    /**
     * PattNG: a move of a profile the storage refused, still to be told, by a number of its own, so that a refusal set
     * again right after the last one was told is told too; null when none, see [MainAction.MoveRefusalShown].
     */
    val moveRefusal: Int? = null,
    /** SaeidPG: the config whose Cloudflare dialMode preset dialog is open; null when closed. */
    val cloudflareTarget: CloudflareDialogTarget? = null
)

/** SaeidPG: the config whose Cloudflare dialMode preset dialog is open. */
data class CloudflareDialogTarget(val guid: String, val profile: ProfileItem)

/**
 * SaeidPG 2.4.9-Spg13: one row of the Network history dialog — a successful connection and whether its config is
 * still in the server list ([available] false: shown disabled with a "no longer in the list" label).
 */
data class NetworkHistoryItem(
    val entry: NetworkMemoryHistoryEntry,
    val available: Boolean,
)

/**
 * All possible user interaction intents
 */
sealed interface MainAction {
    data object Initialize : MainAction

    /** The screen became visible: what it shows of the service may be out of date. */
    data object RefreshServiceState : MainAction
    data object RefreshGroups : MainAction
    data object ToggleService : MainAction
    data object TestCurrentServer : MainAction
    data object TestAllServers : MainAction
    data object TestRealAllServers : MainAction

    /** SaeidPG: stop the running delay test, keeping partial results. */
    data object StopTest : MainAction

    /** SaeidPG: health-score the group, real-test the best, connect to the winner. */
    data object SmartSelect : MainAction

    /** SaeidPG: cycle the Iran preset mode own → iran → global, see IranPreset. */
    data object ToggleIranPreset : MainAction
    data object RemoveAllServers : MainAction
    data object RemoveDuplicateServers : MainAction
    data object RemoveInvalidServers : MainAction
    data object SortByTestResults : MainAction
    /** SaeidPG: toggle keeping the subscription sorted by speed-test score. */
    data object SortBySpeedScore : MainAction
    data object UpdateSubscriptions : MainAction
    data object ExportAll : MainAction

    data object ImportQRcode : MainAction
    data object ImportClipboard : MainAction
    data object ImportConfigLocal : MainAction
    data class ImportManually(val type: Int) : MainAction
    data object RestartService : MainAction
    data object LocateSelectedServer : MainAction

    data class SelectGroup(val groupId: String) : MainAction
    data class SelectServer(val guid: String) : MainAction

    /** SaeidPG: star or unstar the config [guid] names; see Favorites. */
    data class ToggleFavorite(val guid: String) : MainAction

    /**
     * SaeidPG: the star beside search: into the Favorites view, or back to
     * the group that was on screen before it; see
     * [com.v2ray.ang.vm.MainViewModel.toggleFavoritesView].
     */
    data object ToggleFavoritesView : MainAction
    data class RemoveServer(val guid: String) : MainAction

    /** PattNG: a drag moved the profile [fromGuid] names to where the one [toGuid] names stands in [groupId]. */
    data class MoveServer(val groupId: String, val fromGuid: String, val toGuid: String) : MainAction

    data class EditServer(val guid: String, val profile: ProfileItem) : MainAction
    data class Search(val query: String) : MainAction
    /** SaeidPG: speed-test the config [guid] names, from its row menu. */
    data class SpeedTestServer(val guid: String) : MainAction

    /** SaeidPG: open the speed-test history of the config [guid] names, from its row menu. */
    data class SpeedTestHistoryServer(val guid: String) : MainAction

    /** SaeidPG: open the Auto FinalMask Finder for the config [guid] names. */
    data class FinalMaskFinder(val guid: String) : MainAction

    /** SaeidPG: open the Cloudflare dialMode preset dialog for the config [guid] names. */
    data class CloudflareDialMode(val guid: String, val profile: ProfileItem) : MainAction

    /** SaeidPG: close the Cloudflare dialMode preset dialog. */
    data object DismissCloudflareDialog : MainAction

    /** SaeidPG 2.4.9-Spg13: empty the Network Memory history (the per-network hints stay untouched). */
    data object ClearNetworkMemoryHistory : MainAction

    /**
     * SaeidPG 2.4.9-Spg17: the Wi-Fi name (SSID) the user chose to reveal from the network history dialog — saved
     * onto the Wi-Fi records that had no name yet. Never connects or disconnects anything.
     */
    data class SaveWifiName(val ssid: String) : MainAction

    /** SaeidPG: apply the chosen Cloudflare dialMode preset (or turn it off) to [guid]. */
    data class SetCloudflareDialMode(
        val guid: String,
        val enabled: Boolean,
        val mode: String,
        val ipv6: String?,
        val ipv4: String? = null,
        val domain: String? = null,
    ) : MainAction

    /** SaeidPG 2.4.9-Spg8: per-config clean-IP auto-rotate set from the config's dialMode dialog. */
    data class SetCloudflareAutoRotate(
        val guid: String,
        val enabled: Boolean,
        val mode: String,
        val intervalMinutes: Int,
    ) : MainAction
    data class ShareQRCode(val guid: String) : MainAction
    data class ShareClipboard(val guid: String) : MainAction
    data class ShareFullContent(val guid: String) : MainAction
    data object DismissQRCodeDialog : MainAction

    /** PattNG: the Donate dialog's copy button of [address], one of AppConfig.DONATION_WALLETS. */
    data class CopyDonationAddress(val address: String) : MainAction
    /** PattNG: the Donate dialog's link of the author's ID, AppConfig.AUTHOR_TELEGRAM_URL. */
    data object OpenAuthorTelegram : MainAction

    data class ImportBatchConfig(val configText: String) : MainAction

    data class LocateHandled(val target: LocateTarget) : MainAction
    data object Exit : MainAction

    /** PattNG: the refusal of a move numbered [refusal], see [MainUiState.moveRefusal], was told. */
    data class MoveRefusalShown(val refusal: Int) : MainAction
}

/**
 * Events received from background V2Ray Core and Test services
 */
sealed class MainServiceEvent {
    data object StateRunning : MainServiceEvent()
    data object StateNotRunning : MainServiceEvent()
    data object StateStartSuccess : MainServiceEvent()
    data class StateStartFailure(val message: String? = null) : MainServiceEvent()
    data class StateConnecting(val message: String) : MainServiceEvent()
    data object StateStopSuccess : MainServiceEvent()
    data class MeasureDelayResult(val result: ConnectionTestResult, val requestId: String) : MainServiceEvent()
    data class MeasureDelayCancelled(val requestId: String) : MainServiceEvent()
    data class MeasureConfigSuccess(val result: RealPingResult, val requestId: String) : MainServiceEvent()
    data class MeasureConfigNotify(val progress: String, val requestId: String) : MainServiceEvent()
    data class MeasureConfigFinish(val requestId: String) : MainServiceEvent()
    data class MeasureConfigCancelled(val requestId: String) : MainServiceEvent()
    data object SubUpdateFinish : MainServiceEvent()

    /** Servers, subscriptions or test results changed away from this screen. */
    data object ServersChanged : MainServiceEvent()

    companion object {

        /**
         * What the outcome of a state query means. A service that [acknowledged] the query reports
         * its state with an event of its own, so nothing is added; a query nobody acknowledged found
         * no service, whatever the screen was told last, and that is the state.
         */
        fun forStateQuery(acknowledged: Boolean): MainServiceEvent? = if (acknowledged) null else StateNotRunning
    }
}

/** Main-thread request ownership; a late reply must not complete a newer test. */
internal class MainTestRequests {
    data class Bulk(val id: String, val groupId: String)

    private var current: String? = null

    // PattNG: the current request whose delay came in while its IP lookup may still answer, see answerCurrent.
    private var answered: String? = null
    var bulk: Bulk? = null
        private set
    val isTesting: Boolean get() = current != null || bulk != null

    fun beginCurrent(): String = UUID.randomUUID().toString().also {
        current = it
        answered = null
    }

    fun completeCurrent(id: String): Boolean {
        if (id != current) return false
        current = null
        return true
    }

    /**
     * PattNG: whether a reply belongs to the current request. The service answers it twice, the delay and then
     * the IP lookup: the first completes the request, the second is taken too, and a reply to any other request
     * is refused.
     */
    fun answerCurrent(id: String): Boolean {
        if (completeCurrent(id)) {
            answered = id
            return true
        }
        return id == answered
    }

    fun invalidateCurrent() {
        current = null
        answered = null
    }

    fun beginBulk(groupId: String): Bulk = Bulk(UUID.randomUUID().toString(), groupId).also { bulk = it }

    fun completeBulk(id: String): Bulk? {
        val request = bulk?.takeIf { it.id == id } ?: return null
        bulk = null
        return request
    }

    fun cancelBulk() {
        bulk = null
    }
}
