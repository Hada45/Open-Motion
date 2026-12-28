package app.absentmotion.ui.home

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupNamesTest {
    @Test fun onlyTheAppsOwnWeeklyBackupsMayBeReplaced() {
        assertTrue(isWeeklyBackupName("OpenMotion-weekly-2026-10-22-1030.absbackup"))
        assertTrue(isWeeklyBackupName("OpenMotion-weekly-2026-10-22-1030 (1).absbackup"))
        assertFalse(isWeeklyBackupName("OpenMotion-weekly-2026-10-22-1030.absbackup copy.zip"))
        assertFalse(isWeeklyBackupName("OpenMotion-backup-2026-10-22-1030.absbackup"))
        assertFalse(isWeeklyBackupName("OpenMotion 20261022_101010.mp4"))
        assertFalse(isWeeklyBackupName("holiday.mp4"))
        assertFalse(isWeeklyBackupName(""))
        assertFalse(isWeeklyBackupName(null))
    }
}
