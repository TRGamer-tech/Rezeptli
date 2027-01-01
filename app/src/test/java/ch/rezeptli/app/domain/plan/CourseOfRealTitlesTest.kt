package ch.rezeptli.app.domain.plan

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

/** Titel, wie sie in den Verzeichnissen der Quellen stehen - und was sie meinen. */
class CourseOfRealTitlesTest {
    private val classifier = RecipeClassifier()

    @ParameterizedTest
    @CsvSource(
        "Rosinen Gugelhupf, DESSERT",
        "Gugelhopf Mit Kirschen, DESSERT",
        "Rumgugelhupf, DESSERT",
        "Walnuss Bananen Guglhupf, DESSERT",
        "Mini Gugelhupfe Mit Ribiseln, DESSERT",
        "Speck Gugelhopf, HAUPTGERICHT",
        "Chorizo Oliven Gugelhopf, HAUPTGERICHT",
        "Pikanter Gugelhupf, HAUPTGERICHT",
        "Krabbencocktail Mit Weintrauben, HAUPTGERICHT",
        "Shrimpcocktail An Rahmmeerrettich, HAUPTGERICHT",
        "Hummerkrabben Cocktail, HAUPTGERICHT",
        "Crevetten Avocado Cocktail, HAUPTGERICHT",
        "Erdbeer Cocktail, GETRAENK",
        "Gin Tonic, GETRAENK",
    )
    fun `der Titel sagt, was es ist`(titel: String, course: Course) {
        assertEquals(course, classifier.classifyTitle(titel).course)
    }
}
