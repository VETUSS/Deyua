package com.spektra.android

import android.content.Context
import android.net.Uri
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** 设置备份/还原：只打包相机与实验偏好，不碰胶卷和成片。 */
object SettingsBackup {

    private val names = listOf("cam_prefs.xml", "lab_prefs.xml")

    fun backup(ctx: Context): File? = runCatching {
        val prefs = File(ctx.filesDir.parentFile, "shared_prefs")
        val out = File(ctx.filesDir, "backup/deyva-settings.zip")
        out.parentFile?.mkdirs()
        ZipOutputStream(out.outputStream()).use { zip ->
            for (n in names) {
                val f = File(prefs, n)
                if (f.exists()) {
                    zip.putNextEntry(ZipEntry(n))
                    f.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
        }
        out
    }.getOrNull()

    fun restore(ctx: Context, uri: Uri): Boolean = runCatching {
        val prefs = File(ctx.filesDir.parentFile, "shared_prefs")
        prefs.mkdirs()
        ZipInputStream(ctx.contentResolver.openInputStream(uri)).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                if (e.name in names) {
                    File(prefs, e.name).outputStream().use { zip.copyTo(it) }
                }
                zip.closeEntry()
            }
        }
        true
    }.getOrDefault(false)
}
