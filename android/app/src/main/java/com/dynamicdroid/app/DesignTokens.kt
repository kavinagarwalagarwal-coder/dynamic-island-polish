package com.dynamicdroid.app

/**
 * Exact design-system values for every surface the island draws: compact pill, expanded card,
 * gesture bar, camera ring, stack list. All sizes in dp; colours are opaque ARGB ints.
 *
 * This is the Kotlin mirror of docs/DESIGN_SYSTEM.md. Keep them in sync.
 */
object DesignTokens {

    // -------------------------------------------------------------------- spacing

    val gapXs = 4f
    val gapSm = 6f
    val gapMd = 8f
    val gapLg = 12f
    val gapXl = 16f
    val gapPage = 24f

    // -------------------------------------------------------------------- corner radii

    /** Compact / idle pill, idle pill, expanded card corners (concentric). bandHeight() / 2. */
    val radiusCapsule: Float = -1f // set at runtime from band height
    val radiusCard = 28f
    val radiusRow = 16f
    val radiusGlyph = 12f
    val radiusArt = 10f

    // -------------------------------------------------------------------- type scale

    val typeDisplay = 28f // tabular-nums, timer digits
    val typeTitle = 16f
    val typeBody = 14f
    val typeLabel = 12f
    val typeStatus = 13f
    val typeStatusNumber = 13f // tabular-nums
    val typeBadge = 9f // +N count, order ETA

    // -------------------------------------------------------------------- colour roles (opaque ARGB)

    val colourSurface = 0xFF000000.toInt() // shell body, opaque black in both themes
    val colourTextPrimary = 0xFFFFFFFF.toInt()
    val colourTextSecondary = 0xA6FFFFFF.toInt() // rgba(255,255,255,0.65)
    val colourProgress = -1 // filled at runtime from activity tint
    val colourDone = -1 // filled at runtime from activity tint
    val colourGlyph = 0xFFFFFFFF.toInt()

    // -------------------------------------------------------------------- hit targets (dp)

    val touchBarHeight = 44f
    val touchBarPadX = 12f
    val touchStackBadge = 44f
    val touchControl = 48f
    val touchRingNotch = 48f
    val touchStackRow = 56f

    // -------------------------------------------------------------------- window geometry (dp)

    val compactWidth = 230f
    val compactWideWidth = 250f // >=414 dp screens
    val idleWidth = 126f
    val idleHeight = 37f
    val expandedWidth = 380f
    val expandedSideMargin = 8f
    val barWidthMin = 116f
    val barWidthMax = 140f
    val barDrawnHeight = 7f // min 2px
    val glyphSideMargin = 82f
    val cardGapDp = 8f // bar top edge to card top
}
