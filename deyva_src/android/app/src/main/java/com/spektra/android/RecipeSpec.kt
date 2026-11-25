package com.spektra.android

import org.json.JSONObject

/**
 * 配方登记表（r105）
 * ============================================================
 *
 * 这个文件解决的是**一类反复复发的 bug**，不是某一个 bug。
 *
 * 起因：配方快照原先是一段 70 行的手写代码
 * （`recipeSnapshot()` 里 65 个 `o.put("键", 变量)` 加 `applyRecipe()` 里 65 个
 * `变量 = o.optXxx("键", 变量)`），而"哪些变量算配方"这件事**只存在于那两段代码里**。
 * 于是每加一个功能就多一次漏项的机会，实际已经漏了三次：
 *
 *   · r33  `trueColor`  —— 存的是"原色"，套回来变"校色"，同一份配方两次出片不同色
 *   · r49  `diActive`   —— 含数字中间片的配方存下来再套回去，变回普通印相
 *   · r49.3 `sceneEv/Shadow/Highlight` —— 场景侧塑形没进配方
 *   · r100 `bwGrade`    —— 黑白号数停在当前值
 *
 * 每一次的修法都是"再补两行"，于是下一次照样漏。现在改成**一张表**：
 * 每个配方字段在这个文件里恰好出现一次，快照的写入与读取都由表驱动。
 * 加字段 = 加一行；漏掉的字段在结构上不再可能（表里没有 = 它不是配方）。
 *
 * 为什么不用 kotlinx.serialization 的 `@Serializable`
 * ---------------------------------------------------
 * 它能做的是「data class ↔ JSON」，也确实能根治快照漏项。但本工程有两个硬约束：
 *   1. 构建是离线的（`gradle --offline`），本地缓存里既没有
 *      `kotlinx-serialization-json` 也没有 `kotlin-serialization` 编译器插件；
 *   2. 更关键 —— 同一批字段还要用**另一个键名**发给引擎（快照 `ev` ↔ 引擎
 *      `exposure_compensation_ev`），而且引擎那侧的取值多数要过一层派生
 *      （黑白号数要乘曝光、颗粒要乘胶片自身的颗粒度、片边裁剪要算几何）。
 *      `@Serializable` 只覆盖第 1 件事，第 2 件事仍然要手写，表单照样分裂成两套。
 * 所以用这张表：它同时是快照的定义和「哪些字段是配方」的唯一答案。
 *
 * 表驱动的自检
 * -----------
 * [RTable.audit] 查重复键：重复键会被后一个静默覆盖，表现就是"加了字段但不生效"，
 * 而这正是手写两遍时最难发现的一种错。App 启动时会跑一次，有问题写进诊断日志。
 */

/** 字段的取值类型。决定快照里怎么写、怎么读回来。 */
internal enum class RKind { STR, FLT, INT, BOOL, JSON }

/**
 * 表里的一项。
 *
 * [getter]/[setter] 直接操作 MainActivity 里的那个 `by remember` 状态变量 ——
 * 用闭包而不是把状态搬进 data class，是为了让 5000 行里几百个读写点一行都不用改。
 */
internal class RField(
    val snap: String,
    val kind: RKind,
    private val getter: (() -> Any?)? = null,
    private val setter: ((Any?) -> Unit)? = null,
    /**
     * 快照里**没有**这个键时写什么。
     *
     *  null（默认）= 跳过，保持当前值。这是向前兼容的做法：r101 存的配方没有柔光
     *                六项，套用它不该把用户此刻调好的镜子结构抹掉。
     *  非 null   = 写这个值。目前只有解码曲线的三项用 0f —— 一份没有曲线的旧配方，
     *                正确的结论是"没有这条曲线"，而不是"保留你刚拖的那条"。
     */
    val missingDefault: Any? = null,
    private val customWrite: ((JSONObject) -> Unit)? = null,
    private val customRead: ((JSONObject) -> Unit)? = null,
) {
    fun value(): Any? = getter?.invoke()
    fun write(v: Any?) { setter?.invoke(v) }
    fun writeCustom(o: JSONObject) { customWrite?.invoke(o) }
    fun readCustom(o: JSONObject) { customRead?.invoke(o) }
}

internal fun rStr(snap: String, get: () -> String, set: (String) -> Unit) =
    RField(snap, RKind.STR, get, { v -> set(v as String) })

internal fun rFlt(snap: String, get: () -> Float, set: (Float) -> Unit) =
    RField(snap, RKind.FLT, get, { v -> set(v as Float) })

internal fun rInt(snap: String, get: () -> Int, set: (Int) -> Unit) =
    RField(snap, RKind.INT, get, { v -> set(v as Int) })

internal fun rBool(snap: String, get: () -> Boolean, set: (Boolean) -> Unit) =
    RField(snap, RKind.BOOL, get, { v -> set(v as Boolean) })

/** 同 [rFlt]，但旧配方缺这个键时写成 [missing]（默认 0），而不是保持当前值。 */
internal fun rFlt0(snap: String, missing: Float = 0f, get: () -> Float, set: (Float) -> Unit) =
    RField(snap, RKind.FLT, get, { v -> set(v as Float) }, missingDefault = missing)

/**
 * 自己管序列化的字段（目前只有 `tone`：它是 `Layer2.Cfg`，有自己的一套 JSON）。
 *
 * 它**总是**覆盖读取，即使快照里没有这个键 —— 这是有意的，和其余字段相反：
 * 配方是一份完整快照，应用它就该回到那个状态。一份没有调色的旧配方套上来，
 * 结论应该是"没有调色"，而不是"保留你刚拖的色温"。
 */
internal fun rJson(snap: String, write: (JSONObject) -> Unit, read: (JSONObject) -> Unit) =
    RField(snap, RKind.JSON, null, null, customWrite = write, customRead = read)

/** 一张字段表。快照的写入与读取都只认它。 */
internal class RTable(val fields: List<RField>) {

    /**
     * 生成完整快照。
     *
     * 存**全部**字段而不是差异，理由见 MainActivity 里 applyRecipe 的注释：
     * 引擎的 apply_delta 只写出现过的键，差异一旦漏一个键，套配方就会留下上一套的
     * 残留（片边关不掉、日期印着上一张的日期，都是这么来的）。
     */
    fun snapshot(): String {
        val o = JSONObject()
        for (f in fields) {
            when (f.kind) {
                RKind.STR -> o.put(f.snap, f.value() as String)
                RKind.FLT -> o.put(f.snap, (f.value() as Float).toDouble())
                RKind.INT -> o.put(f.snap, f.value() as Int)
                RKind.BOOL -> o.put(f.snap, f.value() as Boolean)
                RKind.JSON -> f.writeCustom(o)
            }
        }
        return o.toString()
    }

    /**
     * 把快照写回状态。缺的键默认保持当前值（旧配方向前兼容）。
     *
     * 跨字段的约束不在这里做（比如「数字中间片与直扫底片互斥」「formatIdx 要夹在
     * 合法区间」）：那些不是单个字段的属性，塞进 setter 会让"表里一行的意思"变得
     * 不唯一。调用方在 [apply] 之后统一收尾，见 MainActivity.applyRecipe。
     */
    fun apply(o: JSONObject) {
        for (f in fields) {
            if (f.kind == RKind.JSON) { f.readCustom(o); continue }
            // 缺键 + 没有指定缺省值 = 保持当前值（旧配方向前兼容）
            if (!o.has(f.snap) && f.missingDefault == null) continue
            when (f.kind) {
                RKind.STR -> f.write(o.optString(f.snap, (f.missingDefault ?: f.value()) as? String ?: ""))
                RKind.FLT -> f.write(
                    o.optDouble(f.snap, ((f.missingDefault ?: f.value()) as? Float ?: 0f).toDouble()).toFloat()
                )
                RKind.INT -> f.write(o.optInt(f.snap, (f.missingDefault ?: f.value()) as? Int ?: 0))
                RKind.BOOL -> f.write(o.optBoolean(f.snap, (f.missingDefault ?: f.value()) as? Boolean ?: false))
                RKind.JSON -> {}
            }
        }
    }

    /**
     * 自检。返回 null = 没问题；否则是一句可以直接写进日志的中文错因。
     *
     * 查三件事，全部只读、不改任何状态（所以可以放心在启动路径上跑）：
     *  1. 重复键 —— 后一个静默覆盖前一个，症状是"字段加了但存下来的永远是别人的";
     *  2. 空键 —— 会生成一个读不回来的键；
     *  3. 生成的快照里键的数量 —— 比表里少就说明有键被覆盖或写坏了。
     */
    fun audit(): String? {
        val seen = HashSet<String>()
        val dup = ArrayList<String>()
        for (f in fields) if (!seen.add(f.snap)) dup += f.snap
        if (dup.isNotEmpty()) return "配方表有重复键：$dup（后一项会覆盖前一项）"
        val bad = fields.filter { it.snap.isBlank() }.map { it.kind.name }
        if (bad.isNotEmpty()) return "配方表有空键：$bad"
        val parsed = runCatching { JSONObject(snapshot()) }.getOrNull()
            ?: return "快照生成出来不是合法 JSON"
        if (parsed.length() != fields.size) {
            return "快照键数不符：生成 ${parsed.length()} 个，表里 ${fields.size} 项"
        }
        return null
    }
}
