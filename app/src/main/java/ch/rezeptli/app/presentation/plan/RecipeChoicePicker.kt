package ch.rezeptli.app.presentation.plan

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import ch.rezeptli.app.R
import ch.rezeptli.app.domain.plan.PlanOffer
import ch.rezeptli.app.domain.profile.RecipeChoice
import ch.rezeptli.app.presentation.common.theme.Tokens

/**
 * Woraus der Wochenplan entsteht - genau eine Auswahl, mit einem Satz dazu.
 *
 * Mit [offer] steht bei jeder Auswahl, wie viele Gerichte sie hergibt. Reicht die gewaehlte
 * nicht fuer die ganze Woche, sagt sie in derselben Zeile, womit aufgefuellt wird - unter der
 * Liste waere der Satz auf kleinen Telefonen erst nach dem Rollen zu sehen. Eine Auswahl ohne
 * ein einziges Gericht laesst sich nicht antippen.
 */
@Composable
fun RecipeChoicePicker(
    selected: RecipeChoice,
    onSelect: (RecipeChoice) -> Unit,
    modifier: Modifier = Modifier,
    offer: PlanOffer? = null,
) {
    Column(modifier = modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        RecipeChoice.entries.forEach { choice ->
            val waehlbar = offer?.isAvailable(choice) ?: true
            val farbe = MaterialTheme.colorScheme.onSurface
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .clip(Tokens.Radius.MdShape)
                    .selectable(
                        selected = choice == selected,
                        enabled = waehlbar,
                        role = Role.RadioButton,
                        onClick = { onSelect(choice) },
                    ).padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Die ganze Zeile schaltet - der Knopf ist nur die Anzeige.
                RadioButton(selected = choice == selected, onClick = null, enabled = waehlbar)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(choice.labelRes()),
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (waehlbar) farbe else farbe.copy(alpha = DISABLED_ALPHA),
                    )
                    Text(
                        text = choice.detail(offer),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                            .copy(alpha = if (waehlbar) 1f else DISABLED_ALPHA),
                    )
                    if (offer != null && choice == selected && offer.isShort(choice)) ShortNote(choice, offer)
                }
            }
        }
    }
}

/** Fuer wie viele Mahlzeiten die Auswahl reicht - und was danach kommt. */
@Composable
private fun ShortNote(choice: RecipeChoice, offer: PlanOffer) {
    val text = if (choice == RecipeChoice.HAEUFIG_GEKOCHT) {
        R.string.auswahl_reicht_nicht_gekocht
    } else {
        R.string.auswahl_reicht_nicht_gespeichert
    }
    Text(
        text = stringResource(text, offer.reach(choice) ?: 0, offer.meals),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 2.dp),
    )
}

/** Der Name einer Auswahl - derselbe im Wochenplan, in den Vorlieben und beim Wischen. */
internal fun RecipeChoice.labelRes(): Int = when (this) {
    RecipeChoice.GEMISCHT -> R.string.auswahl_gemischt
    RecipeChoice.HAEUFIG_GEKOCHT -> R.string.auswahl_gekocht
    RecipeChoice.GESPEICHERT -> R.string.auswahl_gespeichert
    RecipeChoice.NEU -> R.string.auswahl_neu
}

@Composable
private fun RecipeChoice.detail(offer: PlanOffer?): String = when (this) {
    RecipeChoice.GEMISCHT -> stringResource(R.string.auswahl_gemischt_text)

    RecipeChoice.HAEUFIG_GEKOCHT -> when (val anzahl = offer?.cooked) {
        null -> stringResource(R.string.auswahl_gekocht_text)
        0 -> stringResource(R.string.auswahl_gekocht_leer)
        else -> pluralStringResource(R.plurals.auswahl_gekocht_anzahl, anzahl, anzahl)
    }

    RecipeChoice.GESPEICHERT -> when (val anzahl = offer?.saved) {
        null -> stringResource(R.string.auswahl_gespeichert_text)
        0 -> stringResource(R.string.auswahl_gespeichert_leer)
        else -> pluralStringResource(R.plurals.auswahl_gespeichert_anzahl, anzahl, anzahl)
    }

    RecipeChoice.NEU -> stringResource(R.string.auswahl_neu_text)
}

private const val DISABLED_ALPHA = 0.38f
