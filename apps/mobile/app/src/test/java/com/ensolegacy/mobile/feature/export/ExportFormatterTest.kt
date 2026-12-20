package com.ensolegacy.mobile.feature.export

import com.ensolegacy.mobile.data.local.BonsaiEntity
import com.ensolegacy.mobile.data.local.CareReminderEntity
import com.ensolegacy.mobile.data.local.MilestoneEntity
import com.ensolegacy.mobile.data.local.PhotoEntity
import com.ensolegacy.mobile.data.local.StageTransitionEntity
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportFormatterTest {

    private val zone = ZoneOffset.UTC
    private fun day(y: Int, m: Int, d: Int): Long =
        LocalDate.of(y, m, d).atStartOfDay(zone).toInstant().toEpochMilli()

    private val now = day(2026, 12, 20)
    private val formatter = ExportFormatter(now = now, zone = zone)

    private fun tree(
        id: Long,
        name: String,
        species: String,
        stage: String = "juvenile",
        health: String = "healthy",
        acquiredYear: Int? = null,
        acquisitionSource: String? = null,
        origin: String? = null,
        acquiredFrom: String? = null,
        placement: String? = null,
    ) = BonsaiEntity(
        id = id,
        name = name,
        species = species,
        stage = stage,
        health = health,
        acquiredYear = acquiredYear,
        acquisitionSource = acquisitionSource,
        origin = origin,
        acquiredFrom = acquiredFrom,
        placement = placement,
        createdAt = day(2024, 1, 10),
        updatedAt = day(2024, 1, 10),
    )

    private val maple = tree(1, "Kaede", "Japanese Maple", "in_training", "needs_care", 2019, "nursery_stock")
    private val maple2 = tree(2, "Akai", "japanese maple ", "mature", "healthy", 2010, "collected")
    private val pine = tree(3, "Matsu", "Black Pine", "juvenile", "critical", null, null)

    private val items = listOf(
        CollectionExportItem(maple, milestoneCount = 3),
        CollectionExportItem(pine, milestoneCount = 0),
        CollectionExportItem(maple2, milestoneCount = 1),
    )

    // --- Collection export ----------------------------------------------------

    @Test
    fun collection_groupsBySpeciesSortedAndCaseInsensitive() {
        val text = formatter.collection(items)

        assertTrue(text.startsWith("# Bonsai collection\n"))
        assertTrue(text.contains("Exported from Ensō Legacy on 20 Dec 2026 · 3 trees · 2 species"))
        val pineAt = text.indexOf("## Black Pine (1 tree)")
        val mapleAt = text.indexOf("## Japanese Maple (2 trees)")
        assertTrue("pine section present", pineAt >= 0)
        assertTrue("maple section present", mapleAt >= 0)
        assertTrue("species sorted A–Z", pineAt < mapleAt)
        // Trees within a species are sorted by name.
        assertTrue(text.indexOf("### Akai") < text.indexOf("### Kaede"))
        // Only one maple section despite differing case/whitespace.
        assertEquals(1, Regex("## Japanese Maple").findAll(text).count())
    }

    @Test
    fun collection_usesDisplayLabelsNotStoredValues() {
        val text = formatter.collection(items)

        assertTrue(text.contains("- Stage: In Training"))
        assertTrue(text.contains("- Health: Needs Care"))
        assertTrue(text.contains("- Acquisition source: Nursery Stock"))
        assertTrue(text.contains("- Acquired: 2019"))
        assertTrue(text.contains("- Milestones: 3"))
        assertFalse(text.contains("in_training"))
        assertFalse(text.contains("nursery_stock"))
        // Missing values read as Unknown.
        val pineBlock = text.substringAfter("### Matsu")
        assertTrue(pineBlock.contains("- Acquired: Unknown"))
        assertTrue(pineBlock.contains("- Acquisition source: Unknown"))
        assertTrue(pineBlock.contains("- Health: Critical"))
    }

    @Test
    fun collection_singleSpeciesFiltersAndAddsScientificName() {
        val text = formatter.collection(items, species = "Japanese Maple") {
            if (it.equals("japanese maple", ignoreCase = true)) "Acer palmatum" else null
        }

        assertTrue(text.startsWith("# Bonsai collection: Japanese Maple\n"))
        assertTrue(text.contains("2 trees · 1 species"))
        assertTrue(text.contains("## Japanese Maple (Acer palmatum) (2 trees)"))
        assertFalse(text.contains("Matsu"))
    }

    @Test
    fun collection_emptySaysSo() {
        val text = formatter.collection(emptyList())
        assertTrue(text.contains("0 trees · 0 species"))
        assertTrue(text.contains("No trees to export."))
    }

    @Test
    fun speciesOptions_areDistinctAndSorted() {
        val options = formatter.speciesOptions(listOf("Japanese Maple", "Black Pine", "japanese maple ", " "))
        assertEquals(listOf("Black Pine", "Japanese Maple", "Unknown species"), options)
    }

    // --- Context export -------------------------------------------------------

    private val mapleContext = TreeExport(
        bonsai = maple.copy(origin = "Davao nursery", acquiredFrom = "Tito Ben", placement = "outdoor"),
        scientificName = "Acer palmatum",
        milestones = listOf(
            MilestoneEntity(id = 10, bonsaiId = 1, title = "First repot", notes = "Root-bound.\nUsed akadama.", occurredAt = day(2022, 4, 5), createdAt = now),
            MilestoneEntity(id = 11, bonsaiId = 1, title = "Wired", occurredAt = day(2020, 6, 1), createdAt = now),
        ),
        transitions = listOf(
            StageTransitionEntity(id = 1, bonsaiId = 1, fromStage = "juvenile", toStage = "in_training", notes = "Trunk thickened", recordedAt = day(2021, 3, 12)),
        ),
        photos = listOf(
            PhotoEntity(id = 1, bonsaiId = 1, milestoneId = 10, path = "a.jpg", caption = "After repot", createdAt = day(2022, 4, 5)),
            PhotoEntity(id = 2, bonsaiId = 1, path = "b.jpg", caption = null, createdAt = day(2023, 1, 1)),
            PhotoEntity(id = 3, bonsaiId = 1, path = "c.jpg", caption = "Autumn colour", createdAt = day(2023, 11, 2)),
        ),
        reminders = listOf(
            CareReminderEntity(id = 1, bonsaiId = 1, type = "pruning", intervalDays = 90, nextDueAt = day(2026, 12, 25), createdAt = now),
            CareReminderEntity(id = 2, bonsaiId = 1, type = "repotting", intervalDays = 730, nextDueAt = day(2026, 12, 1), createdAt = now),
        ),
    )

    @Test
    fun treeContext_hasProvenanceAndSectionsInOrder() {
        val text = formatter.treeContext(mapleContext)

        assertTrue(text.startsWith("# Tree context: Kaede\n"))
        assertTrue(text.contains("Photos themselves are not included."))
        assertTrue(text.contains("- Species: Japanese Maple (Acer palmatum)"))
        assertTrue(text.contains("- Current stage: In Training"))
        assertTrue(text.contains("- Acquisition source: Nursery Stock"))
        assertTrue(text.contains("- Acquired from: Tito Ben"))
        assertTrue(text.contains("- Origin: Davao nursery"))
        assertTrue(text.contains("- Placement: Outdoor"))
        assertTrue(text.contains("- Added to Ensō Legacy: 10 Jan 2024"))

        val sections = listOf("## Provenance", "## History (oldest first)", "## Photos", "## Care schedule")
        val positions = sections.map { text.indexOf(it) }
        assertTrue("all sections present: $positions", positions.all { it >= 0 })
        assertEquals(positions.sorted(), positions)
    }

    @Test
    fun treeContext_mergesHistoryChronologicallyWithNotes() {
        val text = formatter.treeContext(mapleContext)
        val history = text.substringAfter("## History (oldest first)").substringBefore("## Photos")

        val wired = history.indexOf("- 1 Jun 2020 — Milestone: Wired")
        val stage = history.indexOf("- 12 Mar 2021 — Stage change: Juvenile → In Training")
        val repot = history.indexOf("- 5 Apr 2022 — Milestone: First repot")
        assertTrue("events present: $wired $stage $repot", wired >= 0 && stage >= 0 && repot >= 0)
        assertTrue(wired < stage && stage < repot)
        assertTrue(history.contains("  Notes: Trunk thickened"))
        // Multi-line notes collapse to one line.
        assertTrue(history.contains("  Notes: Root-bound. / Used akadama."))
    }

    @Test
    fun treeContext_listsCaptionsAndCareSchedule() {
        val text = formatter.treeContext(mapleContext)

        assertTrue(text.contains("3 photos on record (images not included in this export)."))
        assertTrue(text.contains("- 5 Apr 2022: \"After repot\" (milestone: First repot)"))
        assertTrue(text.contains("- 2 Nov 2023: \"Autumn colour\""))
        assertTrue(text.contains("- 1 photo without a caption"))
        assertFalse(text.contains("a.jpg"))

        val care = text.substringAfter("## Care schedule")
        // Sorted by next due date; status relative to `now`.
        assertTrue(care.indexOf("Repotting") < care.indexOf("Pruning"))
        assertTrue(care.contains("- Repotting: every 730 days; next due 1 Dec 2026 (Overdue)"))
        assertTrue(care.contains("- Pruning: every 90 days; next due 25 Dec 2026 (Due soon)"))
    }

    @Test
    fun treeContext_emptyTreeHasFriendlyPlaceholders() {
        val text = formatter.treeContext(TreeExport(bonsai = pine))

        assertTrue(text.contains("- Species: Black Pine\n"))
        assertTrue(text.contains("No stage changes or milestones recorded yet."))
        assertTrue(text.contains("No photos recorded."))
        assertTrue(text.contains("No care schedule set up."))
        assertFalse(text.contains("Acquired from:"))
        assertFalse(text.contains("Placement:"))
    }

    @Test
    fun speciesContext_concatenatesEveryTreeSortedByName() {
        val text = formatter.speciesContext(
            species = "Japanese Maple",
            trees = listOf(mapleContext, TreeExport(bonsai = maple2)),
            scientificName = "Acer palmatum",
        )

        assertTrue(text.startsWith("# Species context: Japanese Maple (Acer palmatum)\n"))
        assertTrue(text.contains("2 trees of this species: Akai, Kaede."))
        val akai = text.indexOf("## Tree: Akai")
        val kaede = text.indexOf("## Tree: Kaede")
        assertTrue(akai in 0 until kaede)
        // Per-tree sections are one level deeper.
        assertEquals(2, Regex("(?m)^### Provenance$").findAll(text).count())
        assertEquals(2, Regex("(?m)^---$").findAll(text).count())
        assertTrue(text.endsWith("\n"))
        assertFalse(text.endsWith("\n\n"))
    }
}
