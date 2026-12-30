package br.com.smellsliketech.desktopcontrolremote

import br.com.smellsliketech.desktopcontrolremote.protocol.ConnectionTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecentTargetsTest {

    @Test
    fun upsertDeduplicatesSameFingerprintEvenWhenPortChanges() {
        val oldEntry = ConnectionTarget(
            name = "DESKTOP-JQO0PTC",
            hosts = listOf("192.168.1.23"),
            port = 64549,
            expectedFingerprint = "abcdef0123456789"
        )
        val otherPc = ConnectionTarget(
            name = "NOTEBOOK-WORK",
            hosts = listOf("192.168.1.50"),
            port = 59420,
            expectedFingerprint = "9999999999999999"
        )
        val updatedEntry = oldEntry.copy(port = 59420)

        val result = RecentTargetsStore.upsertRecentTarget(listOf(oldEntry, otherPc), updatedEntry)
        assertEquals(2, result.size)
        assertEquals(59420, result[0].port)
        assertEquals("NOTEBOOK-WORK", result[1].name)
    }

    @Test
    fun removeRecentTargetDeletesOnlySelectedEntry() {
        val first = ConnectionTarget("DESKTOP-JQO0PTC", listOf("192.168.1.23"), 64549, "fp1")
        val second = ConnectionTarget("DESKTOP-JQO0PTC", listOf("192.168.1.23"), 59420, "fp1")

        val remaining = RecentTargetsStore.removeRecentTarget(listOf(first, second), first)
        assertEquals(1, remaining.size)
        assertEquals(59420, remaining.single().port)

        // Biometric credential must stay while another recent entry shares the same fingerprint id
        assertFalse(
            RecentTargetsStore.shouldDeleteBiometricCredential(remaining, first) { it.expectedFingerprint ?: "" }
        )

        val empty = RecentTargetsStore.removeRecentTarget(remaining, second)
        assertTrue(empty.isEmpty())
        assertTrue(
            RecentTargetsStore.shouldDeleteBiometricCredential(empty, second) { it.expectedFingerprint ?: "" }
        )
    }
}
