package com.dataeater.app.builder

import com.dataeater.app.builder.BuilderViewModel.*
import org.junit.Assert.*
import org.junit.Test

class OptimisationReturnTest {
    private val text = Review("text", "Guide", ReturnKind.TEXT)
    private val illustrated = Review("images", "Atlas", ReturnKind.ILLUSTRATED)

    @Test fun outgoingAndFailedImportsStayDisabled() {
        val outgoing = State(reviewId = "out").withCheckedReturn(Review("out", "Originals"))
        assertFalse(outgoing.canContinue(false))
        val checked = outgoing.beginImport().withCheckedReturn(illustrated)
        assertTrue(checked.canContinue(false))
        val failed = checked.beginImport().withCheckedReturn(null)
        assertNull(failed.reviewId)
        assertFalse(failed.illustratedReturn)
        assertFalse(failed.canContinue(false))
    }

    @Test fun textTitleAndVaultAreRequired() {
        val checked = State().withCheckedReturn(text)
        assertEquals("Guide", checked.fields["name"])
        assertTrue(checked.canContinue(false))
        assertFalse(checked.canContinue(true))
        assertTrue(checked.copy(vaultReady = true).canContinue(true))
        assertFalse(checked.copy(fields = mapOf("name" to " ")).canContinue(false))
        assertEquals("Custom", State(fields = mapOf("name" to "Custom")).withCheckedReturn(text).fields["name"])
    }

    @Test fun illustratedReturnUsesManifestAndNeverEnablesEncryption() {
        val checked = State(vaultReady = true).withCheckedReturn(illustrated).copy(fields = emptyMap())
        assertTrue(checked.canContinue(false))
        assertFalse(checked.canContinue(true))
        assertFalse(checked.copy(busy = true).canContinue(false))
        assertFalse(checked.copy(reviewId = "unrelated").canContinue(false))
    }
}
