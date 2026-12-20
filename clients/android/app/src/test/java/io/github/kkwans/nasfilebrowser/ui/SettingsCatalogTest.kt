package io.github.kkwans.nasfilebrowser.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsCatalogTest {
    @Test fun compactStartsAtDirectoryAndAcceptsLocalDeepLinks() {
        for (online in listOf(false, true)) {
            val catalog = SettingsCatalog(online, admin = false, execute = false, dualPane = false)
            assertNull(catalog.active(null))
            assertNull(catalog.active("unknown"))
            assertNull(catalog.active("updates"))
            assertEquals(SettingsCategory.ACCOUNT, catalog.active("account"))
            assertEquals(SettingsCategory.CACHE, catalog.active("cache"))
            assertEquals(SettingsCategory.PLAYBACK, catalog.active("playback"))
            assertEquals(SettingsCategory.ABOUT, catalog.active("about"))
            assertEquals(SettingsCategory.APPEARANCE, catalog.active("motion"))
        }
    }

    @Test fun managementIsVisibleOnceAndOnlyWithEffectivePermission() {
        val flags = listOf(false, true)
        for (online in flags) for (admin in flags) for (execute in flags) for (split in flags) {
            val catalog = SettingsCatalog(online, admin, execute, split)
            val canManage = online && (admin || execute)
            val ownPage = online && admin && !split
            assertEquals(ownPage, SettingsCategory.ADMIN in catalog.categories)
            assertEquals(canManage && !ownPage, catalog.managementInAccount)
            assertEquals(
                when {
                    ownPage -> SettingsCategory.ADMIN
                    canManage -> SettingsCategory.ACCOUNT
                    else -> null
                },
                catalog.resolve("admin"),
            )
            for (category in catalog.categories) assertEquals(category, catalog.active(category.key))
        }
    }

    @Test fun revokedAndRestoredRoutesAlwaysHaveVisibleContent() {
        val previous = SettingsCatalog(true, true, true, false)
        val selected = previous.categories.single { it == SettingsCategory.ADMIN }.key
        val revoked = SettingsCatalog(true, false, false, false)
        assertNull(revoked.active(selected))
        assertFalse(revoked.managementInAccount)
        val split = SettingsCatalog(true, false, false, true)
        assertEquals(SettingsCategory.ACCOUNT, split.active(selected))
        val offline = SettingsCatalog(false, true, true, true)
        assertEquals(SettingsCategory.APPEARANCE, offline.active(selected))
        assertTrue(SettingsCategory.ACCOUNT in offline.categories)
        assertFalse(offline.managementInAccount)
    }
}
