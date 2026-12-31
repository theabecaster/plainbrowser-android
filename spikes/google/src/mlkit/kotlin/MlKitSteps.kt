package com.plainbrowser.spike.google

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.MlKit
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.summarization.Summarization
import com.google.mlkit.genai.summarization.SummarizerOptions
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.random.Random

private suspend fun <T> Task<T>.answer(): T = suspendCancellableCoroutine { waiting ->
    addOnCompleteListener { if (it.isSuccessful) waiting.resume(it.result) else waiting.resumeWithException(it.exception ?: IllegalStateException("cancelled")) }
}

private fun picture(draw: (Canvas) -> Unit) = InputImage.fromBitmap(Bitmap.createBitmap(480, 480, Bitmap.Config.ARGB_8888).also { draw(Canvas(it).apply { drawColor(Color.WHITE) }) }, 0)

/** Nothing packs it: a report that carried all of it would grow by three quarters of its length or more. */
private fun noise(length: Int): String = Random(1).run { String(CharArray(length) { "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"[nextInt(62)] }) }

private suspend fun card(lines: List<String>): String {
    val bitmap = Bitmap.createBitmap(1080, 1440, Bitmap.Config.ARGB_8888)
    Canvas(bitmap).run { drawColor(Color.WHITE); lines.forEachIndexed { at, line -> drawText(line, 30f, 60f + 44 * at, Paint().apply { textSize = 40f }) } }
    return TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).use { "read ${it.process(InputImage.fromBitmap(bitmap, 0)).answer().text.length} characters" }
}

private suspend fun translate(text: String): String {
    val options = TranslatorOptions.Builder().setSourceLanguage(TranslateLanguage.ENGLISH).setTargetLanguage(TranslateLanguage.SPANISH).build()
    return Translation.getClient(options).use {
        it.downloadModelIfNeeded(DownloadConditions.Builder().build()).answer()
        say("model there")
        "of ${text.length} characters: ${it.translate(text).answer().take(60)}"
    }
}

val steps: Map<String, suspend (Activity) -> String> = mapOf(
    "init" to { activity -> MlKit.initialize(activity.applicationContext); "started" },
    "language" to { LanguageIdentification.getClient().use { it.identifyLanguage("¿Dónde está la biblioteca de la ciudad?").answer() } },
    "qr" to {
        val code = QRCodeWriter().encode("plain", BarcodeFormat.QR_CODE, 480, 480)
        val image = picture { canvas -> for (x in 0 until 480) for (y in 0 until 480) if (code[x, y]) canvas.drawPoint(x.toFloat(), y.toFloat(), Paint()) }
        BarcodeScanning.getClient(BarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()).use { scanner -> scanner.process(image).answer().map { it.rawValue }.toString() }
    },
    "text" to { card(listOf("0000 1111 2222 3333")) },      // no card has it: its check digit is wrong
    "textLong" to { card(listOf("0000 1111 2222 3333") + noise(1_200).chunked(40)) },
    "translate" to { translate("The library is closed on Sunday.") },
    "translateLong" to { translate("The library is closed on Sunday. " + noise(1_200).chunked(8).joinToString(" ")) },
    "prompt" to { Generation.getClient().let { model -> "status ${model.checkStatus()}" } },
    "summary" to { activity ->
        val options = SummarizerOptions.builder(activity).setInputType(SummarizerOptions.InputType.ARTICLE).setOutputType(SummarizerOptions.OutputType.ONE_BULLET).setLanguage(SummarizerOptions.Language.ENGLISH).build()
        "status ${Summarization.getClient(options).checkFeatureStatus().await()}"
    },
)
