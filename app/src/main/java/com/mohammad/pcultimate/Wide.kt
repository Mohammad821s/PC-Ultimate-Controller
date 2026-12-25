package com.mohammad.pcultimate

import android.app.Activity
import android.content.pm.ActivityInfo
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Room for two columns: a tablet, an unfolded phone, or a phone on its side. */
@Composable
fun wide(): Boolean = LocalConfiguration.current.screenWidthDp >= 840

/** A tablet, whichever way it is held. */
@Composable
fun tablet(): Boolean = LocalConfiguration.current.smallestScreenWidthDp >= 600

/** The widest a single column of settings gets before lines are hard to follow. */
val PAGE_MAX = 640.dp

/** Keeps a page's content in the middle of a wide screen. Goes after the page's background. */
fun Modifier.page(max: Dp = PAGE_MAX): Modifier =
    wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = max).fillMaxWidth()

/** Phones keep these screens upright; tablets turn them freely. */
fun Activity.uprightOnPhones() {
    requestedOrientation = if (resources.configuration.smallestScreenWidthDp >= 600) ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
}
