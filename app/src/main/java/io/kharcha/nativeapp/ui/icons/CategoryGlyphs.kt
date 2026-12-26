package io.kharcha.nativeapp.ui.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import io.kharcha.logic.CategoryIconKey

/**
 * Hand-drawn clean-room glyphs for the category system. No third-party icon
 * set or brand artwork is bundled: everything is simple geometry on a 24dp
 * viewport, tinted by the caller.
 */

internal fun vectorGlyph(name: String, block: ImageVector.Builder.() -> Unit): ImageVector =
    ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply(block).build()

internal fun PathBuilder.circle(cx: Float, cy: Float, radius: Float) {
    moveTo(cx - radius, cy)
    arcTo(radius, radius, 0f, true, true, cx + radius, cy)
    arcTo(radius, radius, 0f, true, true, cx - radius, cy)
    close()
}

private val CoffeeGlyph: ImageVector = vectorGlyph("Kharcha.Category.Coffee") {
    path(fill = SolidColor(Color.Black)) {
        // Cup + handle.
        moveTo(4f, 8f); lineTo(15f, 8f); lineTo(14f, 18f); lineTo(5f, 18f); close()
        moveTo(15f, 10f); lineTo(19f, 10f); lineTo(19f, 15f); lineTo(15f, 15f); close()
        // Steam.
        moveTo(6f, 3f); lineTo(7.5f, 3f); lineTo(7.5f, 6f); lineTo(6f, 6f); close()
        moveTo(9f, 2f); lineTo(10.5f, 2f); lineTo(10.5f, 6f); lineTo(9f, 6f); close()
        moveTo(12f, 3f); lineTo(13.5f, 3f); lineTo(13.5f, 6f); lineTo(12f, 6f); close()
    }
}

private val FoodGlyph: ImageVector = vectorGlyph("Kharcha.Category.Food") {
    path(fill = SolidColor(Color.Black)) {
        // Fork: three tines and a handle.
        moveTo(4.5f, 3f); lineTo(6f, 3f); lineTo(6f, 8f); lineTo(4.5f, 8f); close()
        moveTo(6.75f, 3f); lineTo(8.25f, 3f); lineTo(8.25f, 8f); lineTo(6.75f, 8f); close()
        moveTo(9f, 3f); lineTo(10.5f, 3f); lineTo(10.5f, 8f); lineTo(9f, 8f); close()
        moveTo(6f, 8f); lineTo(7.5f, 8f); lineTo(7.5f, 21f); lineTo(6f, 21f); close()
        // Knife.
        moveTo(16f, 3f); lineTo(19f, 5f); lineTo(19f, 11f); lineTo(17.5f, 11f); lineTo(17.5f, 21f); lineTo(16f, 21f); close()
    }
}

private val GroceriesGlyph: ImageVector = vectorGlyph("Kharcha.Category.Groceries") {
    path(fill = SolidColor(Color.Black)) {
        moveTo(5f, 8f); lineTo(19f, 8f); lineTo(18f, 21f); lineTo(6f, 21f); close()
    }
    path(stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round) {
        moveTo(9f, 8f)
        curveTo(9f, 3.5f, 15f, 3.5f, 15f, 8f)
    }
}

private val TransportGlyph: ImageVector = vectorGlyph("Kharcha.Category.Transport") {
    path(fill = SolidColor(Color.Black)) {
        // Car body + cabin.
        moveTo(3f, 12f); lineTo(6f, 7f); lineTo(15f, 7f); lineTo(18f, 12f)
        lineTo(21f, 13f); lineTo(21f, 16f); lineTo(3f, 16f); lineTo(3f, 13f); close()
        circle(7f, 17f, 2f)
        circle(17f, 17f, 2f)
    }
}

private val TravelGlyph: ImageVector = vectorGlyph("Kharcha.Category.Travel") {
    path(fill = SolidColor(Color.Black)) {
        // Paper plane.
        moveTo(2f, 13f); lineTo(22f, 4f); lineTo(16f, 21f); lineTo(12f, 14f); close()
    }
}

private val SubscriptionsGlyph: ImageVector = vectorGlyph("Kharcha.Category.Subscriptions") {
    path(fill = SolidColor(Color.Black), pathFillType = PathFillType.EvenOdd) {
        // Screen frame with a play triangle knocked in.
        moveTo(4f, 5f); lineTo(20f, 5f); lineTo(20f, 19f); lineTo(4f, 19f); close()
        moveTo(6f, 7f); lineTo(6f, 17f); lineTo(18f, 17f); lineTo(18f, 7f); close()
        moveTo(10f, 9f); lineTo(15f, 12f); lineTo(10f, 15f); close()
    }
}

private val BillsGlyph: ImageVector = vectorGlyph("Kharcha.Category.Bills") {
    path(fill = SolidColor(Color.Black), pathFillType = PathFillType.EvenOdd) {
        // Receipt with a torn edge and knocked-out text lines.
        moveTo(6f, 3f); lineTo(18f, 3f); lineTo(18f, 21f); lineTo(15f, 19f)
        lineTo(12f, 21f); lineTo(9f, 19f); lineTo(6f, 21f); close()
        moveTo(8f, 7f); lineTo(16f, 7f); lineTo(16f, 8.4f); lineTo(8f, 8.4f); close()
        moveTo(8f, 10f); lineTo(16f, 10f); lineTo(16f, 11.4f); lineTo(8f, 11.4f); close()
        moveTo(8f, 13f); lineTo(13f, 13f); lineTo(13f, 14.4f); lineTo(8f, 14.4f); close()
    }
}

private val HealthGlyph: ImageVector = vectorGlyph("Kharcha.Category.Health") {
    path(fill = SolidColor(Color.Black)) {
        moveTo(10f, 3f); lineTo(14f, 3f); lineTo(14f, 10f); lineTo(21f, 10f); lineTo(21f, 14f)
        lineTo(14f, 14f); lineTo(14f, 21f); lineTo(10f, 21f); lineTo(10f, 14f); lineTo(3f, 14f)
        lineTo(3f, 10f); lineTo(10f, 10f); close()
    }
}

private val ShoppingGlyph: ImageVector = vectorGlyph("Kharcha.Category.Shopping") {
    path(fill = SolidColor(Color.Black), pathFillType = PathFillType.EvenOdd) {
        // Price tag with a punched hole.
        moveTo(3f, 11f); lineTo(11f, 3f); lineTo(21f, 3f); lineTo(21f, 13f); lineTo(13f, 21f); close()
        circle(17f, 7f, 2f)
    }
}

private val TransferGlyph: ImageVector = vectorGlyph("Kharcha.Category.Transfer") {
    path(fill = SolidColor(Color.Black)) {
        moveTo(4f, 7f); lineTo(15f, 7f); lineTo(15f, 4f); lineTo(21f, 8f)
        lineTo(15f, 12f); lineTo(15f, 9f); lineTo(4f, 9f); close()
        moveTo(20f, 15f); lineTo(9f, 15f); lineTo(9f, 12f); lineTo(3f, 16f)
        lineTo(9f, 20f); lineTo(9f, 17f); lineTo(20f, 17f); close()
    }
}

private val RefundGlyph: ImageVector = vectorGlyph("Kharcha.Category.Refund") {
    path(stroke = SolidColor(Color.Black), strokeLineWidth = 2.2f, strokeLineCap = StrokeCap.Round) {
        moveTo(6f, 12f)
        arcTo(6f, 6f, 0f, true, true, 18f, 12f)
    }
    path(fill = SolidColor(Color.Black)) {
        moveTo(3.5f, 9f); lineTo(9f, 9f); lineTo(6f, 13.5f); close()
    }
}

private val LoanGlyph: ImageVector = vectorGlyph("Kharcha.Category.Loan") {
    path(fill = SolidColor(Color.Black)) {
        // Institution: pediment, columns, base.
        moveTo(12f, 2.5f); lineTo(21f, 8f); lineTo(3f, 8f); close()
        moveTo(3f, 9f); lineTo(21f, 9f); lineTo(21f, 11f); lineTo(3f, 11f); close()
        moveTo(5f, 12f); lineTo(7f, 12f); lineTo(7f, 18f); lineTo(5f, 18f); close()
        moveTo(9f, 12f); lineTo(11f, 12f); lineTo(11f, 18f); lineTo(9f, 18f); close()
        moveTo(13f, 12f); lineTo(15f, 12f); lineTo(15f, 18f); lineTo(13f, 18f); close()
        moveTo(17f, 12f); lineTo(19f, 12f); lineTo(19f, 18f); lineTo(17f, 18f); close()
        moveTo(3f, 19f); lineTo(21f, 19f); lineTo(21f, 21f); lineTo(3f, 21f); close()
    }
}

private val IncomeGlyph: ImageVector = vectorGlyph("Kharcha.Category.Income") {
    path(fill = SolidColor(Color.Black)) {
        moveTo(11f, 3f); lineTo(13f, 3f); lineTo(13f, 11f); lineTo(16f, 11f)
        lineTo(12f, 16f); lineTo(8f, 11f); lineTo(11f, 11f); close()
        moveTo(4f, 14f); lineTo(6f, 14f); lineTo(6f, 19f); lineTo(18f, 19f); lineTo(18f, 14f)
        lineTo(20f, 14f); lineTo(20f, 21f); lineTo(4f, 21f); close()
    }
}

private val CashGlyph: ImageVector = vectorGlyph("Kharcha.Category.Cash") {
    path(fill = SolidColor(Color.Black), pathFillType = PathFillType.EvenOdd) {
        // Banknote frame with a coin.
        moveTo(2f, 6f); lineTo(22f, 6f); lineTo(22f, 18f); lineTo(2f, 18f); close()
        moveTo(4f, 8f); lineTo(4f, 16f); lineTo(20f, 16f); lineTo(20f, 8f); close()
        circle(12f, 12f, 2.2f)
    }
}

private val OtherGlyph: ImageVector = vectorGlyph("Kharcha.Category.Other") {
    path(fill = SolidColor(Color.Black)) {
        circle(8f, 8f, 2f)
        circle(16f, 8f, 2f)
        circle(12f, 16f, 2f)
    }
}

/** One glyph per semantic category key; [CategoryIconKey.OTHER] is the fallback. */
fun categoryGlyph(key: CategoryIconKey): ImageVector = when (key) {
    CategoryIconKey.COFFEE -> CoffeeGlyph
    CategoryIconKey.FOOD -> FoodGlyph
    CategoryIconKey.GROCERIES -> GroceriesGlyph
    CategoryIconKey.TRANSPORT -> TransportGlyph
    CategoryIconKey.TRAVEL -> TravelGlyph
    CategoryIconKey.SUBSCRIPTIONS -> SubscriptionsGlyph
    CategoryIconKey.BILLS -> BillsGlyph
    CategoryIconKey.HEALTH -> HealthGlyph
    CategoryIconKey.SHOPPING -> ShoppingGlyph
    CategoryIconKey.TRANSFER -> TransferGlyph
    CategoryIconKey.REFUND -> RefundGlyph
    CategoryIconKey.LOAN -> LoanGlyph
    CategoryIconKey.INCOME -> IncomeGlyph
    CategoryIconKey.CASH -> CashGlyph
    CategoryIconKey.OTHER -> OtherGlyph
}
