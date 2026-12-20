package com.fitquest.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Checks world/hilonde_content.csv's ids and refreshes the read-only reference CSVs in world/
 * (hilonde_content_current.csv and content_catalog.csv) every time the unit tests run.
 */
class ContentReportTest {
    /** Unit tests run from the app module, so world/ is one level up. */
    private val worldDir = listOf(File("../world"), File("world")).firstOrNull { File(it, "hilonde_routes.csv").exists() }

    @Test
    fun everyContentIdExistsAndIsPlaceable() {
        val placeable = ContentReport.placeable.map { it.id }.toSet()
        for (loc in HilondeContent.locations.values) {
            assertTrue("${loc.id} is not a Hilonde location", loc.id in HilondeRoutes.names)
            for (id in loc.activityIds) assertTrue("${loc.id}: unknown resource or enemy '$id'", id in placeable)
        }
    }

    @Test
    fun locationsTakeNamesFromRoutesAndContentFromContent() {
        for ((id, loc) in GameData.locations) {
            assertEquals(HilondeRoutes.names[id], loc.name)
            HilondeContent.locations[id]?.let { assertEquals(it.activityIds, loc.activityIds) }
        }
    }

    @Test
    fun writeReferenceCsvs() {
        val dir = worldDir ?: return // not run from the project tree
        val current = ContentReport.currentCsv()
        val catalog = ContentReport.catalogCsv()
        assertEquals(GameData.locations.size + 1, current.trim().lines().size)
        File(dir, "hilonde_content_current.csv").writeText(current)
        File(dir, "content_catalog.csv").writeText(catalog)
    }
}
