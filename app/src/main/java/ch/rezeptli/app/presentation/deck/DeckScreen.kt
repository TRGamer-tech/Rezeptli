package ch.rezeptli.app.presentation.deck

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ch.rezeptli.app.R
import ch.rezeptli.app.domain.deck.DeckEntry
import ch.rezeptli.app.domain.plan.CourseChoice
import ch.rezeptli.app.domain.profile.RecipeChoice
import ch.rezeptli.app.presentation.common.components.BouncyButton
import ch.rezeptli.app.presentation.common.components.BouncyFilledTonalButton
import ch.rezeptli.app.presentation.common.components.BouncyOutlinedButton
import ch.rezeptli.app.presentation.common.components.BouncyTextButton
import ch.rezeptli.app.presentation.common.components.ConfettiBurst
import ch.rezeptli.app.presentation.common.components.EmptyState
import ch.rezeptli.app.presentation.common.components.IconMotion
import ch.rezeptli.app.presentation.common.components.MotionIcon
import ch.rezeptli.app.presentation.common.components.RecipeImage
import ch.rezeptli.app.presentation.common.components.RezeptliFilterChip
import ch.rezeptli.app.presentation.common.components.RezeptliLoader
import ch.rezeptli.app.presentation.common.components.RezeptliProgressBar
import ch.rezeptli.app.presentation.common.components.RezeptliTopBar
import ch.rezeptli.app.presentation.common.components.SectionCard
import ch.rezeptli.app.presentation.common.components.entrance
import ch.rezeptli.app.presentation.common.components.popOnChange
import ch.rezeptli.app.presentation.common.components.rememberEntranceState
import ch.rezeptli.app.presentation.common.theme.RezeptliTheme
import ch.rezeptli.app.presentation.common.theme.Tokens
import ch.rezeptli.app.presentation.common.theme.cardSurface
import ch.rezeptli.app.presentation.plan.labelRes
import ch.rezeptli.app.presentation.swipe.RecipeInfoSheet
import ch.rezeptli.app.presentation.swipe.SwipeCardStack
import ch.rezeptli.app.presentation.swipe.SwipeDecisionButtons
import ch.rezeptli.app.presentation.swipe.SwipeLayout
import ch.rezeptli.app.presentation.swipe.rememberSwipeCardStackState

/**
 * Der Einstieg in die App: wischen, nicht suchen.
 *
 * Der Stapel kommt aus dem Rezeptverzeichnis, aus der eigenen Sammlung oder aus beidem und
 * richtet sich nach dem, was im Onboarding angegeben wurde. Vor jeder Runde steht die Frage,
 * wie viele Gerichte es werden sollen - danach zaehlt die Runde mit und hoert von selbst auf.
 */
@Composable
fun DeckRoute(
    onOpenTogether: () -> Unit,
    onLeave: () -> Unit = {},
    onOpenPlan: () -> Unit = {},
    viewModel: DeckViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var abbrechenFragen by remember { mutableStateOf(false) }

    // Mitten im Wischen fuehrt "Zurueck" nicht einfach hinaus: Ein versehentlicher Wisch
    // vom Bildschirmrand haette sonst die ganze Runde samt Auswahl gekostet.
    val etwasZuVerlieren = uiState.step == DeckStep.WISCHEN || uiState.hasUnusedFinds
    BackHandler(enabled = etwasZuVerlieren) { abbrechenFragen = true }

    if (abbrechenFragen) {
        AlertDialog(
            onDismissRequest = { abbrechenFragen = false },
            title = { Text(stringResource(R.string.stapel_verlassen_titel)) },
            text = { Text(stringResource(R.string.stapel_verlassen_text)) },
            confirmButton = {
                BouncyTextButton(onClick = { abbrechenFragen = false }) {
                    Text(stringResource(R.string.stapel_weiterwischen))
                }
            },
            dismissButton = {
                BouncyTextButton(onClick = {
                    abbrechenFragen = false
                    viewModel.onRestart()
                    onLeave()
                }) {
                    Text(stringResource(R.string.stapel_verlassen), color = MaterialTheme.colorScheme.error)
                }
            },
        )
    }

    DeckScreen(
        uiState = uiState,
        onTargetChange = viewModel::onTargetChange,
        onCourseChange = viewModel::onCourseChange,
        onChoiceChange = viewModel::onChoiceChange,
        onStart = viewModel::onStart,
        onSwiped = viewModel::onSwiped,
        onUndo = viewModel::onUndo,
        onInfo = viewModel::onInfoRequest,
        onInfoDismiss = viewModel::onInfoDismiss,
        onFinishEarly = viewModel::onFinishEarly,
        onRestart = viewModel::onRestart,
        onKeep = viewModel::onKeepLiked,
        onPlan = viewModel::onPlanLiked,
        onReplaceInPlan = viewModel::onReplaceInPlan,
        onKeepPlanAsIs = viewModel::onKeepPlanAsIs,
        onOpenPlan = {
            viewModel.onRestart()
            onOpenPlan()
        },
        onTogether = {
            viewModel.prepareTogether()
            onOpenTogether()
        },
        // Ohne eigene Runde davor: einfach eine gemeinsame eroeffnen oder einer beitreten.
        onTogetherDirect = onOpenTogether,
    )
}

@Composable
fun DeckScreen(
    uiState: DeckUiState,
    onTargetChange: (Int?) -> Unit,
    onCourseChange: (CourseChoice) -> Unit,
    onStart: () -> Unit,
    onSwiped: (DeckEntry, Boolean) -> Unit,
    onUndo: () -> Unit,
    onInfo: (Long) -> Unit,
    onInfoDismiss: () -> Unit,
    onFinishEarly: () -> Unit,
    onRestart: () -> Unit,
    onKeep: () -> Unit,
    onTogether: () -> Unit,
    modifier: Modifier = Modifier,
    onTogetherDirect: () -> Unit = {},
    onChoiceChange: (RecipeChoice) -> Unit = {},
    onPlan: () -> Unit = {},
    onReplaceInPlan: () -> Unit = {},
    onKeepPlanAsIs: () -> Unit = {},
    onOpenPlan: () -> Unit = {},
) {
    val motion = RezeptliTheme.motion

    uiState.info?.let { info -> RecipeInfoSheet(info = info, onDismiss = onInfoDismiss) }
    if (uiState.outcome.askToReplace > 0) {
        WeekFullDialog(count = uiState.outcome.askToReplace, onReplace = onReplaceInPlan, onKeep = onKeepPlanAsIs)
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            RezeptliTopBar(
                title = stringResource(R.string.stapel_titel),
                actions = {
                    if (uiState.step == DeckStep.WISCHEN && uiState.target != null) {
                        BouncyTextButton(onClick = onFinishEarly) {
                            Text(stringResource(R.string.stapel_genug))
                        }
                    }
                },
            )
        },
    ) { padding ->
        // Jeder Schritt der Runde kommt mit einer kleinen Bewegung herein - der Wechsel
        // von der Frage zum Stapel zur Ausbeute soll sich wie ein Weitergehen anfuehlen.
        AnimatedContent(
            targetState = uiState.step,
            transitionSpec = { motion.enter() togetherWith motion.exit() },
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            label = "runde",
        ) { step ->
            when (step) {
                DeckStep.ANZAHL -> TargetStep(
                    uiState = uiState,
                    onTargetChange = onTargetChange,
                    onCourseChange = onCourseChange,
                    onChoiceChange = onChoiceChange,
                    onStart = onStart,
                    onTogether = onTogetherDirect,
                )

                DeckStep.LADEN -> RezeptliLoader(message = stringResource(R.string.laden_stapel))

                DeckStep.WISCHEN -> SwipingStep(
                    uiState = uiState,
                    onSwiped = onSwiped,
                    onUndo = onUndo,
                    onInfo = onInfo,
                    onFinishEarly = onFinishEarly,
                )

                DeckStep.FERTIG -> ResultStep(
                    uiState = uiState,
                    onKeep = onKeep,
                    onPlan = onPlan,
                    onOpenPlan = onOpenPlan,
                    onTogether = onTogether,
                    onRestart = onRestart,
                )
            }
        }
    }
}

/**
 * Die Fragen vor jeder Runde: woraus, wie viele Gerichte, und Essen oder Getraenke?
 *
 * Alle sind vorbelegt. Darum steht "Losgehts" fest am unteren Rand, waehrend die Fragen
 * darueber rollen: Wer nichts aendern will, soll den Knopf nicht erst suchen muessen.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TargetStep(
    uiState: DeckUiState,
    onTargetChange: (Int?) -> Unit,
    onCourseChange: (CourseChoice) -> Unit,
    onChoiceChange: (RecipeChoice) -> Unit,
    onStart: () -> Unit,
    onTogether: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Questions(
            uiState = uiState,
            onTargetChange = onTargetChange,
            onCourseChange = onCourseChange,
            onChoiceChange = onChoiceChange,
            onTogether = onTogether,
            modifier = Modifier.weight(1f),
        )
        StartBar(uiState = uiState, onStart = onStart)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Questions(
    uiState: DeckUiState,
    onTargetChange: (Int?) -> Unit,
    onCourseChange: (CourseChoice) -> Unit,
    onChoiceChange: (RecipeChoice) -> Unit,
    onTogether: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        // Zuerst, worum es ueberhaupt geht: Neues entdecken oder unter Bekanntem waehlen.
        SectionCard(title = stringResource(R.string.stapel_auswahl_frage), index = 0) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                DECK_CHOICES.forEach { auswahl ->
                    RezeptliFilterChip(
                        selected = uiState.choice == auswahl,
                        onClick = { onChoiceChange(auswahl) },
                        label = stringResource(auswahl.labelRes()),
                    )
                }
            }
            Text(
                stringResource(uiState.choice.deckHintRes()),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        SectionCard(title = stringResource(R.string.stapel_anzahl_frage), index = 1) {
            Text(
                stringResource(R.string.stapel_anzahl_hinweis),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                TARGET_OPTIONS.forEach { anzahl ->
                    RezeptliFilterChip(
                        selected = uiState.target == anzahl,
                        onClick = { onTargetChange(anzahl) },
                        label = pluralStringResource(R.plurals.stapel_gerichte, anzahl, anzahl),
                    )
                }
                RezeptliFilterChip(
                    selected = uiState.target == null,
                    onClick = { onTargetChange(null) },
                    label = stringResource(R.string.stapel_endlos),
                )
            }
        }

        SectionCard(title = stringResource(R.string.stapel_art_frage), index = 2) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                CourseChoice.entries.forEach { art ->
                    RezeptliFilterChip(
                        selected = uiState.course == art,
                        onClick = { onCourseChange(art) },
                        label = stringResource(art.labelRes()),
                    )
                }
            }
        }

        // Die gemeinsame Runde steht gleich hier: Wer einen Code bekommen hat, soll nicht
        // erst allein wischen muessen, um beitreten zu koennen.
        BouncyOutlinedButton(
            onClick = onTogether,
            modifier = Modifier
                .entrance(3)
                .fillMaxWidth()
                .heightIn(min = 52.dp),
        ) {
            Icon(imageVector = Icons.Filled.Group, contentDescription = null, modifier = Modifier.size(20.dp))
            Text(text = stringResource(R.string.stapel_zu_zweit), modifier = Modifier.padding(start = 8.dp))
        }
    }
}

/** "Losgehts" - und direkt darueber, warum es beim letzten Mal nicht losging. */
@Composable
private fun StartBar(uiState: DeckUiState, onStart: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (uiState.loadFailed || uiState.nothingFits) {
            Text(
                stringResource(
                    when {
                        uiState.loadFailed -> R.string.stapel_kein_vorrat
                        uiState.choice == RecipeChoice.HAEUFIG_GEKOCHT -> R.string.stapel_nichts_gekocht
                        uiState.choice == RecipeChoice.GESPEICHERT -> R.string.stapel_nichts_gespeichert
                        else -> R.string.stapel_nichts_passendes
                    },
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
        BouncyButton(
            onClick = onStart,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp),
        ) {
            Text(stringResource(R.string.stapel_losgehts), style = MaterialTheme.typography.titleMedium)
            MotionIcon(
                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                contentDescription = null,
                motion = IconMotion.SLIDE,
                playOnAppear = true,
                modifier = Modifier
                    .padding(start = 8.dp)
                    .size(20.dp),
            )
        }
    }
}

/** Neues steht vorn: Dafuer ist der Tab da. Das Eigene folgt, gemischt zum Schluss. */
private val DECK_CHOICES = listOf(
    RecipeChoice.NEU,
    RecipeChoice.GESPEICHERT,
    RecipeChoice.HAEUFIG_GEKOCHT,
    RecipeChoice.GEMISCHT,
)

private fun RecipeChoice.deckHintRes(): Int = when (this) {
    RecipeChoice.NEU -> R.string.stapel_nur_neues
    RecipeChoice.GESPEICHERT -> R.string.stapel_nur_eigene
    RecipeChoice.HAEUFIG_GEKOCHT -> R.string.stapel_nur_gekochte
    RecipeChoice.GEMISCHT -> R.string.stapel_gemischt
}

/** Die Benennung der drei Moeglichkeiten - hier, weil nur die Oberflaeche Texte kennt. */
private fun CourseChoice.labelRes(): Int = when (this) {
    CourseChoice.ESSEN -> R.string.stapel_art_essen
    CourseChoice.GETRAENKE -> R.string.stapel_art_getraenke
    CourseChoice.BEIDES -> R.string.stapel_art_beides
}

@Composable
private fun SwipingStep(
    uiState: DeckUiState,
    onSwiped: (DeckEntry, Boolean) -> Unit,
    onUndo: () -> Unit,
    onInfo: (Long) -> Unit,
    onFinishEarly: () -> Unit,
) {
    val stapel = rememberSwipeCardStackState()
    SwipeLayout(
        progress = { DeckProgress(uiState = uiState) },
        stack = { platz ->
            if (uiState.isEmpty) {
                // Die naechsten Karten werden noch geprueft oder ihre Bilder geholt.
                RezeptliLoader(modifier = platz)
            } else {
                SwipeCardStack(
                    cards = uiState.remainingCards,
                    onSwiped = { summary, liked ->
                        // Der Stapel kennt nur RecipeSummary; die Kennung ist die Adresse.
                        val eintrag = uiState.cards.firstOrNull { it.url.hashCode().toLong() == summary.id }
                        if (eintrag != null) onSwiped(eintrag, liked)
                    },
                    state = stapel,
                    onInfo = { summary -> onInfo(summary.id) },
                    badge = { summary ->
                        when {
                            summary.cookCount > 0 -> stringResource(R.string.herkunft_gekocht, summary.cookCount)
                            uiState.isOwnCard(summary.id) -> stringResource(R.string.herkunft_gespeichert)
                            else -> null
                        }
                    },
                    modifier = platz.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        },
        buttons = {
            SwipeDecisionButtons(
                onNo = { stapel.swipe(false) },
                onYes = { stapel.swipe(true) },
                enabled = !uiState.isEmpty,
                onUndo = onUndo,
                canUndo = uiState.canUndo,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp),
            )

            // Ohne Ziel gibt es keine Zahl, bei der die Runde von selbst endet - dafuer
            // dieser eigene, gut sichtbare Knopf statt der kleinen Textschaltflaeche oben.
            if (uiState.target == null) {
                BouncyOutlinedButton(
                    onClick = onFinishEarly,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 20.dp, bottom = 12.dp)
                        .heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.stapel_fertig))
                }
            }
        },
    )
}

/** Zeigt leise mit, wie weit die Runde ist - ohne den Stapel zu verdecken. */
@Composable
private fun DeckProgress(uiState: DeckUiState) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            // Das Herz springt, sobald etwas Neues gefunden ist.
            Icon(
                imageVector = Icons.Filled.Favorite,
                contentDescription = null,
                tint = RezeptliTheme.accents.tomato,
                modifier = Modifier
                    .size(18.dp)
                    .popOnChange(uiState.foundCount),
            )
            val ziel = uiState.target
            Text(
                text = if (ziel != null) {
                    stringResource(R.string.stapel_fortschritt, uiState.foundCount, ziel)
                } else {
                    stringResource(R.string.stapel_fortschritt_endlos, uiState.foundCount)
                },
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (uiState.target != null) {
            RezeptliProgressBar(progress = uiState.progress, color = RezeptliTheme.accents.tomato)
        }
    }
}

/** Was die Runde ergeben hat, und was sich damit anfangen laesst. */
@Composable
private fun ResultStep(
    uiState: DeckUiState,
    onKeep: () -> Unit,
    onPlan: () -> Unit,
    onOpenPlan: () -> Unit,
    onTogether: () -> Unit,
    onRestart: () -> Unit,
) {
    if (uiState.liked.isEmpty()) {
        // Zwei verschiedene leere Enden: Nichts hat gefallen - oder es kam schlicht nichts mehr.
        EmptyState(
            icon = Icons.Filled.Restaurant,
            title = stringResource(
                if (uiState.exhausted) R.string.stapel_aufgebraucht_titel else R.string.stapel_nichts_titel,
            ),
            message = stringResource(
                if (uiState.exhausted) R.string.stapel_aufgebraucht_text else R.string.stapel_nichts_text,
            ),
            primaryActionLabel = stringResource(R.string.stapel_neue_runde),
            onPrimaryAction = onRestart,
            modifier = Modifier.fillMaxSize(),
        )
        return
    }

    val eintritt = rememberEntranceState()
    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "kopf") {
                Column(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.entrance(0, eintritt, "kopf"),
                ) {
                    Text(
                        text = pluralStringResource(
                            R.plurals.stapel_ergebnis_titel,
                            uiState.liked.size,
                            uiState.liked.size,
                        ),
                        style = MaterialTheme.typography.headlineMedium,
                    )
                    if (uiState.exhausted) {
                        Text(
                            text = stringResource(R.string.stapel_aufgebraucht),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            itemsIndexed(uiState.liked, key = { _, eintrag -> eintrag.url }) { index, eintrag ->
                LikedRow(
                    eintrag = eintrag,
                    modifier = Modifier.entrance(index + 1, eintritt, eintrag.url),
                )
            }

            item(key = "aktionen") {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .padding(top = 8.dp)
                        .entrance(uiState.liked.size + 1, eintritt, "aktionen"),
                ) {
                    ResultActions(uiState = uiState, onKeep = onKeep, onPlan = onPlan, onOpenPlan = onOpenPlan)

                    // Party-Modus: dieselbe Auswahl, aber zu zweit entschieden.
                    BouncyOutlinedButton(
                        onClick = onTogether,
                        enabled = !uiState.isSaving,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp),
                    ) {
                        MotionIcon(
                            imageVector = Icons.Filled.Group,
                            contentDescription = null,
                            motion = IconMotion.HOP,
                            playOnAppear = true,
                        )
                        Text(
                            text = stringResource(R.string.stapel_zu_zweit),
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }

                    BouncyTextButton(
                        onClick = onRestart,
                        // Waehrend geholt wird, soll niemand am Ergebnis vorbei weiterwischen.
                        enabled = !uiState.isSaving,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.stapel_neue_runde),
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }

        // Geschafft - ein kurzer Konfettiregen ueber der Ausbeute.
        ConfettiBurst(trigger = uiState.liked.size, modifier = Modifier.fillMaxSize())
    }
}

/**
 * Was mit der Ausbeute geschehen kann: in den Wochenplan, und Neues in die Sammlung.
 *
 * Beides schliesst sich nicht aus. Was erledigt ist, sagt eine Zeile, und der Knopf dazu
 * verschwindet - so bleibt am Ende nur stehen, was noch zu tun ist.
 */
@Composable
private fun ResultActions(uiState: DeckUiState, onKeep: () -> Unit, onPlan: () -> Unit, onOpenPlan: () -> Unit) {
    val outcome = uiState.outcome
    val breit = Modifier
        .fillMaxWidth()
        .heightIn(min = 52.dp)

    if (uiState.isSaving) {
        Text(
            text = if (uiState.toFetch == 0) {
                stringResource(R.string.stapel_plan_laeuft)
            } else {
                stringResource(R.string.stapel_speichern_laeuft, uiState.fetched, uiState.toFetch)
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    if (outcome.notSaved) {
        Text(
            text = stringResource(R.string.nicht_gespeichert),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
        )
    }

    outcome.planned?.let { plan ->
        OutcomeNote(plan.added, R.plurals.zuzweit_plan_dazu)
        OutcomeNote(plan.replaced, R.plurals.zuzweit_plan_ersetzt)
        OutcomeNote(plan.alreadyPlanned, R.plurals.zuzweit_plan_schon)
        if (outcome.askToReplace == 0) OutcomeNote(plan.noRoom.size, R.plurals.zuzweit_plan_kein_platz)
        if (plan.placed > 0) OutcomeText(stringResource(R.string.zuzweit_plan_einkauf))
    }
    OutcomeNote(outcome.kept, R.plurals.zuzweit_behalten_ergebnis)
    OutcomeNote(outcome.notLoaded, R.plurals.zuzweit_nicht_geladen)

    if (outcome.inPlan > 0) {
        BouncyButton(onClick = onOpenPlan, enabled = !uiState.isSaving, modifier = breit) {
            Text(stringResource(R.string.stapel_zum_plan))
        }
        // Ein Rezept liess sich nicht laden oder fand keinen Platz - der zweite Anlauf holt nur das nach.
        if (uiState.canPlan && outcome.inPlan < uiState.liked.size) {
            BouncyOutlinedButton(onClick = onPlan, enabled = !uiState.isSaving, modifier = breit) {
                Text(stringResource(R.string.zuzweit_erneut))
            }
        }
    } else if (uiState.canPlan) {
        BouncyButton(onClick = onPlan, enabled = !uiState.isSaving, modifier = breit) {
            Text(stringResource(R.string.stapel_in_den_plan))
        }
    }

    // Eigenes steht schon in der Sammlung - der Knopf kommt nur, wenn etwas Neues dabei ist.
    if (uiState.likedNew.isNotEmpty() && outcome.kept < uiState.likedNew.size) {
        BouncyFilledTonalButton(onClick = onKeep, enabled = !uiState.isSaving, modifier = breit) {
            Text(stringResource(R.string.stapel_speichern))
        }
    }
}

@Composable
private fun OutcomeNote(count: Int, textRes: Int) {
    if (count > 0) OutcomeText(pluralStringResource(textRes, count, count))
}

@Composable
private fun OutcomeText(text: String) {
    Text(text = text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Die Woche ist voll - ersetzt wird nur auf Wunsch. */
@Composable
private fun WeekFullDialog(count: Int, onReplace: () -> Unit, onKeep: () -> Unit) {
    AlertDialog(
        onDismissRequest = onKeep,
        title = { Text(stringResource(R.string.zuzweit_woche_voll_titel)) },
        text = { Text(pluralStringResource(R.plurals.stapel_woche_voll_text, count, count)) },
        confirmButton = {
            BouncyTextButton(onClick = onReplace) { Text(stringResource(R.string.zuzweit_woche_voll_ersetzen)) }
        },
        dismissButton = {
            BouncyTextButton(onClick = onKeep) { Text(stringResource(R.string.zuzweit_woche_voll_lassen)) }
        },
    )
}

/** Ein gemochtes Rezept: kleines Foto, Titel, Quelle. */
@Composable
private fun LikedRow(eintrag: DeckEntry, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .cardSurface(Tokens.Radius.LgShape)
            .padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RecipeImage(
            photoUri = eintrag.imageUrl,
            title = eintrag.title,
            modifier = Modifier
                .size(60.dp)
                .clip(Tokens.Radius.MdShape),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                eintrag.title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                if (eintrag.isOwn) stringResource(R.string.stapel_aus_sammlung) else eintrag.sourceName,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Icon(
            imageVector = Icons.Filled.Favorite,
            contentDescription = null,
            tint = RezeptliTheme.accents.tomato,
            modifier = Modifier.size(20.dp),
        )
    }
}
