package com.spektra.android

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * 「开源组件」页（r171.9.98 → r171.9.100 共享控件化）。
 *
 * 与引擎一「影调 · 开源实验室」、引擎二「调校 · 开源」复用同一套
 * [OssPanelBlocks]，保证三处选项、参数、运行态与联动完全一致。
 */
@Composable
fun OssLabContent(
    st: OssState,
    onState: (OssState) -> Unit,
    onJumpToFoto: () -> Unit,
    onApplyPaper: (ExternalPaper) -> Unit,
    status: (String) -> Unit,
    fotuCfg: FotufilmCfg? = null,
    onFotuCfg: ((FotufilmCfg) -> Unit)? = null,
    libraryRev: Int = 0,
    onLibraryChange: (() -> Unit)? = null,
    onDepthBokehRefresh: (() -> Unit)? = null,
) {
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(horizontal = Dv.Space.gutter, vertical = 8.dp),
    ) {
        OssPanelBlocks(
            st = st,
            onState = onState,
            fotuCfg = fotuCfg,
            onFotuCfg = onFotuCfg,
            onApplyPaper = onApplyPaper,
            onJumpToFoto = onJumpToFoto,
            status = status,
            showLicense = true,
            libraryRev = libraryRev,
            onLibraryChange = onLibraryChange,
            onDepthBokehRefresh = onDepthBokehRefresh,
        )
        Spacer(Modifier.height(16.dp))
    }
}
