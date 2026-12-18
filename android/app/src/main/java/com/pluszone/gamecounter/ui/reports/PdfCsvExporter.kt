package com.pluszone.gamecounter.ui.reports

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import androidx.core.content.FileProvider
import com.pluszone.gamecounter.core.billing.BillingEngine
import java.io.File
import java.io.FileOutputStream

object PdfCsvExporter {

    fun exportCsv(context: Context, summary: ReportSummary, currency: String, title: String): File {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(dir, "pluszone_report_${System.currentTimeMillis()}.csv")
        val sb = StringBuilder()
        sb.appendLine("PlusZone Report,$title")
        sb.appendLine("Total Revenue,${summary.totalRevenueEtb} $currency")
        sb.appendLine("Cash Collected,${summary.cashCollectedEtb} $currency")
        sb.appendLine("Digital Collected,${summary.digitalCollectedEtb} $currency")
        sb.appendLine("Outstanding Receivables,${summary.outstandingReceivablesEtb} $currency")
        sb.appendLine("Refunds,${summary.refundsEtb} $currency")
        sb.appendLine("Total Sessions,${summary.totalSessions}")
        sb.appendLine("Completed Matches,${summary.completedMatches}")
        sb.appendLine("Active Sessions,${summary.activeSessions}")
        sb.appendLine()
        sb.appendLine("SessionCode,Date,Station,Game,Status,Matches,ActiveMin,Prepaid,Total,Paid,Outstanding,Customer")
        summary.filteredSessions.forEach { s ->
            val safeCustomer = (s.customerNameSnapshot ?: "").replace("\"", "\"\"")
            val safeStation = s.stationNameSnapshot.replace("\"", "\"\"")
            val safeGame = s.activityNameSnapshot.replace("\"", "\"\"")
            sb.appendLine(
                "${s.sessionCode},${s.dateKey},\"$safeStation\",\"$safeGame\",${s.status.label},${s.matchCount},${s.accumulatedActiveSeconds / 60},${s.prepaidDepositEtb},${s.finalTotalEtb},${s.amountPaidEtb},${s.outstandingBalanceEtb},\"$safeCustomer\""
            )
        }
        file.writeText(sb.toString(), Charsets.UTF_8)
        return file
    }

    fun exportPdf(context: Context, summary: ReportSummary, currency: String, title: String): File {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(dir, "pluszone_report_${System.currentTimeMillis()}.pdf")

        val doc = PdfDocument()
        val pageInfo = PdfDocument.PageInfo.Builder(595, 842, 1).create()
        var page = doc.startPage(pageInfo)
        var canvas: Canvas = page.canvas

        val titlePaint = Paint().apply { textSize = 18f; isFakeBoldText = true; color = android.graphics.Color.rgb(34, 48, 42) }
        val headerPaint = Paint().apply { textSize = 13f; isFakeBoldText = true; color = android.graphics.Color.rgb(46, 158, 91) }
        val bodyPaint = Paint().apply { textSize = 11f; color = android.graphics.Color.rgb(34, 48, 42) }

        var y = 44f
        fun nextPageIfNeeded() {
            if (y > 790f) {
                doc.finishPage(page)
                page = doc.startPage(pageInfo)
                canvas = page.canvas
                y = 44f
            }
        }

        canvas.drawText("PlusZone Game Counter — $title", 36f, y, titlePaint)
        y += 28f
        listOf(
            "Total Revenue: ${BillingEngine.formatEtb(summary.totalRevenueEtb, currency)}",
            "Cash Collected: ${BillingEngine.formatEtb(summary.cashCollectedEtb, currency)}",
            "Digital Collected: ${BillingEngine.formatEtb(summary.digitalCollectedEtb, currency)}",
            "Outstanding Receivables: ${BillingEngine.formatEtb(summary.outstandingReceivablesEtb, currency)}",
            "Refunds: ${BillingEngine.formatEtb(summary.refundsEtb, currency)}",
            "Sessions: ${summary.totalSessions} (Active: ${summary.activeSessions}) | Matches: ${summary.completedMatches}"
        ).forEach { line ->
            canvas.drawText(line, 36f, y, bodyPaint)
            y += 18f
        }

        fun drawSection(sectionTitle: String, rows: List<BreakdownRow>) {
            y += 12f
            nextPageIfNeeded()
            canvas.drawText(sectionTitle, 36f, y, headerPaint)
            y += 18f
            if (rows.isEmpty()) {
                canvas.drawText("No records", 44f, y, bodyPaint)
                y += 16f
            } else {
                rows.forEach { r ->
                    nextPageIfNeeded()
                    canvas.drawText("${r.label} (${r.count}): ${BillingEngine.formatEtb(r.amountEtb, currency)}", 44f, y, bodyPaint)
                    y += 16f
                }
            }
        }

        drawSection("Income by Station", summary.byStation)
        drawSection("Income by Game", summary.byGame)
        drawSection("Income by Wallet", summary.byWallet)
        drawSection("Income by Customer", summary.byCustomer)
        drawSection("Receivables Leaderboard", summary.receivablesLeaderboard)

        doc.finishPage(page)
        FileOutputStream(file).use { doc.writeTo(it) }
        doc.close()
        return file
    }

    fun shareFile(context: Context, file: File, mimeType: String) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Export PlusZone Report"))
    }
}
