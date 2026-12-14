@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package dev.graft.app.ui.components

import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.background
import android.os.Build
import android.view.WindowManager
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider

/** True when Android 12+ can blur behind a window and the user has not turned that off. */
@Composable
fun rememberWindowBlurSupported(): Boolean {
    val context = LocalContext.current
    return remember {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            context.getSystemService(WindowManager::class.java)?.isCrossWindowBlurEnabled == true
    }
}

/**
 * Asks Android (12+) to blur whatever is behind this window. In Material3 1.3 the bottom sheet is
 * not a Dialog but a view added straight to the WindowManager, so the earlier Dialog-only code never
 * ran and nothing was blurred. This handles both cases.
 */
@Composable
fun BlurBehindWindow(radius: Dp = 40.dp) {
    val view = LocalView.current
    val px = with(LocalDensity.current) { radius.roundToPx() }
    SideEffect {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return@SideEffect
        val dialogWindow = (view.parent as? DialogWindowProvider)?.window
        if (dialogWindow != null) {
            dialogWindow.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            dialogWindow.attributes = dialogWindow.attributes.also { it.blurBehindRadius = px }
            return@SideEffect
        }
        val root = view.rootView
        val params = root.layoutParams as? WindowManager.LayoutParams ?: return@SideEffect
        if (params.blurBehindRadius != px) {
            params.flags = params.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
            params.blurBehindRadius = px
            runCatching { view.context.getSystemService(WindowManager::class.java).updateViewLayout(root, params) }
        }
    }
}

/** How many glass sheets are open. The app screen behind them blurs while this is above zero. */
object SheetBlur {
    var openSheets by mutableIntStateOf(0)
}

/**
 * A glass bottom sheet. The sheet's own surface is transparent and everything is drawn on our own
 * panel inside it, so the lit rounded edge always hugs the visible sheet and moves with it. (Putting
 * the edge on the sheet's outer modifier left it behind at the top while the sheet slid up.)
 * The screen behind blurs through [SheetBlur], which works on every Android 12+ phone.
 */
@Composable
fun GlassSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    sheetState: SheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    dragHandle: @Composable (() -> Unit)? = { BottomSheetDefaults.DragHandle() },
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)
    val colors = MaterialTheme.colorScheme
    DisposableEffect(Unit) {
        SheetBlur.openSheets++
        onDispose { SheetBlur.openSheets-- }
    }
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        sheetState = sheetState,
        shape = shape,
        containerColor = Color.Transparent,
        scrimColor = Color.Black.copy(alpha = 0.25f),
        tonalElevation = 0.dp,
        dragHandle = null,
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .glassPanel(shape, base = colors.surfaceContainer, baseAlpha = 0.96f, sheenAlpha = 0.92f, edge = 1.6f)
                .navigationBarsPadding(),
        ) {
            Box(Modifier.align(Alignment.CenterHorizontally)) { dragHandle?.invoke() }
            content()
        }
    }
}

/**
 * Drop-in replacement for `DropdownMenu`: the same `expanded` / `onDismissRequest` / menu items,
 * shown as a glass bottom sheet, which is easier to reach and tap on a phone.
 */
@Composable
fun GlassMenu(expanded: Boolean, onDismissRequest: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    if (!expanded) return
    GlassSheet(onDismissRequest) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp), content = content)
    }
}
