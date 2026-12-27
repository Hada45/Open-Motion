package app.absentmotion.pc

import app.absentmotion.library.ProjectInfo
import app.absentmotion.ui.home.ListRow
import app.absentmotion.ui.home.dateHeader
import app.absentmotion.ui.home.listRows
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class PinOrderTest {
    private fun project(title: String, modified: Long) = ProjectInfo(title, title, 1, 1, 30, 0, 0, modified, null, false)

    private fun titles(byName: Boolean, pinned: Set<String>) =
        listRows(listOf(project("B", 3), project("C", 2), project("A", 1)), byName, dateHeader(Locale.ENGLISH), pinned).filterIsInstance<ListRow.Card>().map { it.info.title }

    @Test fun pinnedComeFirstInEverySortOrder() {
        assertEquals(listOf("C", "A", "B"), titles(true, setOf("C")))
        assertEquals(listOf("A", "B", "C"), titles(false, setOf("A")))
        assertEquals(listOf("B", "C", "A"), titles(false, emptySet()))
    }
}
