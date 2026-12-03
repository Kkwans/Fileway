package io.github.kkwans.nasfilebrowser.ui.medialibrary

import io.github.kkwans.nasfilebrowser.data.MediaMetadataField
import io.github.kkwans.nasfilebrowser.data.MediaMetadataSource
import org.junit.Assert.*
import org.junit.Test

class PhoneMediaMetadataDraftTest {
    private val fields = mapOf("title" to MediaMetadataField(listOf("原片名"), MediaMetadataSource.NFO, false, false, 7))

    @Test fun lockOnlyDoesNotReplaceTheSourceValueWithManualText() {
        val patch = phoneMetadataDraftPatches(fields, mapOf("title" to PhoneMetadataFieldDraft("原片名", true))).getValue("title")
        assertNull(patch.values)
        assertEquals(true, patch.locked)
        assertFalse(patch.clear)
        assertFalse(patch.reset)
    }

    @Test fun blankInputCannotSilentlyBecomeADeletion() {
        assertTrue(runCatching { phoneMetadataDraftPatches(fields, mapOf("title" to PhoneMetadataFieldDraft("", false))) }.isFailure)
        assertTrue(runCatching { phoneMetadataDraftPatches(fields, mapOf("title" to PhoneMetadataFieldDraft("", false, PhoneMetadataEditMode.CLEAR))) }.isFailure)
    }

    @Test fun clearAndResetUseDifferentWireOperationsAndNeverMixValues() {
        val clear = phoneMetadataDraftPatches(fields, mapOf("plot" to PhoneMetadataFieldDraft("旧简介", true, PhoneMetadataEditMode.CLEAR))).getValue("plot")
        assertTrue(clear.clear)
        assertFalse(clear.reset)
        assertNull(clear.values)
        val cleared = fields + ("plot" to MediaMetadataField(emptyList(), MediaMetadataSource.MANUAL, true, true, 8))
        assertTrue(runCatching { phoneMetadataDraftPatches(fields, mapOf("plot" to PhoneMetadataFieldDraft("草稿", false, PhoneMetadataEditMode.RESET))) }.isFailure)
        val reset = phoneMetadataDraftPatches(cleared, mapOf("plot" to PhoneMetadataFieldDraft("草稿", false, PhoneMetadataEditMode.RESET))).getValue("plot")
        assertTrue(reset.reset)
        assertFalse(reset.clear)
        assertNull(reset.values)
        assertNull(reset.locked)
    }

    @Test fun unchangedMetadataAndEmptyDraftDoNotProduceWrites() {
        assertTrue(phoneMetadataDraftPatches(fields, emptyMap()).isEmpty())
        assertTrue(phoneMetadataDraftPatches(fields, mapOf("title" to PhoneMetadataFieldDraft("原片名", false))).isEmpty())
    }
}
