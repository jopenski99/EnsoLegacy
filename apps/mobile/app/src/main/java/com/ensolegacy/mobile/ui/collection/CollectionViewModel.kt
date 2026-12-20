package com.ensolegacy.mobile.ui.collection

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.ensolegacy.mobile.EnsoApp
import com.ensolegacy.mobile.data.SpeciesCatalog
import com.ensolegacy.mobile.data.local.BonsaiEntity
import com.ensolegacy.mobile.data.local.ReminderWithBonsai
import com.ensolegacy.mobile.data.repository.BonsaiRepository
import com.ensolegacy.mobile.data.repository.CareReminderRepository
import com.ensolegacy.mobile.data.repository.MilestoneRepository
import com.ensolegacy.mobile.data.repository.StageTransitionRepository
import com.ensolegacy.mobile.domain.BonsaiStage
import com.ensolegacy.mobile.domain.HealthStatus
import com.ensolegacy.mobile.domain.Species
import com.ensolegacy.mobile.domain.TreeFormData
import com.ensolegacy.mobile.feature.export.CollectionExportItem
import com.ensolegacy.mobile.feature.export.ExportFormatter
import com.ensolegacy.mobile.feature.export.TreeExport
import java.time.Year
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * MVVM ViewModel for the collection screen. Exposes immutable UI state to
 * Compose and routes user intents to the repository — never touches the DAO.
 */
class CollectionViewModel(
    private val repository: BonsaiRepository,
    private val careReminderRepository: CareReminderRepository,
    private val milestoneRepository: MilestoneRepository,
    private val stageTransitionRepository: StageTransitionRepository,
    speciesCatalog: SpeciesCatalog,
) : ViewModel() {

    /** Static starter catalog backing the add-tree species picker. */
    val species: List<Species> = speciesCatalog.all

    /** Catalog scientific names keyed by lower-cased common name (how trees store species). */
    private val scientificNames: Map<String, String> =
        species.associate { it.commonName.lowercase() to it.scientificName }

    private fun scientificNameOf(species: String): String? = scientificNames[species.trim().lowercase()]

    val uiState: StateFlow<CollectionUiState> =
        combine(
            repository.observeCollection(),
            careReminderRepository.observeAllWithBonsai(),
        ) { collection, reminders ->
            val now = System.currentTimeMillis()
            Log.d("CollectionVM", "Total reminders: ${reminders.size}")
            reminders.forEach { r ->
                val daysUntil = (r.reminder.nextDueAt - now) / (24L * 60 * 60 * 1000)
                Log.d("CollectionVM", "Reminder: ${r.bonsaiName} - ${r.reminder.type} - daysUntil=$daysUntil - nextDueAt=${r.reminder.nextDueAt}")
            }
            val actionable = reminders.filter { r ->
                val daysUntil = (r.reminder.nextDueAt - now) / (24L * 60 * 60 * 1000)
                daysUntil < 0 || daysUntil <= 30
            }
            Log.d("CollectionVM", "Actionable reminders: ${actionable.size}")
            CollectionUiState(
                collection = collection,
                stats = CollectionStats.from(collection),
                needsCare = collection.filter { it.needsCare() }.sortedBy { it.careSeverity() },
                needsSetup = collection.filter { !it.careScheduleSet },
                dueReminders = actionable.sortedBy { it.reminder.nextDueAt },
                isLoading = false,
            )
        }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = CollectionUiState(isLoading = true),
            )

    /** Add a tree to the collection. */
    fun addBonsai(data: TreeFormData) {
        val now = System.currentTimeMillis()
        viewModelScope.launch {
            repository.save(
                BonsaiEntity(
                    name = data.name.trim(),
                    species = data.species.trim(),
                    stage = data.stage.value,
                    health = data.health.value,
                    acquiredYear = data.acquiredYear,
                    acquisitionSource = data.acquisitionSource?.value,
                    placement = data.placement?.value,
                    origin = data.origin,
                    acquiredFrom = data.acquiredFrom,
                    createdAt = now,
                    updatedAt = now,
                ),
            )
        }
    }

    /** Remove a tree from the collection. */
    fun removeBonsai(id: Long) {
        viewModelScope.launch { repository.remove(id) }
    }

    /** Species present in the collection, for the export picker. */
    fun exportSpeciesOptions(collection: List<BonsaiEntity>): List<String> =
        ExportFormatter().speciesOptions(collection.map { it.species })

    /**
     * Build the collection export text. [species] null = every species, grouped.
     * With [fullContext] and a [species], exports the full context of every tree
     * of that species instead of the summary.
     */
    suspend fun buildExport(species: String?, fullContext: Boolean): String {
        val formatter = ExportFormatter()
        val collection = repository.observeCollection().first()
        if (fullContext && species != null) {
            val trees = collection
                .filter { formatter.isSameSpecies(it.species, species) }
                .map { loadTreeExport(it) }
            return formatter.speciesContext(species, trees, scientificNameOf(species))
        }
        val items = collection.map { bonsai ->
            CollectionExportItem(
                bonsai = bonsai,
                milestoneCount = milestoneRepository.observeMilestones(bonsai.id).first().size,
            )
        }
        return formatter.collection(items, species, ::scientificNameOf)
    }

    private suspend fun loadTreeExport(bonsai: BonsaiEntity): TreeExport =
        TreeExport(
            bonsai = bonsai,
            scientificName = scientificNameOf(bonsai.species),
            milestones = milestoneRepository.observeMilestones(bonsai.id).first(),
            transitions = stageTransitionRepository.observeForBonsai(bonsai.id).first(),
            photos = milestoneRepository.observePhotos(bonsai.id).first(),
            reminders = careReminderRepository.observeForBonsai(bonsai.id).first(),
        )

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as EnsoApp
                CollectionViewModel(
                    app.bonsaiRepository,
                    app.careReminderRepository,
                    app.milestoneRepository,
                    app.stageTransitionRepository,
                    app.speciesCatalog,
                )
            }
        }
    }
}

data class CollectionUiState(
    val collection: List<BonsaiEntity> = emptyList(),
    val stats: CollectionStats = CollectionStats(),
    /**
     * Trees the dashboard surfaces as needing care, worst first. Today this is
     * driven purely by health (Critical, then Needs Care). As the Schedule and
     * Milestone features land, overdue reminders, an unset care schedule, and
     * undocumented trees fold into this same list — see [BonsaiEntity.needsCare].
     */
    val needsCare: List<BonsaiEntity> = emptyList(),
    /** Trees with no care schedule set up yet — surfaced as a gentle nudge. */
    val needsSetup: List<BonsaiEntity> = emptyList(),
    /** All care reminders across the collection, sorted by nextDueAt ascending. */
    val dueReminders: List<ReminderWithBonsai> = emptyList(),
    val isLoading: Boolean = false,
    val error: String? = null,
)

/** Whether a tree should appear in the dashboard's "Needs care" list. */
private fun BonsaiEntity.needsCare(): Boolean =
    HealthStatus.fromValue(health) != HealthStatus.HEALTHY

/** Sort key for the "Needs care" list: Critical (0) before Needs Care (1). */
private fun BonsaiEntity.careSeverity(): Int =
    when (HealthStatus.fromValue(health)) {
        HealthStatus.CRITICAL -> 0
        HealthStatus.NEEDS_CARE -> 1
        HealthStatus.HEALTHY -> 2
    }

/**
 * Aggregate counts for the collection dashboard. Derived from the collection
 * list, so it always stays in sync with what's on screen.
 */
data class CollectionStats(
    val total: Int = 0,
    val byHealth: Map<HealthStatus, Int> = emptyMap(),
    val byStage: Map<BonsaiStage, Int> = emptyMap(),
    val byAge: Map<AgeBucket, Int> = emptyMap(),
) {
    companion object {
        fun from(collection: List<BonsaiEntity>): CollectionStats {
            val currentYear = Year.now().value
            return CollectionStats(
                total = collection.size,
                byHealth = collection.groupingBy { HealthStatus.fromValue(it.health) }.eachCount(),
                byStage = collection.groupingBy { BonsaiStage.fromValue(it.stage) }.eachCount(),
                byAge = collection.groupingBy { AgeBucket.of(it.acquiredYear, currentYear) }.eachCount(),
            )
        }
    }
}

/** Coarse age buckets for the dashboard's Age view, based on `acquiredYear`. */
enum class AgeBucket(val label: String) {
    UNDER_5("Under 5 yrs"),
    FIVE_TO_10("5–10 yrs"),
    TEN_TO_20("10–20 yrs"),
    OVER_20("20+ yrs"),
    UNKNOWN("Unknown");

    companion object {
        fun of(acquiredYear: Int?, currentYear: Int): AgeBucket {
            if (acquiredYear == null) return UNKNOWN
            return when (currentYear - acquiredYear) {
                in Int.MIN_VALUE..4 -> UNDER_5
                in 5..9 -> FIVE_TO_10
                in 10..19 -> TEN_TO_20
                else -> OVER_20
            }
        }
    }
}
