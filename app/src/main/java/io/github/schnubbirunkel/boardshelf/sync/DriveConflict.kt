package io.github.schnubbirunkel.boardshelf.sync

/**
 * True when the backup on Drive was saved by another device after this device last uploaded or
 * loaded it ([lastKnown] = Drive's modifiedTime then). This device must not overwrite it without asking.
 */
fun isForeignNewer(remote: RemoteBackup, deviceId: String, lastKnown: String): Boolean =
    remote.modifiedTime != lastKnown && remote.deviceId != deviceId
