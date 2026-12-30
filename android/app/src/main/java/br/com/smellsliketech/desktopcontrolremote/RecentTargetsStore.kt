package br.com.smellsliketech.desktopcontrolremote

import br.com.smellsliketech.desktopcontrolremote.protocol.ConnectionTarget

object RecentTargetsStore {
    fun upsertRecentTarget(
        existing: List<ConnectionTarget>,
        target: ConnectionTarget,
        maxItems: Int = 5
    ): List<ConnectionTarget> {
        val targetFp = target.expectedFingerprint?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val primaryHost = target.hosts.firstOrNull()?.trim()
        val filtered = existing.filterNot { item ->
            val itemFp = item.expectedFingerprint?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
            val sameFingerprint = targetFp != null && itemFp != null && targetFp == itemFp
            val sameEndpoint = item.hosts.firstOrNull()?.trim() == primaryHost && item.port == target.port
            sameFingerprint || sameEndpoint
        }
        return (listOf(target) + filtered).take(maxItems.coerceAtLeast(1))
    }

    fun removeRecentTarget(
        existing: List<ConnectionTarget>,
        target: ConnectionTarget
    ): List<ConnectionTarget> {
        return existing.filterNot { isSameEntry(it, target) }
    }

    fun isSameEntry(a: ConnectionTarget, b: ConnectionTarget): Boolean =
        a.name == b.name &&
            a.port == b.port &&
            a.hosts == b.hosts &&
            a.expectedFingerprint.equals(b.expectedFingerprint, ignoreCase = true)

    fun shouldDeleteBiometricCredential(
        remaining: List<ConnectionTarget>,
        removed: ConnectionTarget,
        idSelector: (ConnectionTarget) -> String
    ): Boolean {
        val removedId = idSelector(removed)
        return remaining.none { idSelector(it) == removedId }
    }
}
