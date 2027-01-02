package ch.rezeptli.app.presentation.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Style
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.ShoppingCart
import androidx.compose.material.icons.outlined.Style
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import ch.rezeptli.app.R
import ch.rezeptli.app.presentation.common.components.IconMotion
import ch.rezeptli.app.presentation.common.components.MotionIcon
import ch.rezeptli.app.presentation.common.components.popOnChange
import ch.rezeptli.app.presentation.common.components.shrinkToFit
import ch.rezeptli.app.presentation.common.components.widestOf

/**
 * Die fuenf Orte, die immer erreichbar sind.
 *
 * Der Plan steht vorn: Die App beantwortet die Frage "was koche ich diese Woche". Wischen
 * ist der Weg zu Ideen, neuen wie eigenen - allein oder zu zweit -, Rezepte die Sammlung, und
 * unter Vorlieben steht alles, was die App ueber einen weiss. Einen eigenen Tab
 * "Einstellungen" gibt es nicht mehr: Das Wort brach in der Leiste um, und was dort stand,
 * waren ohnehin Vorlieben.
 *
 * Der Einkauf hat seinen eigenen Platz. Er hing frueher als Symbol an der Rezeptliste -
 * dabei geht man mit der Einkaufsliste in den Laden, nicht mit der Sammlung.
 *
 * Jedes Symbol hat seine eigene kleine Bewegung, wenn man den Tab waehlt: Der Kalender
 * blaettert um, die Karten wackeln, das Buch huepft, der Wagen ruckelt, die Regler schieben.
 */
enum class TabZiel(
    val route: String,
    val icon: ImageVector,
    val selectedIcon: ImageVector,
    val motion: IconMotion,
    val labelRes: Int,
) {
    PLAN(
        Destinations.PLAN,
        Icons.Outlined.CalendarMonth,
        Icons.Filled.CalendarMonth,
        IconMotion.FLIP,
        R.string.tab_plan,
    ),
    WISCHEN(Destinations.DECK, Icons.Outlined.Style, Icons.Filled.Style, IconMotion.WIGGLE, R.string.tab_wischen),
    REZEPTE(
        Destinations.RECIPE_LIST,
        Icons.AutoMirrored.Outlined.MenuBook,
        Icons.AutoMirrored.Filled.MenuBook,
        IconMotion.HOP,
        R.string.tab_rezepte,
    ),
    EINKAUF(
        Destinations.SHOPPING_LIST,
        Icons.Outlined.ShoppingCart,
        Icons.Filled.ShoppingCart,
        IconMotion.WIGGLE,
        R.string.tab_einkauf,
    ),
    VORLIEBEN(
        Destinations.PREFERENCES,
        Icons.Outlined.Tune,
        Icons.Filled.Tune,
        IconMotion.SLIDE,
        R.string.tab_vorlieben,
    ),
}

/** Auf welchen Bildschirmen die Leiste steht - ueberall sonst waere sie im Weg. */
fun zeigtLeiste(route: String?): Boolean = TabZiel.entries.any { it.route == route }

/**
 * Wechselt auf einen Tab - von der Leiste aus oder von einem Knopf wie "Einkaufsliste oeffnen".
 *
 * Ein Tab-Wechsel soll keinen Stapel aufbauen: Zurueck fuehrt vom Tab immer auf den Start,
 * nicht durch die Wechselhistorie.
 *
 * Ein Tab bekommt zurueck, was in ihm offen war - nur der Plan nicht. Er liegt unter allen
 * anderen, und was ueber ihm lag, legt die Navigation unter seinem Namen ab. Ihn
 * "wiederherzustellen" holte genau den Bildschirm zurueck, den man gerade verlassen wollte: Nach
 * einem geteilten Rezept oder einem gescheiterten Bau tat der Tab "Plan" darum gar nichts.
 */
fun NavHostController.openTab(ziel: TabZiel) {
    navigate(ziel.route) {
        popUpTo(Destinations.PLAN) { saveState = true }
        launchSingleTop = true
        restoreState = ziel != TabZiel.PLAN
    }
}

/**
 * Fuehrt nach dem Speichern eines Imports in die Sammlung.
 *
 * Der Import ist damit erledigt und faellt vom Stapel - auch wenn er ueber "Teilen" kam und unter
 * ihm weder die Sammlung liegt noch, vor der Einrichtung, der Plan. Sonst laege er unter der Liste,
 * und "Zurueck" boete das schon gespeicherte Rezept noch einmal zum Speichern an.
 */
fun NavHostController.openRecipesAfterImport() {
    popBackStack(Destinations.RECIPE_IMPORT, inclusive = true)
    navigate(Destinations.RECIPE_LIST) { popUpTo(Destinations.PLAN) }
}

/**
 * Fuehrt nach dem Bauen zum Plan.
 *
 * Liegt er schon weiter unten - gebaut wurde von dort oder aus den Vorlieben -, geht es zu ihm
 * zurueck. Frueher kam ein zweiter obendrauf: "Zurueck" fuehrte vom Plan zu den Vorlieben und von
 * dort wieder zum Plan.
 */
fun NavHostController.openPlanAfterBuild() {
    if (popBackStack(Destinations.PLAN, inclusive = false)) return
    navigate(Destinations.PLAN) {
        popUpTo(Destinations.PLAN_BUILD) { inclusive = true }
        launchSingleTop = true
    }
}

/**
 * [openShoppingItems] steht als Zahl am Einkaufswagen - so sieht man von ueberall, ob noch
 * etwas zu besorgen ist. Vorgelesen wird sie als Zustand des Tabs: Was am Symbol haengt, laesst
 * Material weg, sobald ein Tab beschriftet ist.
 */
@Composable
fun RezeptliBottomBar(
    navController: NavHostController,
    modifier: Modifier = Modifier,
    openShoppingItems: Int = 0,
) {
    val backStackEntry by navController.currentBackStackEntryAsState()
    val aktuell = backStackEntry?.destination?.route
    val offenVorgelesen = pluralStringResource(R.plurals.shopping_open_badge, openShoppingItems, openShoppingItems)
    val stil = MaterialTheme.typography.labelMedium
    val breitestes = widestOf(TabZiel.entries.map { stringResource(it.labelRes) }, stil)

    NavigationBar(
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
        tonalElevation = 0.dp,
    ) {
        TabZiel.entries.forEach { ziel ->
            val ausgewaehlt = aktuell == ziel.route
            val offen = if (ziel == TabZiel.EINKAUF) openShoppingItems else 0
            NavigationBarItem(
                modifier = if (offen > 0) Modifier.semantics { stateDescription = offenVorgelesen } else Modifier,
                selected = ausgewaehlt,
                onClick = { if (aktuell != ziel.route) navController.openTab(ziel) },
                icon = {
                    BadgedBox(
                        badge = {
                            if (offen > 0) {
                                Badge(modifier = Modifier.popOnChange(offen)) {
                                    Text(if (offen > MAX_BADGE) "$MAX_BADGE+" else offen.toString())
                                }
                            }
                        },
                    ) {
                        // Der Umriss wird beim Waehlen zur gefuellten Form - und bewegt sich dabei.
                        // Beim Abwaehlen bleibt er ruhig: null loest keine Bewegung aus.
                        MotionIcon(
                            imageVector = if (ausgewaehlt) ziel.selectedIcon else ziel.icon,
                            contentDescription = null,
                            motion = ziel.motion,
                            trigger = if (ausgewaehlt) true else null,
                        )
                    }
                },
                label = {
                    // Eine Zeile, immer: Ein umbrechendes Etikett schiebt die ganze Leiste hoeher. Mit grosser
                    // Schrift stand dann aber "Vorlieb" und "Einkau" da. Nun werden alle fuenf gleich viel kleiner,
                    // bis auch das laengste passt.
                    Text(
                        text = stringResource(ziel.labelRes),
                        style = stil,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.shrinkToFit(breitestes, LABEL_SHARE),
                    )
                },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    selectedTextColor = MaterialTheme.colorScheme.onSurface,
                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                ),
            )
        }
    }
}

/** Ein Hauch Luft, damit die Nachbarn nicht aneinanderstossen. */
private const val LABEL_SHARE = 0.96f

/** Mehr Stellen passen nicht in den Punkt am Symbol - und ab hier ist es ohnehin "viel". */
private const val MAX_BADGE = 99
