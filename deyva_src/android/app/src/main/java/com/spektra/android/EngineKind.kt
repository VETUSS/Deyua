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
 *
 * r171.9.56 启动引擎策略：
 *  - 首次安装（没有任何记录）永远进 [DEYVA]（引擎一）。
 *  - 「更多 → 记住上次使用的引擎」开关（`lab_prefs/rememberEngine`，默认开）：
 *    开 = 下次启动恢复上次所用引擎；关 = 每次启动都回到 [DEYVA]。
 *    关闭只影响下次启动，不会把当前界面当场切走。
 */
enum class EngineKind(val id: String, val label: String, val note: String) {
    DEYVA("deyva", "Deyva 引擎", "现有引擎 · Vulkan · 片边/日期/暗房"),
    FOTU("fotu", "FotoFilm 引擎", "光谱胶片档案 · CPU"),
    ;

    companion object {
        fun of(id: String?): EngineKind = entries.firstOrNull { it.id == id } ?: DEYVA

        private const val PREF = "lab_prefs"
        private const val KEY = "engine"
        private const val KEY_REMEMBER = "rememberEngine"

        /** 是否记住上次使用的引擎；默认开（老用户升级后行为不变）。 */
        fun rememberEnabled(ctx: Context): Boolean =
            ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getBoolean(KEY_REMEMBER, true)

        fun setRemember(ctx: Context, enabled: Boolean) {
            ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_REMEMBER, enabled).apply()
        }

        /** 启动时读引擎：关闭记忆或无记录时一律 [DEYVA]。 */
        fun load(ctx: Context): EngineKind {
            if (!rememberEnabled(ctx)) return DEYVA
            val prefs = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            val saved = prefs.getString(KEY, null) ?: return DEYVA
            return of(saved)
        }

        /** 记录「上次使用的引擎」；只在记忆开启时真正写入，关闭时清掉旧记录更干净？ */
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
        android.util.Log.i("SpektraDiag", "engine: init=${current.id} remember=${EngineKind.rememberEnabled(ctx)}")
    }

    fun set(ctx: Context, kind: EngineKind) {
        current = kind
        android.util.Log.i("SpektraDiag", "engine: set=${kind.id} remember=${EngineKind.rememberEnabled(ctx)}")
        // 关闭记忆时仍记录「这次用的」，但下次启动 load() 返回 DEYVA；
        // 若用户随后重新打开记忆，恢复的是他最后一次实际用过的引擎。
        EngineKind.save(ctx, kind)
    }
}
