package xyz.frentzel.caret.ui.design

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Tiles, session cards, dialogs: the largest rounding in the app. */
val TileRadius: Dp = 20.dp

/** Grouped sections, menus, text fields. */
val SectionRadius: Dp = 14.dp

/** Host badges and other small rounded squares. */
val BadgeRadius: Dp = 10.dp

/** Search fields, session tabs, keys, chips: fully round ends. */
val PillShape = RoundedCornerShape(percent = 50)

/**
 * Material's shape scale, rounder than its defaults: Caret's surfaces read as soft cards, not
 * sheets. Components that use the scale (cards, menus, dialogs, text fields) pick this up.
 */
val CaretShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(BadgeRadius),
    medium = RoundedCornerShape(SectionRadius),
    large = RoundedCornerShape(TileRadius),
    extraLarge = RoundedCornerShape(28.dp),
)
