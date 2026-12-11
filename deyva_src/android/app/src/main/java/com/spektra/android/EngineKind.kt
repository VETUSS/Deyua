package com.spektra.android

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 冲洗引擎（r171.9.28）。
 *
 * 两套引擎对应两套**完全不同的参数体系**，所以界面上是两棵面板树，不是一棵树
 * 换皮肤：
 *  - [DEYVA]：本仓现有引擎（SpektraLab 移植，Vulkan compute）。参数是
 *    [RecipeSpec] 那 76 项 —— 胶片/相纸/曝光/颗粒/片边/日期/暗房/相机。
 *  - [FOTU]：Fotufilm（Halide AOT，CPU）。参数是**胶片档案 + 输出介质 + 场景
 *    光源 + 曝光**，颗粒与光晕由 pack 烘焙，不可单独调。
 *
 * 选择是"使用习惯"，持久化在 `lab_prefs/engine`，跟"换片是否复位"同一类设置。
 */
enum class EngineKind(val id: String, val label: String, val note: String) {
    DEYVA("deyva", "Deyva 引擎", "现有引擎 · Vulkan · 片边/日期/暗房"),
    FOTU("fotu", "FotoFilm 引擎", "光谱胶片档案 · CPU"),
    ;

    companion object {
        fun of(id: String?): EngineKind = entries.firstOrNull { it.id == id } ?: DEYVA

        private const val PREF = "lab_prefs"
        private const val KEY = "engine"

        fun load(ctx: Context): EngineKind =
            of(ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY, DEYVA.id))

        fun save(ctx: Context, kind: EngineKind) {
            ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                .edit().putString(KEY, kind.id).apply()
        }
    }
}

/** Compose 侧的可观察副本：切换后主界面立刻重组。 */
object EngineChoice {
    var current by mutableStateOf(EngineKind.DEYVA)
        private set

    fun init(ctx: Context) {
        current = EngineKind.load(ctx)
    }

    fun set(ctx: Context, kind: EngineKind) {
        current = kind
        EngineKind.save(ctx, kind)
    }
}
