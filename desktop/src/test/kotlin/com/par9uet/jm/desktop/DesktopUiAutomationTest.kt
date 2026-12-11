package com.par9uet.jm.desktop

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.par9uet.jm.desktop.core.DesktopJmClient
import com.par9uet.jm.desktop.core.DesktopStorage
import com.par9uet.jm.desktop.ui.DesktopContentFilterScreen
import com.par9uet.jm.desktop.ui.DesktopDownloadQueueScreen
import com.par9uet.jm.desktop.ui.DesktopSettingsScreen
import com.par9uet.jm.desktop.ui.DesktopUserScreen
import com.par9uet.jm.desktop.ui.HitonseeDesktopApp
import com.par9uet.jm.desktop.ui.HitonseeDesktopTheme
import com.par9uet.jm.desktop.core.DesktopDownloadManager
import com.par9uet.jm.desktop.core.DesktopImagePipeline
import okhttp3.FormBody
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class DesktopUiAutomationTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun officialApiRequestInjectsAvsCookiePreservesTimestampAndConvertsFormPost() {
        val storage = DesktopStorage()
        val client = DesktopJmClient(storage)
        client.activeAvsCookie = "test-session-token-123"

        val original = Request.Builder()
            .url("https://jm-placeholder.domain.com/favorite")
            .header("tokenparam", "1700000123,1.7.0")
            .post(FormBody.Builder().add("aid", "286368").build())
            .build()

        val rewritten = client.buildOfficialApiRequest(original, "www.cdnbea.net")
        assertEquals("www.cdnbea.net", rewritten.url.host)
        assertTrue(rewritten.header("Tokenparam").orEmpty().startsWith("1700000123,"))
        assertEquals(32, rewritten.header("Token").orEmpty().length)
        assertTrue(rewritten.header("Cookie").orEmpty().contains("AVS=test-session-token-123"))
        assertTrue(rewritten.body is okhttp3.MultipartBody)
    }

    @Test
    fun fullAppNavigationTabsSearchWeeklyDinnerUserSettingsWorkCleanly() {
        composeRule.setContent {
            HitonseeDesktopApp(
                isFullscreen = false,
                onToggleFullscreen = {},
                autoBootstrap = false,
            )
        }

        // 1. Verify Home primary channels & top-bar Dinner / Weekly / Search entries
        composeRule.onNodeWithText("发现").assertIsDisplayed()
        composeRule.onNodeWithText("排行").assertIsDisplayed()
        composeRule.onNodeWithText("分类").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("绅夜食堂").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("每周必看").assertIsDisplayed()

        // 2. Switch primary Home channels (排行 -> 分类 -> 发现)
        composeRule.onNodeWithText("排行").performClick()
        composeRule.onNodeWithText("日榜").assertIsDisplayed()
        composeRule.onNodeWithText("最多图片").assertIsDisplayed()

        composeRule.onNodeWithText("分类").performClick()
        composeRule.onNodeWithText("韩漫").assertIsDisplayed()

        composeRule.onNodeWithText("发现").performClick()
        composeRule.onNodeWithText("猜你喜欢").assertIsDisplayed()
        composeRule.onNodeWithText("随机推荐").assertIsDisplayed()

        // 3. Open Weekly Picks & navigate back
        composeRule.onNodeWithContentDescription("每周必看").performClick()
        composeRule.onNodeWithText("每周必看").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("返回").performClick()

        // 4. Open Dinner Articles & navigate back
        composeRule.onNodeWithContentDescription("绅夜食堂").performClick()
        composeRule.onNodeWithText("绅夜食堂").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("返回").performClick()

        // 5. Switch root tabs: 收藏 -> 历史 -> 个人 -> verify 3-tile grid & middle rows
        composeRule.onNodeWithText("收藏").performClick()
        composeRule.onNodeWithText("历史").performClick()
        composeRule.onNodeWithText("阅读历史").assertIsDisplayed()
        composeRule.onNodeWithText("个人").performClick()
        composeRule.onNodeWithText("评论").assertIsDisplayed()
        composeRule.onNodeWithText("下载").assertIsDisplayed()
        composeRule.onNodeWithText("站内通知").assertIsDisplayed()
        composeRule.onNodeWithText("每日签到").assertIsDisplayed()
        composeRule.onNodeWithText("缓存控制").assertIsDisplayed()
        composeRule.onNodeWithText("标签排除与评论过滤").assertIsDisplayed()

        // 6. Switch to bottom-left Settings tab -> Verify DoH/Proxy/Diagnostics sections
        composeRule.onNodeWithContentDescription("设置").performClick()
        composeRule.onNodeWithText("外观与显示").assertIsDisplayed()
        composeRule.onNodeWithText("网络、DoH 与代理").assertIsDisplayed()

        // 7. Return to 个人 -> Open Content Filter -> Back
        composeRule.onNodeWithText("个人").performClick()
        composeRule.onNodeWithText("标签排除与评论过滤").performClick()
        composeRule.onNodeWithText("添加").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("返回").performClick()

        // 8. Open Downloads -> Open Queue -> Back -> Back
        composeRule.onNodeWithText("下载").performClick()
        composeRule.onNodeWithText("下载队列").performClick()
        composeRule.onNodeWithText("下载队列为空").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("返回").performClick()
        composeRule.onNodeWithContentDescription("返回").performClick()

        // 9. Switch back to 首页 — verify Home tab is preserved and instantly visible
        composeRule.onNodeWithText("首页").performClick()
        composeRule.onNodeWithText("发现").assertIsDisplayed()
    }
}
