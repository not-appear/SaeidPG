package com.v2ray.ang.ui.main

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * SaeidPG 2.4.9-Spg8: subscription updates run immediately without the annoying/dangerous
 * "Update all subscriptions?" confirmation popup, a single-subscription refresh updates ONLY that
 * subscription, and the destructive "Update ALL" action is clearly separated in the menu.
 */
class SubscriptionUpdateImmediateTest {

    private fun source(relativeUnderSrcMain: String): String {
        val candidates = listOf(
            File("src/main/$relativeUnderSrcMain"),
            File("app/src/main/$relativeUnderSrcMain"),
            File("V2rayNG/app/src/main/$relativeUnderSrcMain"),
        )
        return candidates.firstOrNull { it.isFile }?.readText()
            ?: error("missing source $relativeUnderSrcMain: ${candidates.map { it.absolutePath }}")
    }

    @Test
    fun noUiShowsTheUpdateAllConfirmationPopupAnyMore() {
        val mainScreen = source("java/com/v2ray/ang/ui/mobile/main/component/MainScreen.kt")
        val mainDialogs = source("java/com/v2ray/ang/ui/mobile/main/component/MainDialogs.kt")
        val subSetting = source("java/com/v2ray/ang/ui/mobile/SubSettingActivity.kt")
        val tvMainDialogs = source("java/com/v2ray/ang/ui/tv/main/TvMainDialogs.kt")
        val tvSubList = source("java/com/v2ray/ang/ui/tv/subscription/TvSubscriptionList.kt")
        val subUpdateDialog = source("java/com/v2ray/ang/ui/mobile/compose/SubscriptionUpdateDialog.kt")
        val tvSubUpdateDialog = source("java/com/v2ray/ang/ui/tv/subscription/TvSubscriptionUpdateDialog.kt")

        assertFalse(mainScreen.contains("showUpdateAllConfirm"), "MainScreen must not open a confirmation popup")
        assertFalse(mainDialogs.contains("showUpdateAllConfirm"), "MainDialogs must not host the confirmation popup")
        assertFalse(mainDialogs.contains("confirm_update_all_subscriptions"))
        assertFalse(subSetting.contains("showUpdateAllConfirm"), "SubSettingActivity must not open a confirmation popup")
        assertFalse(tvMainDialogs.contains("TvConfirmDialog(\n            message = stringResource(R.string.confirm_update_all_subscriptions)"))
        assertFalse(tvSubList.contains("confirm_update_all_subscriptions"))
        assertFalse(subUpdateDialog.contains("confirm_update_all_subscriptions"),
            "the update-options dialog is informational, not an 'Update all subscriptions?' warning")
        assertFalse(tvSubUpdateDialog.contains("confirm_update_all_subscriptions"))
        // The safety note shown in the update-options dialog is the neutrally worded one.
        assertTrue(subUpdateDialog.contains("update_subscriptions_safety_note"))
        assertTrue(tvSubUpdateDialog.contains("update_subscriptions_safety_note"))
    }

    @Test
    fun mainScreenUpdateRunsTheSelectedSubscriptionImmediately() {
        val mainScreen = source("java/com/v2ray/ang/ui/mobile/main/component/MainScreen.kt")
        assertTrue(mainScreen.contains("MainMoreMenuAction.UpdateSubscriptions -> onAction(MainAction.UpdateSubscriptions)"))
        assertFalse(mainScreen.contains("MainMoreMenuAction.UpdateSubscriptions -> showUpdateAllConfirm"))

        val mainViewModel = source("java/com/v2ray/ang/vm/MainViewModel.kt")
        // MainAction.UpdateSubscriptions passes the active group id (null only for "All" / Favorites).
        assertTrue(mainViewModel.contains("MainAction.UpdateSubscriptions -> updateSubscriptionsOnly("))
        assertTrue(mainViewModel.contains("uiState.value.selectedGroupId"))
        assertTrue(mainViewModel.contains("takeIf { it.isNotEmpty() && it != AppConfig.FAVORITES_GROUP_ID }"))
    }

    @Test
    fun singleSubscriptionUpdateOnlyTouchesThatSubscription() {
        val updateViewModel = source("java/com/v2ray/ang/vm/SubscriptionUpdateViewModel.kt")
        val singlePath = updateViewModel.substringAfter("private suspend fun updateConfigs(")
        assertTrue(singlePath.contains("if (subId == null)"), "all-subscriptions path must be behind null")
        assertTrue(singlePath.contains("stored().find { it.guid == subId }"), "a single update must locate only that subscription")
        assertTrue(singlePath.contains("AngConfigManager.updateConfigViaSub(it)"), "it updates only the found subscription")
        assertTrue(singlePath.contains("AngConfigManager.updateConfigViaSubAll()"), "all-subscriptions is the null branch")
        // Root cause fix: SubSettingActivity's row refresh passes the subscription guid; the menu's
        // "Update ALL subscriptions" is the only caller that passes null, behind a divider.
        val subSetting = source("java/com/v2ray/ang/ui/mobile/SubSettingActivity.kt")
        assertTrue(subSetting.contains("onSubUpdate = { subId -> viewModel.updateSubscriptionsOnly(subId) }"))
        assertTrue(subSetting.contains("onClick = { onSubUpdate(subCache.guid) }")
            || subSetting.contains("IconButton(onClick = { onSubUpdate(subCache.guid) })"))
        assertTrue(subSetting.contains("title_update_all_subscriptions"))
        val allBlock = subSetting.substringAfter("title_update_all_subscriptions")
        assertTrue(allBlock.contains("onSubUpdate(null)"), "only the clearly separated ALL action passes null")
        val menuSection = subSetting.substringAfter("DropdownMenu(").substringBefore("if (shareTarget")
        assertTrue(menuSection.contains("HorizontalDivider"), "Update ALL sits below a divider")
        assertFalse(subSetting.contains("text = { Text(stringResource(R.string.title_sub_update)) }"))
    }

    @Test
    fun shrinkProtectionAndManualEditPreservationStayInTheUpdatePath() {
        val angConfigManager = source("java/com/v2ray/ang/handler/AngConfigManager.kt")
        assertTrue(angConfigManager.contains("SubscriptionGuard.accept(oldCount, parsedCount)"),
            "the shrink guard must stay in the subscription update path")
        val mmkvManager = source("java/com/v2ray/ang/handler/MmkvManager.kt")
        assertTrue(mmkvManager.contains("ProfileReplacement.mergeReplacement"),
            "manual edits must keep being preserved via ProfileReplacement")
    }
}
