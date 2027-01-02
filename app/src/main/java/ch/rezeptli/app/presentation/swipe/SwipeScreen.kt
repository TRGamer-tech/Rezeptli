package ch.rezeptli.app.presentation.swipe

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ch.rezeptli.app.R
import ch.rezeptli.app.domain.model.RecipeSummary
import ch.rezeptli.app.presentation.common.ObserveAsEvents
import ch.rezeptli.app.presentation.common.components.BouncyIconButton
import ch.rezeptli.app.presentation.common.components.BouncyTextButton
import ch.rezeptli.app.presentation.common.components.EmptyState
import ch.rezeptli.app.presentation.common.components.RezeptliLoader
import ch.rezeptli.app.presentation.common.components.RezeptliProgressBar
import ch.rezeptli.app.presentation.common.components.RezeptliTopBar
import kotlinx.coroutines.launch

/** Der Swipe-Modus: ein Rezept pro Karte, wischen oder tippen. */
@Composable
fun SwipeRoute(
    onBack: () -> Unit,
    onShowResults: (Long) -> Unit,
    viewModel: SwipeViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val undoMessage = stringResource(R.string.swipe_undo_done)

    ObserveAsEvents(viewModel.events) { event ->
        when (event) {
            is SwipeEvent.ShowResults -> onShowResults(event.sessionId)
            SwipeEvent.Exit -> onBack()
            SwipeEvent.UndoDone -> scope.launch { snackbarHostState.showSnackbar(undoMessage) }
        }
    }

    SwipeScreen(
        uiState = uiState,
        snackbarHostState = snackbarHostState,
        onSwiped = { recipe, liked -> viewModel.onSwipe(recipe.id, liked) },
        onUndo = viewModel::onUndo,
        onInfo = viewModel::onInfoRequest,
        onInfoDismiss = viewModel::onInfoDismiss,
        onShowResults = viewModel::onShowResults,
        onExitRequest = viewModel::onExitRequest,
        onExitDismiss = viewModel::onExitDismiss,
        onExitConfirm = viewModel::onExitConfirm,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SwipeScreen(
    uiState: SwipeUiState,
    snackbarHostState: SnackbarHostState,
    onSwiped: (RecipeSummary, Boolean) -> Unit,
    onUndo: () -> Unit,
    onInfo: (Long) -> Unit,
    onInfoDismiss: () -> Unit,
    onShowResults: () -> Unit,
    onExitRequest: () -> Unit,
    onExitDismiss: () -> Unit,
    onExitConfirm: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cardStackState = rememberSwipeCardStackState()

    // Ein Wisch vom Bildschirmrand ist schnell passiert, wo ohnehin gewischt wird. Er fragt darum
    // wie das Kreuz, statt die Runde zu beenden.
    BackHandler(enabled = uiState.decidedCount > 0, onBack = onExitRequest)

    uiState.info?.let { info -> RecipeInfoSheet(info = info, onDismiss = onInfoDismiss) }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            RezeptliTopBar(
                title = stringResource(R.string.swipe_title),
                navigationIcon = {
                    BouncyIconButton(onClick = onExitRequest) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = stringResource(R.string.swipe_finish),
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                when {
                    uiState.isLoading -> RezeptliLoader()

                    uiState.isFinished -> EmptyState(
                        icon = Icons.Filled.DoneAll,
                        title = stringResource(R.string.swipe_nothing_left),
                        message = stringResource(
                            R.string.swipe_progress,
                            uiState.decidedCount,
                            uiState.totalCount,
                        ),
                        primaryActionLabel = stringResource(R.string.swipe_show_results),
                        onPrimaryAction = onShowResults,
                        // Auch die letzte Karte kann ein Versehen gewesen sein.
                        secondaryActionLabel = stringResource(
                            R.string.wischen_zuruecknehmen,
                        ).takeIf { uiState.canUndo },
                        onSecondaryAction = onUndo.takeIf { uiState.canUndo },
                        modifier = Modifier.fillMaxSize(),
                    )

                    else -> SwipeLayout(
                        progress = {
                            SwipeProgress(
                                decided = uiState.decidedCount,
                                total = uiState.totalCount,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                            )
                        },
                        stack = { platz ->
                            SwipeCardStack(
                                cards = uiState.cards,
                                onSwiped = onSwiped,
                                state = cardStackState,
                                onInfo = { recipe -> onInfo(recipe.id) },
                                badge = { recipe ->
                                    if (recipe.cookCount > 0) {
                                        stringResource(R.string.herkunft_gekocht, recipe.cookCount)
                                    } else {
                                        null
                                    }
                                },
                                modifier = platz.padding(horizontal = 20.dp, vertical = 8.dp),
                            )
                        },
                        buttons = {
                            // Der Rueckweg sitzt zwischen Nein und Ja - dort, wo der Daumen ohnehin ist.
                            SwipeDecisionButtons(
                                onNo = { cardStackState.swipe(false) },
                                onYes = { cardStackState.swipe(true) },
                                onUndo = onUndo,
                                canUndo = uiState.canUndo,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 20.dp),
                            )
                        },
                    )
                }
            }

            // Oben statt unten: Dort lag die Meldung auf "Nein" und "Ja", und wer eine Karte zurueckholte,
            // um gleich neu zu entscheiden, tippte ins Leere.
            SnackbarHost(snackbarHostState, modifier = Modifier.align(Alignment.TopCenter))
        }
    }

    if (uiState.isExitDialogVisible) {
        AlertDialog(
            onDismissRequest = onExitDismiss,
            title = { Text(stringResource(R.string.swipe_exit_title)) },
            text = { Text(stringResource(R.string.swipe_exit_message)) },
            confirmButton = {
                BouncyTextButton(onClick = onExitConfirm) {
                    Text(stringResource(R.string.swipe_exit_confirm))
                }
            },
            dismissButton = {
                BouncyTextButton(onClick = onExitDismiss) {
                    Text(stringResource(R.string.swipe_exit_keep))
                }
            },
        )
    }
}

@Composable
private fun SwipeProgress(
    decided: Int,
    total: Int,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = stringResource(R.string.swipe_progress, decided, total),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        RezeptliProgressBar(
            progress = if (total == 0) 0f else decided.toFloat() / total.toFloat(),
        )
    }
}
