package com.ensolegacy.mobile.feature.export

import com.ensolegacy.mobile.data.local.BonsaiEntity
import com.ensolegacy.mobile.data.local.CareReminderEntity
import com.ensolegacy.mobile.data.local.MilestoneEntity
import com.ensolegacy.mobile.data.local.PhotoEntity
import com.ensolegacy.mobile.data.local.StageTransitionEntity
import com.ensolegacy.mobile.domain.AcquisitionSource
import com.ensolegacy.mobile.domain.BonsaiStage
import com.ensolegacy.mobile.domain.CareType
import com.ensolegacy.mobile.domain.HealthStatus
import com.ensolegacy.mobile.domain.Placement
import com.ensolegacy.mobile.domain.careStatusOf
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Everything the context export needs about one tree. Gathered by the
 * ViewModels from the repositories; the formatter itself never touches data
 * sources, so it stays pure and unit-testable.
 */
data class TreeExport(
    val bonsai: BonsaiEntity,
    val scientificName: String? = null,
    val milestones: List<MilestoneEntity> = emptyList(),
    val transitions: List<StageTransitionEntity> = emptyList(),
    val photos: List<PhotoEntity> = emptyList(),
    val reminders: List<CareReminderEntity> = emptyList(),
)

/** One tree's row in the collection export. */
data class CollectionExportItem(
    val bonsai: BonsaiEntity,
    val milestoneCount: Int = 0,
)

/**
 * Turns a collection (or a single tree) into plain Markdown text for sharing.
 *
 * Two shapes:
 *  - **Collection export** — a summary grouped by species, one section per
 *    species, one short block per tree.
 *  - **Context export** — one tree's full story (provenance, a single
 *    chronological history of stage changes and milestones, photo captions,
 *    care schedule), written so it reads well pasted into an AI chat.
 *
 * Text only — photos are listed by caption, never embedded (MVP).
 * Pure Kotlin: no Android imports, deterministic given [now] and [zone].
 */
class ExportFormatter(
    private val now: Long = System.currentTimeMillis(),
    private val zone: ZoneId = ZoneId.systemDefault(),
) {

    private val dateFormat: DateTimeFormatter =
        DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH).withZone(zone)

    // --- Collection export ----------------------------------------------------

    /**
     * Collection summary grouped by species (sorted A–Z, case-insensitive).
     * Pass [species] to export only that species; null exports everything.
     */
    fun collection(
        items: List<CollectionExportItem>,
        species: String? = null,
        scientificNameOf: (String) -> String? = { null },
    ): String {
        val selected = if (species == null) items
        else items.filter { isSameSpecies(it.bonsai.species, species) }
        val groups = groupBySpecies(selected) { it.bonsai.species }

        return buildString {
            if (species == null) {
                appendLine("# Bonsai collection")
            } else {
                appendLine("# Bonsai collection: ${displaySpecies(species)}")
            }
            appendLine()
            appendLine(
                "Exported from Ensō Legacy on ${date(now)} · " +
                    "${plural(selected.size, "tree")} · ${plural(groups.size, "species", "species")}",
            )

            if (selected.isEmpty()) {
                appendLine()
                appendLine("No trees to export.")
            }

            groups.forEach { (name, trees) ->
                appendLine()
                appendLine("## ${speciesHeading(name, scientificNameOf(name))} (${plural(trees.size, "tree")})")
                trees.sortedBy { it.bonsai.name.lowercase() }.forEach { item ->
                    val b = item.bonsai
                    appendLine()
                    appendLine("### ${b.name}")
                    appendLine("- Stage: ${BonsaiStage.fromValue(b.stage).label}")
                    appendLine("- Health: ${HealthStatus.fromValue(b.health).label}")
                    appendLine("- Acquired: ${b.acquiredYear?.toString() ?: UNKNOWN}")
                    appendLine("- Acquisition source: ${sourceLabel(b.acquisitionSource) ?: UNKNOWN}")
                    appendLine("- Milestones: ${item.milestoneCount}")
                }
            }
        }.trimEnd() + "\n"
    }

    // --- Context export -------------------------------------------------------

    /** Full context for a single tree. */
    fun treeContext(tree: TreeExport): String = buildString {
        appendLine("# Tree context: ${tree.bonsai.name}")
        appendLine()
        appendLine(CONTEXT_PREAMBLE.format(date(now)))
        appendTreeBody(tree, level = 2)
    }.trimEnd() + "\n"

    /**
     * Full context for every tree of one species, concatenated (trees sorted by
     * name). Each tree keeps the same sections as [treeContext], one heading
     * level deeper.
     */
    fun speciesContext(species: String, trees: List<TreeExport>, scientificName: String? = null): String =
        buildString {
            val sorted = trees.sortedBy { it.bonsai.name.lowercase() }
            appendLine("# Species context: ${speciesHeading(displaySpecies(species), scientificName)}")
            appendLine()
            appendLine(CONTEXT_PREAMBLE.format(date(now)))
            appendLine()
            appendLine("${plural(sorted.size, "tree")} of this species: ${sorted.joinToString { it.bonsai.name }}.")
            if (sorted.isEmpty()) {
                appendLine()
                appendLine("No trees to export.")
            }
            sorted.forEach { tree ->
                appendLine()
                appendLine("---")
                appendLine()
                appendLine("## Tree: ${tree.bonsai.name}")
                appendTreeBody(tree, level = 3)
            }
        }.trimEnd() + "\n"

    private fun StringBuilder.appendTreeBody(tree: TreeExport, level: Int) {
        val h = "#".repeat(level)
        val b = tree.bonsai

        appendLine()
        appendLine("$h Provenance")
        appendLine("- Species: ${speciesHeading(displaySpecies(b.species), tree.scientificName)}")
        appendLine("- Current stage: ${BonsaiStage.fromValue(b.stage).label}")
        appendLine("- Health: ${HealthStatus.fromValue(b.health).label}")
        appendLine("- Acquired: ${b.acquiredYear?.toString() ?: UNKNOWN}")
        appendLine("- Acquisition source: ${sourceLabel(b.acquisitionSource) ?: UNKNOWN}")
        b.acquiredFrom?.takeIf { it.isNotBlank() }?.let { appendLine("- Acquired from: ${it.trim()}") }
        b.origin?.takeIf { it.isNotBlank() }?.let { appendLine("- Origin: ${it.trim()}") }
        Placement.fromValue(b.placement)?.let { appendLine("- Placement: ${it.label}") }
        appendLine("- Added to Ensō Legacy: ${date(b.createdAt)}")

        appendLine()
        appendLine("$h History (oldest first)")
        val events = historyOf(tree)
        if (events.isEmpty()) {
            appendLine("No stage changes or milestones recorded yet.")
        } else {
            events.forEach { event ->
                appendLine("- ${date(event.at)} — ${event.title}")
                event.notes?.let { appendLine("  Notes: ${oneLine(it)}") }
            }
        }

        appendLine()
        appendLine("$h Photos")
        appendPhotos(tree)

        appendLine()
        appendLine("$h Care schedule")
        if (tree.reminders.isEmpty()) {
            appendLine("No care schedule set up.")
        } else {
            tree.reminders.sortedBy { it.nextDueAt }.forEach { r ->
                val status = careStatusOf(r.nextDueAt, now).label
                appendLine(
                    "- ${CareType.fromValue(r.type).label}: every ${plural(r.intervalDays, "day")}; " +
                        "next due ${date(r.nextDueAt)} ($status)",
                )
            }
        }
    }

    private fun StringBuilder.appendPhotos(tree: TreeExport) {
        if (tree.photos.isEmpty()) {
            appendLine("No photos recorded.")
            return
        }
        appendLine("${plural(tree.photos.size, "photo")} on record (images not included in this export).")
        val milestoneTitles = tree.milestones.associate { it.id to it.title }
        val captioned = tree.photos
            .filter { !it.caption.isNullOrBlank() }
            .sortedBy { it.createdAt }
        captioned.forEach { photo ->
            val where = photo.milestoneId?.let { milestoneTitles[it] }
                ?.let { " (milestone: $it)" } ?: ""
            appendLine("- ${date(photo.createdAt)}: \"${oneLine(photo.caption!!)}\"$where")
        }
        val uncaptioned = tree.photos.size - captioned.size
        if (uncaptioned > 0) {
            appendLine("- ${plural(uncaptioned, "photo")} without a caption")
        }
    }

    // --- Helpers --------------------------------------------------------------

    private data class HistoryEvent(val at: Long, val title: String, val notes: String?)

    /** Stage changes and milestones merged into one oldest-first timeline. */
    private fun historyOf(tree: TreeExport): List<HistoryEvent> {
        val transitions = tree.transitions.map {
            HistoryEvent(
                at = it.recordedAt,
                title = "Stage change: ${BonsaiStage.fromValue(it.fromStage).label} → " +
                    BonsaiStage.fromValue(it.toStage).label,
                notes = it.notes?.takeIf { n -> n.isNotBlank() },
            )
        }
        val milestones = tree.milestones.map {
            HistoryEvent(
                at = it.occurredAt,
                title = "Milestone: ${it.title}",
                notes = it.notes?.takeIf { n -> n.isNotBlank() },
            )
        }
        // sortedBy is stable: on equal timestamps, stage changes come first.
        return (transitions + milestones).sortedBy { it.at }
    }

    private fun <T> groupBySpecies(items: List<T>, speciesOf: (T) -> String): List<Pair<String, List<T>>> =
        items.groupBy { speciesKey(speciesOf(it)) }
            .map { (_, group) -> displaySpecies(speciesOf(group.first())) to group }
            .sortedBy { it.first.lowercase() }

    /** Species names (free text on the tree) are compared trimmed and case-insensitively. */
    private fun speciesKey(species: String): String = displaySpecies(species).lowercase()

    private fun displaySpecies(species: String): String = species.trim().ifBlank { UNKNOWN_SPECIES }

    /** Whether two free-text species names refer to the same export group. */
    fun isSameSpecies(a: String, b: String): Boolean = speciesKey(a) == speciesKey(b)

    /** Distinct species in [species], display-cased and sorted — the export picker's options. */
    fun speciesOptions(species: List<String>): List<String> =
        species.groupBy { speciesKey(it) }
            .map { (_, names) -> displaySpecies(names.first()) }
            .sortedBy { it.lowercase() }

    private fun speciesHeading(common: String, scientific: String?): String =
        if (scientific.isNullOrBlank()) common else "$common (${scientific.trim()})"

    private fun sourceLabel(value: String?): String? = AcquisitionSource.fromValue(value)?.label

    private fun date(epochMillis: Long): String = dateFormat.format(Instant.ofEpochMilli(epochMillis))

    /** Collapse multi-line notes so each history item stays one bullet. */
    private fun oneLine(text: String): String =
        text.trim().lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" / ")

    private fun plural(count: Int, singular: String, pluralForm: String = singular + "s"): String =
        "$count ${if (count == 1) singular else pluralForm}"

    companion object {
        private const val UNKNOWN = "Unknown"
        private const val UNKNOWN_SPECIES = "Unknown species"
        private const val CONTEXT_PREAMBLE =
            "Context export from Ensō Legacy, a bonsai record-keeping app (exported %s). " +
                "It describes the tree's provenance, its recorded history in date order, " +
                "photo captions, and its care schedule. Photos themselves are not included."
    }
}
