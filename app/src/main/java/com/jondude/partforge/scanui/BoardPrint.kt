package com.jondude.partforge.scanui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import com.jondude.partforge.scan.Board
import java.io.FileOutputStream

/** Prints the scan board on a Letter page, at its true size. */
object BoardPrint {
    fun print(ctx: Context) {
        val pm = ctx.getSystemService(Context.PRINT_SERVICE) as PrintManager
        val attrs = PrintAttributes.Builder()
            .setMediaSize(PrintAttributes.MediaSize.NA_LETTER)
            .setColorMode(PrintAttributes.COLOR_MODE_MONOCHROME)
            .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
            .build()
        pm.print("PartForge scan board", Adapter(), attrs)
    }

    /** Draws the board on [c], where one unit is one PDF point. */
    fun draw(c: Canvas) {
        val k = 72.0 / 25.4
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        fun gray(v: Double) = (v * 255).toInt().coerceIn(0, 255).let { Color.rgb(it, it, it) }
        c.drawColor(Color.WHITE)
        Board.draw(object : Board.Painter {
            override fun rect(x: Double, y: Double, w: Double, h: Double, gray: Double) {
                paint.style = Paint.Style.FILL; paint.color = gray(gray)
                c.drawRect((x * k).toFloat(), (y * k).toFloat(), ((x + w) * k).toFloat(), ((y + h) * k).toFloat(), paint)
            }
            override fun line(x1: Double, y1: Double, x2: Double, y2: Double, width: Double, gray: Double) {
                paint.style = Paint.Style.STROKE; paint.color = gray(gray); paint.strokeWidth = (width * k).toFloat()
                c.drawLine((x1 * k).toFloat(), (y1 * k).toFloat(), (x2 * k).toFloat(), (y2 * k).toFloat(), paint)
            }
            override fun circle(cx: Double, cy: Double, r: Double, width: Double, gray: Double) {
                paint.style = Paint.Style.STROKE; paint.color = gray(gray); paint.strokeWidth = (width * k).toFloat()
                c.drawCircle((cx * k).toFloat(), (cy * k).toFloat(), (r * k).toFloat(), paint)
            }
            override fun text(x: Double, y: Double, size: Double, gray: Double, text: String, center: Boolean) {
                paint.style = Paint.Style.FILL; paint.color = gray(gray); paint.textSize = (size * k).toFloat()
                paint.textAlign = if (center) Paint.Align.CENTER else Paint.Align.LEFT
                c.drawText(text, (x * k).toFloat(), (y * k).toFloat(), paint)
            }
        })
    }

    private class Adapter : PrintDocumentAdapter() {
        override fun onLayout(oldAttributes: PrintAttributes?, newAttributes: PrintAttributes, cancel: CancellationSignal, callback: LayoutResultCallback, extras: Bundle?) {
            if (cancel.isCanceled) { callback.onLayoutCancelled(); return }
            val info = PrintDocumentInfo.Builder("partforge-scan-board.pdf")
                .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                .setPageCount(1)
                .build()
            callback.onLayoutFinished(info, oldAttributes != newAttributes)
        }

        override fun onWrite(pages: Array<out PageRange>, destination: ParcelFileDescriptor, cancel: CancellationSignal, callback: WriteResultCallback) {
            val doc = PdfDocument()
            try {
                val page = doc.startPage(PdfDocument.PageInfo.Builder(612, 792, 1).create())
                draw(page.canvas)
                doc.finishPage(page)
                if (cancel.isCanceled) { callback.onWriteCancelled(); return }
                FileOutputStream(destination.fileDescriptor).use { doc.writeTo(it) }
                callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
            } catch (e: Exception) {
                callback.onWriteFailed(e.message)
            } finally {
                doc.close()
            }
        }
    }
}
