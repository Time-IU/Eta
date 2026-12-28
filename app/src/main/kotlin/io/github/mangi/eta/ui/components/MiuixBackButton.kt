package io.github.mangi.eta.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

@Composable
fun MiuixBackButton(onClick: () -> Unit, modifier: Modifier = Modifier) =
    TopBarBackButton(onClick = onClick, modifier = modifier)
