@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.rld.justlisten.media

import platform.AVFoundation.*
import platform.Foundation.NSURL
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Regression tests running against real `AVQueuePlayer` + `AVPlayerItem` objects
 * on the iOS Simulator to catch Kotlin/Native Objective-C bridging bugs (such as
 * `===` failing on `AVPlayer.currentItem` wrappers).
 */
class IosPlayerItemBridgeTest {

    @Test
    fun isSamePlayerItemMatchesRealAvQueuePlayerCurrentItemWrapper() {
        val player = AVQueuePlayer()
        val item1 = AVPlayerItem.playerItemWithURL(NSURL.fileURLWithPath("/tmp/test_track_1.mp3"))
        val item2 = AVPlayerItem.playerItemWithURL(NSURL.fileURLWithPath("/tmp/test_track_2.mp3"))

        player.insertItem(item1, afterItem = null)
        val fetchedCurrent = assertNotNull(player.currentItem)

        // Real Objective-C getter wrapper MUST match the inserted AVPlayerItem
        assertTrue(
            isSamePlayerItem(fetchedCurrent, item1),
            "AVQueuePlayer.currentItem must match the active AVPlayerItem across ObjC bridging",
        )

        // Different AVPlayerItem or null active item MUST NOT match
        assertFalse(isSamePlayerItem(fetchedCurrent, item2))
        assertFalse(isSamePlayerItem(fetchedCurrent, null))
        assertFalse(isSamePlayerItem(null, item1))

        // After advancing to item2, currentItem matches item2 and no longer matches item1
        player.insertItem(item2, afterItem = item1)
        player.advanceToNextItem()
        val advancedCurrent = assertNotNull(player.currentItem)
        assertTrue(isSamePlayerItem(advancedCurrent, item2))
        assertFalse(isSamePlayerItem(advancedCurrent, item1))

        player.removeAllItems()
    }
}
