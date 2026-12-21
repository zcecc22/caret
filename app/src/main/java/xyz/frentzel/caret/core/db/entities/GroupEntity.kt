package xyz.frentzel.caret.core.db.entities

import androidx.compose.ui.graphics.toArgb
import androidx.room.Entity
import androidx.room.PrimaryKey
import xyz.frentzel.caret.ui.design.Selenized

// "host_groups", not "groups": GROUPS is an SQLite keyword.
@Entity(tableName = "host_groups")
data class GroupEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val color: Int,
    val collapsed: Boolean = false,
    val position: Int? = null,
) {
    companion object {
        /** Selenized accents as packed ARGB, in [SWATCH_NAMES] order. */
        val SWATCHES: List<Int> = Selenized.tagAccents.map { it.toArgb() }

        /** So TalkBack names a colour instead of reading an index. */
        val SWATCH_NAMES = listOf("Red", "Orange", "Yellow", "Green", "Cyan", "Blue", "Violet", "Magenta")
    }
}
