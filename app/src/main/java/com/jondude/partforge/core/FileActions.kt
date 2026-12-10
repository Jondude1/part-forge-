package com.jondude.partforge.core

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File

/** Opening, sharing and saving the files PartForge makes. */
object FileActions {
    fun mime(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "3mf" -> "model/3mf"
        "stl" -> "model/stl"
        "obj" -> "model/obj"
        "step", "stp" -> "model/step"
        "sc" -> "application/zip"
        "json" -> "application/json"
        "jpg", "jpeg" -> "image/jpeg"
        else -> "application/octet-stream"
    }

    private fun uri(ctx: Context, f: File) = FileProvider.getUriForFile(ctx, "${ctx.packageName}.updates", f)

    /** Opens the file in another app, such as a slicer. Returns false when no app takes it. */
    fun open(ctx: Context, f: File): Boolean {
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri(ctx, f), mime(f.name)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (view.resolveActivity(ctx.packageManager) == null) {
            // Many slicers register for any file type rather than for 3MF in particular.
            val any = Intent(Intent.ACTION_VIEW).setDataAndType(uri(ctx, f), "application/octet-stream").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (any.resolveActivity(ctx.packageManager) == null) return false
            ctx.startActivity(Intent.createChooser(any, "Open ${f.name} with").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return true
        }
        ctx.startActivity(Intent.createChooser(view, "Open ${f.name} with").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return true
    }

    fun share(ctx: Context, f: File) {
        val send = Intent(Intent.ACTION_SEND).setType(mime(f.name)).putExtra(Intent.EXTRA_STREAM, uri(ctx, f))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ctx.startActivity(Intent.createChooser(send, "Share ${f.name}").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Copies the file to the tablet's Download/PartForge folder, where file managers and slicers can find it. */
    fun saveToDownloads(ctx: Context, f: File): Boolean = try {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, f.name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime(f.name))
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/PartForge")
        }
        val resolver = ctx.contentResolver
        val dest = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        if (dest == null) false else {
            resolver.openOutputStream(dest)?.use { out -> f.inputStream().use { it.copyTo(out) } } != null
        }
    } catch (e: Exception) {
        false
    }
}
