package io.github.schnubbirunkel.boardshelf.sync

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DriveConflictTest {
    private fun remote(time: String, device: String) = RemoteBackup("id", time, 1L, device, "Pixel", 3)

    @Test fun ownUploadIsNotForeign() =
        assertFalse(isForeignNewer(remote("2026-12-09T07:00:00Z", "phone"), "phone", "2026-12-09T07:00:00Z"))

    @Test fun ownDeviceEvenWhenVersionUnknown() =
        assertFalse(isForeignNewer(remote("2026-12-09T08:00:00Z", "phone"), "phone", ""))

    @Test fun loadedVersionFromOtherDeviceIsNotNewer() =
        assertFalse(isForeignNewer(remote("2026-12-09T07:00:00Z", "tablet"), "phone", "2026-12-09T07:00:00Z"))

    @Test fun otherDeviceSavedLater() =
        assertTrue(isForeignNewer(remote("2026-12-09T09:00:00Z", "tablet"), "phone", "2026-12-09T07:00:00Z"))

    @Test fun freshInstallSeesExistingBackup() =
        assertTrue(isForeignNewer(remote("2026-12-09T09:00:00Z", "phone"), "tablet", ""))
}
