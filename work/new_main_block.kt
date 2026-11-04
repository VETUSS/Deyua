    // ===== r14 界面骨架：整幅画面 + 刊头顶栏 + 可拖拽的暗房控制台 =====
    //
    // 旧版是 Column 三等分：顶栏 52 / 预览（weight 1）/ 固定 320dp 卡片 + 56dp 工具条。
    // 三个问题：① 控制区永远是同一块面积，看片时也占着 40% 屏幕；② 顶栏里「冲洗/编辑」
    // 与下面板的分段控件是两份一模一样的切换；③ 底栏三个按钮把「导出」挤到最右，右手
    // 拇指最难够到的位置放的是最高频的动作。
    //
    // 新版把控制层做成一块**可以拖动的控制台**，浮在画面之上：
    //   · 预览独占整幅，顶栏浮在最上面（只剩刊头 + 导入/相册/诊断）；
    //   · 控制台三档：收起 0.19 / 半开 0.56 / 全开 0.93，可拖、可点把手切换；
    //   · 收起时只剩片名、胶片/调校切换和导出 —— 看片时屏幕上几乎什么都没有；
    //   · 导出从最右的角落移到控制台右上（拇指自然落点），重置/更多收成图标。
    // 所有状态与回调一字未改，只换了摆放方式。
    var showMore by remember { mutableStateOf(false) }
    val sheetFrac = remember { Animatable(0.56f) }
    val sheetHint = remember { mutableStateOf(true) }      // 第一次进来提示"可以往上拖"
    val maxHPxRef = remember { mutableFloatStateOf(1f) }
    val sheetScope = rememberCoroutineScope()
    val sheetDetents = listOf(0.19f, 0.56f, 0.93f)
    fun snapSheet() {
        val target = sheetDetents.minByOrNull { kotlin.math.abs(it - sheetFrac.value) } ?: 0.56f
        sheetScope.launch {
            sheetFrac.animateTo(target, spring(dampingRatio = 0.88f, stiffness = Spring.StiffnessMediumLow))
        }
    }
    fun toggleSheet() {
        sheetScope.launch {
            val target = if (sheetFrac.value > 0.4f) 0.19f else 0.56f
            sheetFrac.animateTo(target, spring(dampingRatio = 0.88f, stiffness = Spring.StiffnessMediumLow))
        }
    }
    val dragSheet: (Float) -> Unit = { dy ->
        sheetScope.launch {
            sheetHint.value = false
            sheetFrac.snapTo((sheetFrac.value - dy / maxHPxRef.floatValue).coerceIn(0.15f, 0.94f))
        }
    }

    // 预览 HDR：开关开启时把预览叠加高光恢复（与导出 gain map 同一曲线），后台计算避免卡顿
    LaunchedEffect(preview, previewHdr) {
        hdrPreviewBmp = if (previewHdr && preview != null)
            withContext(Dispatchers.Default) { UltraHdrJpeg.hdrLook(preview!!) } else null
    }

    Scaffold(containerColor = Dv.root) { pad ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(pad)) {
            val maxH = maxHeight
            maxHPxRef.floatValue = with(LocalDensity.current) { maxH.toPx() }
            val sheetH = maxH * sheetFrac.value
            val busy = progress.any { it.active } || (progress.any { !it.done } && session != 0L)
            val doneN = progress.count { it.done }
            val washFrac by animateFloatAsState(
                if (progress.isEmpty()) 0f else doneN.toFloat() / progress.size,
                fluidSpec(reduceMotion), label = "washFrac")

            Column(Modifier.fillMaxSize()) {
                TopBar(
                    onPickPhoto = onPickPhoto,
                    onGallery = { showGallery = true },
                    onDiagnose = { showLog = true },
                )
                // ---------- 画面舞台：一张照片，别的什么都没有 ----------
                Box(
                    Modifier.weight(1f).fillMaxWidth()
                        .onSizeChanged { prevW = it.width; prevH = it.height }
                        // 底纹：暖炭黑向中心微亮的径向渐变，像灯箱上的散光，让照片"浮"起来
                        .background(Brush.radialGradient(
                            listOf(Color(0xFF1A1611), Dv.root),
                            radius = 1400f,
                        ))
                        // 手势 1:1 直接操纵：缩放围绕图片中心（保持居中），平移被限制在照片边界内（不露黑底）
                        .pointerInput(Unit) { detectTransformGestures { _, pan, zoom, _ ->
                            val ns = (scaleAnim.value * zoom).coerceIn(1f, 4f)
                            animScope.launch {
                                scaleAnim.snapTo(ns)
                                // 只有纯拖动(zoom≈1)才更新平移，缩放时保持图片居中、不跑位
                                if (zoom <= 1.0001f) {
                                    val mul = if (ns > 1f) ns else 1f
                                    val ib = preview; val iw = ib?.width ?: 0; val ih = ib?.height ?: 0
                                    val dw = if (iw > 0 && ih > 0 && prevW > 0) minOf(prevW.toFloat(), prevH.toFloat() * iw / ih) else prevW.toFloat()
                                    val dh = if (iw > 0 && ih > 0 && prevH > 0) minOf(prevH.toFloat(), prevW.toFloat() * ih / iw) else prevH.toFloat()
                                    val pw = dw * ns; val ph = dh * ns
                                    val mx = maxOf(0f, (pw - prevW) / 2f)
                                    val my = maxOf(0f, (ph - prevH) / 2f)
                                    panAnim.snapTo(Offset((panAnim.value.x + pan.x * mul).coerceIn(-mx, mx), (panAnim.value.y + pan.y * mul).coerceIn(-my, my)))
                                }
                            }
                        } }
                        // 长按看原图 + 双击弹簧缩放（可中断：手指再次落下即打断，从当前值继续）
                        .pointerInput(Unit) { detectTapGestures(
                            onPress = { showOriginal = true; tryAwaitRelease(); showOriginal = false },
                            onDoubleTap = {
                                if (scaleAnim.value > 1.6f) {
                                    animScope.launch {
                                        scaleAnim.animateTo(1f, fluidSpec<Float>(reduceMotion))
                                        panAnim.animateTo(Offset.Zero, fluidSpec<Offset>(reduceMotion))
                                    }
                                } else {
                                    animScope.launch { scaleAnim.animateTo(2f, fluidSpec<Float>(reduceMotion)) }
                                }
                            }
                        ) },
                    contentAlignment = Alignment.Center
                ) {
                    val bmp = when {
                        showOriginal -> photoBmp
                        previewHdr && hdrPreviewBmp != null -> hdrPreviewBmp
                        else -> preview
                    }
                    when {
                        bmp != null -> Image(bmp.asImageBitmap(), "预览",
                            Modifier.fillMaxSize().padding(horizontal = 4.dp, vertical = 6.dp)
                                .graphicsLayer(scaleX = scaleAnim.value, scaleY = scaleAnim.value,
                                    translationX = panAnim.value.x, translationY = panAnim.value.y),
                            contentScale = ContentScale.Fit)
                        engineError != null -> Text(engineError ?: "", color = Dv.red, fontSize = 11.sp,
                            modifier = Modifier.padding(16.dp))
                        else -> CircularProgressIndicator(color = Dv.accent, strokeWidth = 2.dp)
                    }
                    // 长按看原图：玻璃小标签（90ms 淡入 / 140ms 淡出，出得比进得快是 iOS 惯例）
                    androidx.compose.animation.AnimatedVisibility(
                        visible = showOriginal && photoBmp != null,
                        modifier = Modifier.align(Alignment.TopStart).padding(12.dp),
                        enter = fadeIn(tween(90)), exit = fadeOut(tween(140)),
                    ) {
                        Box(Modifier.clip(RoundedCornerShape(14.dp)).background(Dv.glassBar)
                            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(14.dp))
                            .padding(horizontal = 11.dp, vertical = 5.dp)) {
                            Text("原图 · 松手返回成片", color = Dv.label1, fontSize = 10.5f.sp)
                        }
                    }
                    // HDR 预览开关（默认关）
                    Box(Modifier.align(Alignment.TopEnd).padding(12.dp).clip(RoundedCornerShape(14.dp))
                        .background(if (previewHdr) Dv.accentSoft else Dv.glassBar)
                        .border(1.dp, if (previewHdr) Dv.accent.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.08f),
                            RoundedCornerShape(14.dp))
                        .iosTap(pressScale = 0.94f, pressDim = 0.8f, haptic = true) { previewHdr = !previewHdr }
                        .padding(horizontal = 10.dp, vertical = 6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(5.dp).clip(CircleShape)
                                .background(if (previewHdr) Dv.accent else Dv.label3))
                            Spacer(Modifier.width(6.dp))
                            Text("HDR", color = if (previewHdr) Dv.accent else Dv.label2,
                                fontSize = 10.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.2.sp)
                        }
                    }
                    // 状态提示：悬在画面底部（不再占一行布局高度，界面不会因为一句话上下跳）
                    status?.let { s ->
                        Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp)) {
                            androidx.compose.animation.AnimatedVisibility(
                                visible = true, enter = fadeIn(tween(140)), exit = fadeOut(tween(140))) {
                                StatusPill(s, warn = s.contains("失败") || s.contains("卡死") || s.contains("未完成"))
                            }
                        }
                    }
                }
                // 预留给控制台的高度（控制台绝对定位浮在上面，画面不会被它挡住）
                Spacer(Modifier.height(sheetH))
            }

            // ---------- 暗房控制台 ----------
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(sheetH)
                    .clip(RoundedCornerShape(topStart = Dv.rSheet, topEnd = Dv.rSheet))
                    .background(Dv.panel)
                    .drawBehind {
                        // 顶边一道 1px 暖白高光：玻璃/金属面板被光打到的边缘
                        drawLine(Color.White.copy(alpha = 0.10f), Offset(0f, 0.5f),
                            Offset(size.width, 0.5f), strokeWidth = 1f)
                    }
            ) {
                // 冲洗进度：一条 2dp 细线压在面板最上沿（不占布局、不抢注意力）
                if (busy) {
                    Box(Modifier.fillMaxWidth().height(2.dp).background(Dv.accentDim)) {
                        Box(Modifier.fillMaxWidth(washFrac.coerceIn(0f, 1f)).fillMaxHeight()
                            .background(Dv.accent))
                    }
                }
                // 拖拽把手（28dp 热区，点一下在半开/收起之间切换）
                Box(
                    Modifier.fillMaxWidth().height(28.dp)
                        .pointerInput(Unit) {
                            detectVerticalDragGestures(
                                onDragStart = { sheetHint.value = false },
                                onDragEnd = { snapSheet() },
                                onDragCancel = { snapSheet() },
                            ) { change, dy -> change.consume(); dragSheet(dy) }
                        }
                        .iosTap(pressDim = 0.7f) { toggleSheet() },
                    contentAlignment = Alignment.Center,
                ) { SheetGrabber(active = sheetHint.value || busy) }

                // 片名 / 工具 / 导出
                Row(
                    Modifier.fillMaxWidth().height(46.dp).padding(start = 16.dp, end = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        Modifier.weight(1f)
                            // 片名区也可以拖（它不是按钮，不会和点击冲突）
                            .pointerInput(Unit) {
                                detectVerticalDragGestures(
                                    onDragStart = { sheetHint.value = false },
                                    onDragEnd = { snapSheet() },
                                    onDragCancel = { snapSheet() },
                                ) { change, dy -> change.consume(); dragSheet(dy) }
                            }
                    ) {
                        Text(
                            labelOf(filmVariant),
                            color = Dv.label1, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                            letterSpacing = 0.4.sp, maxLines = 1,
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                if (busy) "冲洗中 · ${progress.firstOrNull { it.active }?.label ?: "准备"}"
                                else if (scanFilm) "直扫底片 · 未经相纸" else labelOf(printVariant),
                                color = if (busy) Dv.orangeLight else Dv.label3,
                                fontSize = 9.5f.sp, maxLines = 1,
                            )
                            Text("  ·  ", color = Dv.label4, fontSize = 9.5f.sp)
                            Text("%+.2f EV".format(exposureEv), color = Dv.label3,
                                fontSize = 9.5f.sp, fontFamily = Dv.mono)
                        }
                    }
                    DvIconButton(Glyph.Undo, "重置参数", box = 40.dp, glyphSize = 19.dp,
                        tint = Dv.label2) {
                        exposureEv = 0f; halationAmount = 1f; grainAmount = 1f
                        antihalationRemoved = false; formatIdx = 2
                        renderTick++
                        animScope.launch { scaleAnim.snapTo(1f); panAnim.snapTo(Offset.Zero) }
                    }
                    DvIconButton(Glyph.More, "更多", box = 40.dp, glyphSize = 20.dp,
                        tint = Dv.label2) { showMore = true }
                    Spacer(Modifier.width(6.dp))
                    DvPrimaryButton("导出", enabled = session != 0L) { if (session != 0L) showExport = true }
                }

                // 一级切换：胶片 / 调校
                UnderlineTabs(
                    labels = listOf("胶片", "调校"), index = tab,
                    onSelect = { tab = it }, reduceMotion = reduceMotion,
                    modifier = Modifier.padding(horizontal = 10.dp),
                )

                // 内容区
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when (tab) {
                        0 -> FilmPaperTab(
                            thumbCache = thumbCache, fallbackBmp = photoBmp,
                            section = section, onSection = { section = it; thumbReq++ },
                            filmVariant = filmVariant, onFilmVariant = { filmVariant = it; renderTick++ },
                            printVariant = printVariant,
                            // 点相纸 = 明确要印这张相纸，于是关掉直扫底片（上游同规则）
                            onPrintVariant = { printVariant = it; if (scanFilm) scanFilm = false; renderTick++ },
                            scanFilm = scanFilm, onScanFilm = { scanFilm = it; renderTick++ },
                            exposureEv = exposureEv, onEvChange = { exposureEv = it }, onEvCommit = { renderTick++ },
                            reduceMotion = reduceMotion,
                        )
                        1 -> FormatTab(
                            formatIdx = formatIdx, onFormat = { formatIdx = it; renderTick++ },
                            antihalationRemoved = antihalationRemoved, onAntihalation = { antihalationRemoved = it; renderTick++ },
                            halation = halationAmount, onHalationChange = { halationAmount = it }, onHalationCommit = { renderTick++ },
                            grain = grainAmount, onGrainChange = { grainAmount = it }, onGrainCommit = { renderTick++ },
                            overscanActive = overscanActive, onOverscanActive = { on ->
                                // 开启片边时按当前照片比例自动匹配最接近的 gate 格式，避免照片被大量裁切破坏画面
                                if (on) { overscanFormat = osBestFormat(sourceW, sourceH); forceNoOverscan = false }
                                overscanActive = on; renderTick++
                            },
                            overscanFormat = overscanFormat, onOverscanFormat = {
                                // [r5] 换片幅就把"临时省略边码文字"撤销：上一片幅卡住不代表这一片幅也卡
                                forceNoEdgeText = false
                                overscanFormat = it; renderTick++
                            },
                            overscanFog = overscanFog, onOverscanFog = { overscanFog = it }, onOverscanFogCommit = { renderTick++ },
                            overscanLeaks = overscanLeaks, onOverscanLeaks = { overscanLeaks = it }, onOverscanLeaksCommit = { renderTick++ },
                            overscanGate = overscanGate, onOverscanGate = { overscanGate = it; renderTick++ },
                            overscanHoles = overscanHoles, onOverscanHoles = { overscanHoles = it; renderTick++ },
                            overscanCarrier = overscanCarrier, onOverscanCarrier = { overscanCarrier = it; renderTick++ },
                            overscanEdgeText = overscanEdgeText,
                            onOverscanEdgeText = { if (it) forceNoEdgeText = false; overscanEdgeText = it; renderTick++ },
                            onReseed = { overscanCameraSeed = 1 + (Math.random() * 1e6).toInt(); overscanFrameSeed = 1 + (Math.random() * 1e6).toInt(); renderTick++ },
                            dateBack = dateBack, onDateBack = { dateBack = it }, onDateBackCommit = { renderTick++ },
                            // [r11 第 3 批] 片边/日期补充
                            edgeExtra = EdgeExtraCfg(
                                fNumber = overscanFNumber, frameNumber = overscanFrameNumber,
                                insetX = dateInsetX, insetY = dateInsetY,
                            ),
                            onEdgeExtra = { e ->
                                overscanFNumber = e.fNumber; overscanFrameNumber = e.frameNumber
                                dateInsetX = e.insetX; dateInsetY = e.insetY
                            },
                            onEdgeExtraCommit = { renderTick++ },
                            // [r11 第 2 批] 几何。滑杆拖动只改值，松手才渲染。
                            cropRatioIdx = cropRatioIdx, onCropRatio = { cropRatioIdx = it; renderTick++ },
                            rotationDeg = rotationDeg, onRotation = { rotationDeg = it },
                            onRotationCommit = { renderTick++ },
                            quarterTurns = quarterTurns, onQuarterTurns = { quarterTurns = it; renderTick++ },
                            flipH = flipH, onFlipH = { flipH = it; renderTick++ },
                            flipV = flipV, onFlipV = { flipV = it; renderTick++ },
                            // [r11 第 1 批] 暗房 / 相机：状态仍是各自独立的 var，这里组装成
                            // Cfg 传进去，回调再写回 —— 不重构成大对象，避免动到已有渲染逻辑。
                            darkroom = DarkroomCfg(
                                exposure = printExposure, yShift = yFilterShift, mShift = mFilterShift,
                                preflash = preflashExposure, glare = glareAmount,
                                dirCouplers = dirCouplersAmount, halationScatter = halationScatter,
                            ),
                            onDarkroom = { d ->
                                printExposure = d.exposure; yFilterShift = d.yShift; mFilterShift = d.mShift
                                preflashExposure = d.preflash; glareAmount = d.glare
                                dirCouplersAmount = d.dirCouplers; halationScatter = d.halationScatter
                            },
                            onDarkroomCommit = { renderTick++ },
                            camera = CameraCfg(
                                filter = cameraFilter, aeMethod = autoExposureMethod, lensBlur = lensBlurUm,
                            ),
                            onCamera = { c ->
                                cameraFilter = c.filter; autoExposureMethod = c.aeMethod; lensBlurUm = c.lensBlur
                            },
                            onCameraCommit = { renderTick++ },
                            reduceMotion = reduceMotion,
                        )
                    }
                }
            }

            // ---------- 「更多」动作表（底部上滑，iOS 动作表形态） ----------
            if (showMore) {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f))
                    .iosTap(pressDim = 1f) { showMore = false }) {
                    Column(
                        Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                            .clip(RoundedCornerShape(topStart = Dv.rSheet, topEnd = Dv.rSheet))
                            .background(Dv.panel).padding(bottom = 10.dp)
                    ) {
                        Box(Modifier.fillMaxWidth().height(26.dp), contentAlignment = Alignment.Center) {
                            SheetGrabber(active = false)
                        }
                        Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 14.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text("更多", color = Dv.label1, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                                letterSpacing = 1.sp)
                            Spacer(Modifier.weight(1f))
                            DvIconButton(Glyph.Plus, "关闭", { showMore = false }, tint = Dv.label3, box = 36.dp,
                                glyphSize = 16.dp, bg = Dv.panelRaised)
                        }
                        Hairline(alpha = 0.07f)
                        ActionRow("复制成片到相册") {
                            showMore = false
                            val bmp = preview
                            if (bmp != null) {
                                val r = Exporter.encodeAndSave(ctx, bmp, ExportFormat.PNG, "sRGB", 100, true, "copy", "Deyva 复制")
                                status = if (r.first) "已复制一份到相册" else "复制失败"
                            } else status = "暂无成片可复制"
                        }
                        ActionRow("分享当前成片") {
                            showMore = false
                            val p = preview
                            if (p == null) { status = "还没有可分享的成片，请先冲洗照片" } else {
                                Thread {
                                    runCatching {
                                        val f = File(ctx.cacheDir, "share_${System.currentTimeMillis()}.jpg")
                                        val bos = ByteArrayOutputStream()
                                        p.compress(Bitmap.CompressFormat.JPEG, 95, bos)
                                        FileOutputStream(f).use { it.write(bos.toByteArray()) }
                                        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", f)
                                        val itn = Intent(Intent.ACTION_SEND).apply {
                                            type = "image/jpeg"; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        runCatching { ctx.startActivity(Intent.createChooser(itn, "分享成片")) }
                                            .onFailure { e -> Diagnostics.log("share", "分享启动失败: ${e.message}") }
                                    }.onFailure { e -> Diagnostics.log("share", "分享编码失败: ${e.message}") }
                                }.start()
                                status = "正在准备分享成片…"
                            }
                        }
                        ActionRow("保存配方…") {
                            showMore = false
                            showSaveRecipe = true
                        }
                        ActionRow("我的配方（${recipes.size}）") {
                            showMore = false
                            recipes = RecipeStore.load(ctx)
                            showRecipeList = true
                        }
                        ActionRow("关于 Deyva") {
                            showMore = false
                            status = "Deyva v0.8.93-r14 · 移植自开源 spektrafilm 光谱物理引擎 · GPL-3.0"
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                }
            }
        }
    }
