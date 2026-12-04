package com.mymd.app.ui.components

import androidx.compose.foundation.layout.sizeIn
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp

/** Minimum hit area for any control (EDITOR-SPEC §16). */
const val MIN_TOUCH_DP = 48

/** Expands a control's layout to the 48 dp minimum without changing its look. */
fun Modifier.minTouchTarget(): Modifier =
    sizeIn(minWidth = MIN_TOUCH_DP.dp, minHeight = MIN_TOUCH_DP.dp)

/**
 * Names a clickable control and replaces the child semantics, so TalkBack hears
 * one label instead of the visible text plus a content description (issue #23c).
 * Selection is exposed as [selected], never through colour alone.
 */
fun Modifier.a11yButton(
    description: String,
    selected: Boolean = false,
    enabled: Boolean = true,
    onTap: (() -> Unit)? = null,
): Modifier = clearAndSetSemantics {
    contentDescription = description
    if (selected) this.selected = true
    role = Role.Button
    if (!enabled) disabled()
    if (onTap != null && enabled) {
        onClick(label = description) {
            onTap()
            true
        }
    }
}

/**
 * Names a container that holds other controls (a card with its own ⋮ button).
 * Unlike [a11yButton] this keeps the children in the accessibility tree, so
 * TalkBack can still focus the nested button.
 */
fun Modifier.a11yLabel(
    description: String,
    selected: Boolean = false,
    onTap: (() -> Unit)? = null,
): Modifier = semantics {
    contentDescription = description
    if (selected) this.selected = true
    if (onTap != null) {
        role = Role.Button
        onClick(label = description) {
            onTap()
            true
        }
    }
}

/**
 * Semantics-only node used over a Canvas (clips, ruler, keyframe points). It has
 * no pointer input, so it never steals a gesture from the drawing surface.
 */
fun Modifier.a11yNode(
    description: String,
    selected: Boolean = false,
    live: Boolean = false,
    onTap: (() -> Unit)? = null,
): Modifier = semantics(mergeDescendants = true) {
    contentDescription = description
    if (selected) this.selected = true
    if (live) liveRegion = LiveRegionMode.Polite
    if (onTap != null) {
        role = Role.Button
        onClick(label = description) {
            onTap()
            true
        }
    }
}

/** Slider semantics: name, current value and an adjustable range for TalkBack. */
fun Modifier.a11ySlider(
    description: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    onChange: (Float) -> Unit,
    onFinished: () -> Unit,
): Modifier = semantics {
    contentDescription = description
    progressBarRangeInfo = ProgressBarRangeInfo(value, range, steps)
    setProgress { target ->
        onChange(target)
        onFinished()
        true
    }
}